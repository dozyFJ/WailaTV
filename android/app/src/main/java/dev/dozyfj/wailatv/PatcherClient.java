package dev.dozyfj.wailatv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import dev.dozyfj.wailatv.engine.PatcherService;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Связь интерфейса с процессом патчера. Подключаемся только на время работы (сканирование набора или патчинг),
 * после чего отключаемся — тогда процесс патчера завершается и освобождает память.
 */
final class PatcherClient {
    interface Listener {
        void onSnapshot(boolean running, String job, int step, int percent, String detail, List<String> lines);
        void onLog(String level, String line);
        void onProgress(String job, int step, int percent, String detail);
        void onDone(String job, boolean ok);
        void onScanDone(String bundleDir, boolean ok, String detail, String error);
    }

    private final Context context;
    private final Listener listener;
    private final List<Message> queue = new ArrayList<>();
    private Messenger service;
    private boolean binding;
    private int pendingScans;
    private boolean watchingJob;
    private long startedAt;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Messenger replies = new Messenger(new Handler(Looper.getMainLooper(), message -> {
        Bundle data = message.getData();
        switch (message.what) {
            case Protocol.MSG_SNAPSHOT:
                List<String> lines = data.getStringArrayList(Protocol.KEY_LINES);
                boolean running = data.getBoolean(Protocol.KEY_RUNNING);
                if (!running && watchingJob && System.currentTimeMillis() - startedAt < 5000) {
                    // Задача только что отправлена и сервис ещё не принял её — спросим ещё раз.
                    handler.postDelayed(() -> sendNow(Protocol.MSG_REGISTER, new Bundle()), 300);
                    break;
                }
                PatcherClient.this.listener.onSnapshot(running, data.getString(Protocol.KEY_JOB), data.getInt(Protocol.KEY_STEP),
                        data.getInt(Protocol.KEY_PERCENT), data.getString(Protocol.KEY_DETAIL), lines == null ? new ArrayList<>() : lines);
                if (!running) {
                    watchingJob = false;
                    releaseIfIdle();
                }
                break;
            case Protocol.MSG_LOG:
                PatcherClient.this.listener.onLog(data.getString(Protocol.KEY_LEVEL), data.getString(Protocol.KEY_LINE));
                break;
            case Protocol.MSG_PROGRESS:
                PatcherClient.this.listener.onProgress(data.getString(Protocol.KEY_JOB), data.getInt(Protocol.KEY_STEP),
                        data.getInt(Protocol.KEY_PERCENT), data.getString(Protocol.KEY_DETAIL));
                break;
            case Protocol.MSG_DONE:
                watchingJob = false;
                PatcherClient.this.listener.onDone(data.getString(Protocol.KEY_JOB), data.getBoolean(Protocol.KEY_OK));
                releaseIfIdle();
                break;
            case Protocol.MSG_SCAN_DONE:
                pendingScans = Math.max(0, pendingScans - 1);
                PatcherClient.this.listener.onScanDone(data.getString(Protocol.KEY_BUNDLE_DIR), data.getBoolean(Protocol.KEY_OK),
                        data.getString(Protocol.KEY_DETAIL), data.getString(Protocol.KEY_ERROR));
                releaseIfIdle();
                break;
            default:
                return false;
        }
        return true;
    }));

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = new Messenger(binder);
            binding = false;
            sendNow(Protocol.MSG_REGISTER, new Bundle());
            for (Message message : queue) {
                try {
                    service.send(message);
                } catch (RemoteException ignored) {
                    // Процесс патчера упал — onServiceDisconnected обработает.
                }
            }
            queue.clear();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            boolean wasWatching = watchingJob;
            int scans = pendingScans;
            watchingJob = false;
            pendingScans = 0;
            unbindQuietly();
            if (wasWatching) {
                PatcherClient.this.listener.onDone(null, false);
            }
            if (scans > 0) {
                PatcherClient.this.listener.onScanDone(null, false, null, "Процесс патчера неожиданно завершился (вероятно, не хватило памяти).");
            }
        }
    };

    PatcherClient(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    boolean isWatchingJob() {
        return watchingJob;
    }

    void startPatch(File jobDir) {
        watchingJob = true;
        startedAt = System.currentTimeMillis();
        Intent intent = new Intent(context, PatcherService.class)
                .setAction(Protocol.ACTION_PATCH)
                .putExtra(Protocol.EXTRA_JOB_DIR, jobDir.getAbsolutePath());
        context.startForegroundService(intent);
        connect();
    }

    /** Подключиться к уже идущей задаче (например, после перезапуска интерфейса). */
    void watch() {
        watchingJob = true;
        connect();
    }

    void scan(File bundleDir) {
        pendingScans++;
        Bundle data = new Bundle();
        data.putString(Protocol.KEY_BUNDLE_DIR, bundleDir.getAbsolutePath());
        Message message = Message.obtain(null, Protocol.MSG_SCAN);
        message.setData(data);
        message.replyTo = replies;
        if (service != null) {
            try {
                service.send(message);
            } catch (RemoteException e) {
                queue.add(message);
            }
        } else {
            queue.add(message);
        }
        connect();
    }

    private void connect() {
        if (service != null || binding) {
            if (service != null) {
                sendNow(Protocol.MSG_REGISTER, new Bundle());
            }
            return;
        }
        binding = context.bindService(new Intent(context, PatcherService.class), connection, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT);
    }

    private void sendNow(int what, Bundle data) {
        if (service == null) {
            return;
        }
        Message message = Message.obtain(null, what);
        message.setData(data);
        message.replyTo = replies;
        try {
            service.send(message);
        } catch (RemoteException ignored) {
            // Отключение обработает ServiceConnection.
        }
    }

    private void releaseIfIdle() {
        if (!watchingJob && pendingScans == 0 && queue.isEmpty()) {
            sendNow(Protocol.MSG_UNREGISTER, new Bundle());
            unbindQuietly();
        }
    }

    void release() {
        watchingJob = false;
        pendingScans = 0;
        queue.clear();
        sendNow(Protocol.MSG_UNREGISTER, new Bundle());
        unbindQuietly();
    }

    private void unbindQuietly() {
        if (service != null || binding) {
            try {
                context.unbindService(connection);
            } catch (IllegalArgumentException ignored) {
                // Уже отключены.
            }
        }
        service = null;
        binding = false;
    }
}

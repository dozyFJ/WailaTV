package dev.dozyfj.wailatv;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Общая инициализация для обоих процессов: канал уведомлений и журнал сбоев. */
public final class App extends Application {
    public static final String CHANNEL_PATCHING = "patching";
    private static final long CRASH_LOG_LIMIT = 256 * 1024;

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_PATCHING, "Патчинг", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Ход патчинга APK");
            manager.createNotificationChannel(channel);
        }
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            recordCrash(this, "сбой (" + thread.getName() + ")", error);
            if (previous != null) {
                previous.uncaughtException(thread, error);
            }
        });
    }

    public static File crashLog(Context context) {
        return new File(context.getFilesDir(), "errors.log");
    }

    /** Добавляет запись в журнал ошибок. Вызывается и из интерфейса, и из процесса патчера. */
    public static synchronized void recordCrash(Context context, String where, Throwable error) {
        recordError(context, where, stackTrace(error));
    }

    public static synchronized void recordError(Context context, String where, String text) {
        try {
            File file = crashLog(context);
            if (file.length() > CRASH_LOG_LIMIT) {
                File old = new File(file.getPath() + ".old");
                old.delete();
                file.renameTo(old);
            }
            try (PrintWriter out = new PrintWriter(new FileWriter(file, true))) {
                String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
                out.println("=== " + time + " · " + where + " · " + Build.MODEL + " · API " + Build.VERSION.SDK_INT);
                out.println(text);
                out.println();
            }
        } catch (Throwable ignored) {
            // Журнал ошибок не должен сам ронять приложение.
        }
    }

    public static String stackTrace(Throwable error) {
        StringWriter writer = new StringWriter();
        error.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }
}

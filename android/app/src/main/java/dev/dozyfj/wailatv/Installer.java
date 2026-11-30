package dev.dozyfj.wailatv;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Установка без root через системный PackageInstaller (сессия + подтверждение пользователем).
 */
final class Installer {
    interface Listener {
        void onInstallResult(String packageName, int status, String message);
    }

    static final String ACTION_RESULT = "dev.dozyfj.wailatv.INSTALL_RESULT";
    private static Listener listener;

    private Installer() {}

    static void setListener(Listener value) {
        listener = value;
    }

    static void install(Context context, File apk, String packageName) throws IOException {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(packageName);
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        if (Build.VERSION.SDK_INT >= 34) {
            params.setPackageSource(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE);
        }
        int sessionId = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(sessionId)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                ApkSource.copy(in, out);
                session.fsync(out);
            }
            Intent intent = new Intent(context, InstallReceiver.class).setAction(ACTION_RESULT).putExtra("pkg", packageName);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent pending = PendingIntent.getBroadcast(context, sessionId, intent, flags);
            session.commit(pending.getIntentSender());
        } catch (IOException | RuntimeException e) {
            installer.abandonSession(sessionId);
            throw e;
        }
    }

    static String describe(int status, String message) {
        switch (status) {
            case PackageInstaller.STATUS_SUCCESS:
                return "Установлено";
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                return "Установка отменена";
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                return "Установка заблокирована системой";
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return "Конфликт с установленным приложением: подпись отличается. Удалите оригинал и повторите.";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                return "APK несовместим с устройством (ABI, версия Android или подпись).";
            case PackageInstaller.STATUS_FAILURE_INVALID:
                return "Некорректный APK";
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return "Недостаточно места";
            default:
                return message == null || message.isEmpty() ? "Ошибка установки (" + status + ")" : message;
        }
    }

    public static final class InstallReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            String pkg = intent.getStringExtra("pkg");
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                @SuppressWarnings("deprecation")
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(confirm);
                }
                return;
            }
            if (status != PackageInstaller.STATUS_SUCCESS) {
                App.recordError(context, "установка " + pkg, status + ": " + message);
            }
            new Handler(Looper.getMainLooper()).post(() -> {
                if (listener != null) {
                    listener.onInstallResult(pkg, status, message);
                } else {
                    Toast.makeText(context, describe(status, message), Toast.LENGTH_LONG).show();
                }
            });
        }
    }
}

package dev.dozyfj.wailatv;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Выбор исходного APK: файл с устройства или установленное приложение. Всё локально. */
final class ApkSource {
    static final class Apk {
        File file;
        String packageName;
        String versionName;
        long versionCode;
        String label;
        Drawable icon;
        long size;
        int minSdk;
        String origin;
        /** Установленная на устройстве версия этого пакета или null. */
        String installedVersion;
        /** Архив сплитов (.apkm/.apks/.xapk или установленное приложение со сплитами). */
        boolean bundle;
    }

    static final class Installed {
        String packageName;
        String label;
        String versionName;
        boolean split;
        boolean system;
        ApplicationInfo info;
    }

    private ApkSource() {}

    static File inputDir(Context context) {
        File dir = new File(context.getCacheDir(), "input");
        dir.mkdirs();
        return dir;
    }

    /** Копирует выбранный через системный диалог файл в кэш (работаем только с локальной копией). */
    static File copyFromUri(Context context, Uri uri) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        File target = new File(inputDir(context), "picked-" + System.currentTimeMillis() + ".apk");
        try (InputStream in = resolver.openInputStream(uri); OutputStream out = new FileOutputStream(target)) {
            if (in == null) {
                throw new IOException("Файл недоступен");
            }
            copy(in, out);
        }
        return target;
    }

    static String displayName(Context context, Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getString(0);
            }
        } catch (RuntimeException ignored) {
            // Некоторые провайдеры не отдают имя — не страшно.
        }
        String path = uri.getLastPathSegment();
        return path == null ? "file" : path;
    }

    static File copyInstalled(Context context, Installed app) throws IOException {
        if (app.split) {
            // Установленное из Play приложение — base.apk + сплиты; собираем их в архив, его склеит патчер.
            File target = new File(inputDir(context), app.packageName + "-" + System.currentTimeMillis() + ".apks");
            try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new FileOutputStream(target))) {
                zip.setLevel(java.util.zip.Deflater.NO_COMPRESSION);
                addToZip(zip, new File(app.info.sourceDir), "base.apk");
                for (String split : app.info.splitSourceDirs) {
                    File file = new File(split);
                    addToZip(zip, file, file.getName());
                }
            }
            return target;
        }
        File target = new File(inputDir(context), app.packageName + "-" + System.currentTimeMillis() + ".apk");
        Files.copy(new File(app.info.sourceDir).toPath(), target.toPath());
        return target;
    }

    private static void addToZip(java.util.zip.ZipOutputStream zip, File file, String name) throws IOException {
        zip.putNextEntry(new java.util.zip.ZipEntry(name));
        try (InputStream in = new java.io.FileInputStream(file)) {
            copy(in, zip);
        }
        zip.closeEntry();
    }

    static Apk inspect(Context context, File file, String origin) throws IOException {
        boolean bundle = dev.dozyfj.wailatv.split.SplitMerger.isBundle(file);
        File manifestSource = file;
        if (bundle) {
            manifestSource = new File(context.getCacheDir(), "bundle-base.apk");
            dev.dozyfj.wailatv.split.SplitMerger.extractBase(file, manifestSource);
        } else {
            checkArchive(file);
        }
        PackageManager pm = context.getPackageManager();
        PackageInfo info = pm.getPackageArchiveInfo(manifestSource.getPath(), 0);
        if (info == null || info.applicationInfo == null) {
            throw new IOException("Не удалось прочитать APK: файл повреждён или это не APK.");
        }
        ApplicationInfo app = info.applicationInfo;
        app.sourceDir = manifestSource.getPath();
        app.publicSourceDir = manifestSource.getPath();
        Apk apk = new Apk();
        apk.file = file;
        apk.packageName = info.packageName;
        apk.versionName = info.versionName == null ? "" : info.versionName;
        apk.versionCode = info.getLongVersionCode();
        apk.minSdk = app.minSdkVersion;
        apk.size = file.length();
        apk.origin = bundle ? origin + " · сплиты" : origin;
        apk.bundle = bundle;
        CharSequence label = app.loadLabel(pm);
        apk.label = label == null ? info.packageName : label.toString();
        apk.icon = smallIcon(context, app.loadIcon(pm));
        try {
            apk.installedVersion = pm.getPackageInfo(info.packageName, 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            apk.installedVersion = null;
        }
        if (bundle) {
            manifestSource.delete();
        }
        return apk;
    }

    /** Отсекает сплит-архивы (.apks/.xapk/.apkm) и прочие zip без манифеста. */
    private static void checkArchive(File file) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            boolean manifest = zip.getEntry("AndroidManifest.xml") != null;
            boolean nestedApk = false;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName().toLowerCase(Locale.ROOT);
                if (name.endsWith(".apk")) {
                    nestedApk = true;
                    break;
                }
            }
            if (!manifest && nestedApk) {
                throw new IOException("Это архив сплит-APK (.apks/.xapk/.apkm). WailaTV патчит цельные APK — выберите полный APK нужной версии.");
            }
            if (!manifest) {
                throw new IOException("В файле нет AndroidManifest.xml — это не APK.");
            }
        } catch (java.util.zip.ZipException e) {
            throw new IOException("Файл не является APK (zip): " + e.getMessage());
        }
    }

    /** Иконка уменьшается до 48dp, чтобы список приложений не держал в памяти крупные битмапы. */
    static Drawable smallIcon(Context context, Drawable source) {
        if (source == null) {
            return null;
        }
        int size = Math.round(48 * context.getResources().getDisplayMetrics().density);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        source.setBounds(0, 0, size, size);
        source.draw(canvas);
        return new BitmapDrawable(context.getResources(), bitmap);
    }

    static List<Installed> installed(Context context, boolean includeSystem) {
        PackageManager pm = context.getPackageManager();
        List<Installed> result = new ArrayList<>();
        for (PackageInfo info : pm.getInstalledPackages(0)) {
            ApplicationInfo app = info.applicationInfo;
            if (app == null || info.packageName.equals(context.getPackageName())) {
                continue;
            }
            boolean system = (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && (app.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
            if (system && !includeSystem) {
                continue;
            }
            Installed item = new Installed();
            item.packageName = info.packageName;
            item.versionName = info.versionName == null ? "" : info.versionName;
            CharSequence label = app.loadLabel(pm);
            item.label = label == null ? info.packageName : label.toString();
            item.split = app.splitSourceDirs != null && app.splitSourceDirs.length > 0;
            item.system = system;
            item.info = app;
            result.add(item);
        }
        Collections.sort(result, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return result;
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[128 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
    }

    static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + " Б";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.0f КБ", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f МБ", bytes / (1024.0 * 1024));
        }
        return String.format(Locale.ROOT, "%.2f ГБ", bytes / (1024.0 * 1024 * 1024));
    }
}

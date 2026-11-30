/*
 *  Основано на com.reandroid.apkeditor.merge.Merger из APKEditor
 *  (https://github.com/REAndroid/APKEditor), Copyright (C) 2022 github.com/REAndroid,
 *  Apache License 2.0. Изменения WailaTV: работа с архивами .apkm/.apks/.xapk и наборами сплитов,
 *  отбор сплитов под ABI устройства, свой журнал.
 */
package dev.dozyfj.wailatv.split;

import com.reandroid.apk.APKLogger;
import com.reandroid.apk.ApkBundle;
import com.reandroid.apk.ApkModule;
import com.reandroid.app.AndroidManifest;
import com.reandroid.archive.ZipEntryMap;
import com.reandroid.arsc.chunk.TableBlock;
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock;
import com.reandroid.arsc.chunk.xml.ResXmlAttribute;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.container.SpecTypePair;
import com.reandroid.arsc.model.ResourceEntry;
import com.reandroid.arsc.value.DataType;
import com.reandroid.arsc.value.Entry;
import com.reandroid.arsc.value.ResValue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Склейка сплит-APK (base + config.*) в один APK, который можно патчить и ставить. */
public final class SplitMerger {
    public interface Log {
        void line(String message);
    }

    private static final List<String> ALL_ABIS = Arrays.asList("arm64_v8a", "armeabi_v7a", "armeabi", "x86", "x86_64", "mips", "mips64");

    private SplitMerger() {}

    /** Это архив сплитов (внутри *.apk), а не обычный APK. */
    public static boolean isBundle(File file) {
        try (ZipFile zip = new ZipFile(file)) {
            if (zip.getEntry("AndroidManifest.xml") != null) {
                return false;
            }
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                if (entries.nextElement().getName().toLowerCase(Locale.ROOT).endsWith(".apk")) {
                    return true;
                }
            }
        } catch (IOException ignored) {
            // Не zip — точно не архив сплитов.
        }
        return false;
    }

    /** Достаёт base.apk из архива (для чтения пакета, версии и иконки). */
    public static void extractBase(File bundle, File target) throws IOException {
        try (ZipFile zip = new ZipFile(bundle)) {
            ZipEntry base = zip.getEntry("base.apk");
            if (base == null) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName().toLowerCase(Locale.ROOT);
                    if (name.endsWith(".apk") && !name.contains("config.") && !name.contains("split_")) {
                        base = entry;
                        break;
                    }
                }
            }
            if (base == null) {
                throw new IOException("В архиве нет base.apk");
            }
            try (InputStream in = zip.getInputStream(base); OutputStream out = new FileOutputStream(target)) {
                copy(in, out);
            }
        }
    }

    /**
     * Склеивает архив сплитов в один APK. Сплиты под чужие процессоры отбрасываются —
     * так меньше памяти, быстрее патчинг и меньше итоговый APK.
     */
    public static void merge(File bundle, File output, File workDir, String[] deviceAbis, Log log) throws IOException {
        File dir = new File(workDir, "splits");
        deleteTree(dir);
        dir.mkdirs();
        List<String> keepAbis = new ArrayList<>();
        for (String abi : deviceAbis) {
            keepAbis.add(abi.replace('-', '_').toLowerCase(Locale.ROOT));
        }
        int kept = 0;
        try (ZipFile zip = new ZipFile(bundle)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            boolean primaryAbiTaken = false;
            List<ZipEntry> apks = new ArrayList<>();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.isDirectory() && entry.getName().toLowerCase(Locale.ROOT).endsWith(".apk")) {
                    apks.add(entry);
                }
            }
            // Берём сплит только под основной ABI устройства (первый найденный по приоритету).
            String chosenAbi = null;
            for (String abi : keepAbis) {
                for (ZipEntry entry : apks) {
                    if (abiOf(entry.getName()).equals(abi)) {
                        chosenAbi = abi;
                        break;
                    }
                }
                if (chosenAbi != null) {
                    break;
                }
            }
            for (ZipEntry entry : apks) {
                String name = new File(entry.getName()).getName();
                String abi = abiOf(name);
                if (!abi.isEmpty() && !abi.equals(chosenAbi)) {
                    log.line("Пропущен сплит: " + name);
                    continue;
                }
                if (!abi.isEmpty()) {
                    primaryAbiTaken = true;
                }
                try (InputStream in = zip.getInputStream(entry); OutputStream out = new FileOutputStream(new File(dir, name))) {
                    copy(in, out);
                }
                kept++;
            }
            log.line("Сплитов взято: " + kept + (primaryAbiTaken ? ", ABI " + chosenAbi : ""));
        }
        if (kept == 0) {
            throw new IOException("В архиве нет APK");
        }
        APKLogger logger = new APKLogger() {
            @Override
            public void logMessage(String msg) {
                log.line(msg);
            }

            @Override
            public void logError(String msg, Throwable tr) {
                log.line("Ошибка: " + msg + (tr == null ? "" : " — " + tr));
            }

            @Override
            public void logVerbose(String msg) {
                // Подробности ARSCLib в журнал не пишем.
            }
        };
        ApkBundle apkBundle = new ApkBundle();
        apkBundle.setAPKLogger(logger);
        apkBundle.loadApkDirectory(dir, false);
        ApkModule merged = apkBundle.mergeModules(false);
        sanitizeManifest(merged, logger);
        merged.refreshTable();
        merged.refreshManifest();
        if (merged.hasAndroidManifest()) {
            merged.setExtractNativeLibs(merged.getAndroidManifest().isExtractNativeLibs());
        }
        output.delete();
        merged.writeApk(output);
        merged.close();
        apkBundle.close();
        deleteTree(dir);
        log.line("Склеено: " + output.length() / 1024 + " КБ");
    }

    private static String abiOf(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT).replace('-', '_');
        for (String abi : ALL_ABIS) {
            if (name.endsWith("config." + abi + ".apk") || name.endsWith("." + abi + ".apk") && name.contains("config")) {
                return abi;
            }
        }
        return "";
    }

    private static void sanitizeManifest(ApkModule apkModule, APKLogger logger) {
        if (!apkModule.hasAndroidManifest()) {
            return;
        }
        AndroidManifestBlock manifest = apkModule.getAndroidManifest();
        AndroidManifestHelper.removeAttributeFromManifestById(manifest, AndroidManifest.ID_requiredSplitTypes, logger);
        AndroidManifestHelper.removeAttributeFromManifestById(manifest, AndroidManifest.ID_splitTypes, logger);
        AndroidManifestHelper.removeAttributeFromManifestByName(manifest, AndroidManifest.NAME_splitTypes, logger);
        AndroidManifestHelper.removeAttributeFromManifestByName(manifest, AndroidManifest.NAME_requiredSplitTypes, logger);
        AndroidManifestHelper.removeAttributeFromManifestAndApplication(manifest, AndroidManifest.ID_isSplitRequired,
                logger, AndroidManifest.NAME_isSplitRequired);
        ResXmlElement application = manifest.getApplicationElement();
        List<ResXmlElement> splitMeta = AndroidManifestHelper.listSplitRequired(application);
        boolean tableCleaned = false;
        for (ResXmlElement meta : splitMeta) {
            if (!tableCleaned) {
                tableCleaned = removeSplitsTableEntry(meta, apkModule);
            }
            application.remove(meta);
        }
        manifest.refresh();
    }

    private static boolean removeSplitsTableEntry(ResXmlElement metaElement, ApkModule apkModule) {
        ResXmlAttribute nameAttribute = metaElement.searchAttributeByResourceId(AndroidManifest.ID_name);
        if (nameAttribute == null || !"com.android.vending.splits".equals(nameAttribute.getDataAsString())) {
            return false;
        }
        ResXmlAttribute valueAttribute = metaElement.searchAttributeByResourceId(AndroidManifest.ID_value);
        if (valueAttribute == null) {
            valueAttribute = metaElement.searchAttributeByResourceId(AndroidManifest.ID_resource);
        }
        if (valueAttribute == null || valueAttribute.getDataType() != DataType.REFERENCE || !apkModule.hasTableBlock()) {
            return false;
        }
        TableBlock tableBlock = apkModule.getTableBlock();
        ResourceEntry resourceEntry = tableBlock.getResource(valueAttribute.getData());
        if (resourceEntry == null) {
            return false;
        }
        ZipEntryMap zipEntryMap = apkModule.getZipEntryMap();
        for (Entry entry : resourceEntry) {
            if (entry == null) {
                continue;
            }
            ResValue resValue = entry.getResValue();
            if (resValue == null) {
                continue;
            }
            zipEntryMap.remove(resValue.getDataAsString());
            entry.setNull(true);
            SpecTypePair specTypePair = entry.getTypeBlock().getParentSpecTypePair();
            specTypePair.removeNullEntries(entry.getId());
        }
        return true;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[128 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
    }
}

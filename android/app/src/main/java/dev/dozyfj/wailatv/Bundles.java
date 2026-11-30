package dev.dozyfj.wailatv;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

/**
 * Локальная библиотека наборов патчей (.rvp). Каждый набор — папка в files/bundles:
 * patches.rvp (только для чтения — требование Android 14 для загружаемого dex),
 * meta.json (данные из манифеста набора) и catalog.json (список патчей, его пишет процесс патчера).
 */
final class Bundles {
    static final class Option {
        String key;
        String description;
        String type;
        boolean required;
        Object defaultValue;
        final List<String> presetLabels = new ArrayList<>();
        final List<Object> presetValues = new ArrayList<>();

        boolean isBoolean() { return "Boolean".equals(type); }
        boolean isNumber() { return "Int".equals(type) || "Long".equals(type) || "Float".equals(type) || "Double".equals(type); }
        boolean isText() { return "String".equals(type); }
        boolean isStringList() { return type != null && (type.startsWith("List<String") || type.startsWith("Set<String")); }
        boolean isEditable() { return isBoolean() || isNumber() || isText() || isStringList(); }
    }

    static final class Target {
        String packageName;
        /** null — подходят все версии. */
        List<String> versions;
    }

    static final class Patch {
        Bundle bundle;
        String name;
        String description;
        boolean use;
        /** null — универсальный патч (без ограничений по приложению). */
        List<Target> targets;
        final List<Option> options = new ArrayList<>();

        String key() { return bundle.id + "/" + name; }
    }

    static final class Bundle {
        String id;
        File dir;
        String name;
        String version;
        String description;
        String author;
        String source;
        String website;
        String license;
        String previousVersion;
        long imported;
        long updated;
        boolean enabled = true;
        long size;
        String sha256;
        String scanError;
        List<Patch> patches;

        File file() { return new File(dir, "patches.rvp"); }
        File catalog() { return new File(dir, "catalog.json"); }
        boolean scanned() { return patches != null; }
        String title() { return name == null || name.isEmpty() ? "Набор " + id : name; }
    }

    static final class ImportResult {
        Bundle bundle;
        boolean replaced;
        String oldVersion;
    }

    private final File root;
    private final Map<String, Bundle> cache = new HashMap<>();
    private final Map<String, Long> catalogStamp = new HashMap<>();

    Bundles(Context context) {
        root = new File(context.getFilesDir(), "bundles");
        root.mkdirs();
    }

    synchronized List<Bundle> list() {
        List<Bundle> result = new ArrayList<>();
        File[] dirs = root.listFiles(File::isDirectory);
        if (dirs != null) {
            for (File dir : dirs) {
                Bundle bundle = load(dir);
                if (bundle != null) {
                    result.add(bundle);
                }
            }
        }
        Collections.sort(result, (a, b) -> Long.compare(a.imported, b.imported));
        return result;
    }

    synchronized List<Bundle> enabled() {
        List<Bundle> result = new ArrayList<>();
        for (Bundle bundle : list()) {
            if (bundle.enabled) {
                result.add(bundle);
            }
        }
        return result;
    }

    /** Все патчи включённых и уже прочитанных наборов. */
    synchronized List<Patch> patches() {
        List<Patch> result = new ArrayList<>();
        for (Bundle bundle : enabled()) {
            if (bundle.patches != null) {
                result.addAll(bundle.patches);
            }
        }
        return result;
    }

    synchronized Bundle find(String id) {
        for (Bundle bundle : list()) {
            if (bundle.id.equals(id)) {
                return bundle;
            }
        }
        return null;
    }

    private Bundle load(File dir) {
        File metaFile = new File(dir, "meta.json");
        if (!metaFile.isFile() || !new File(dir, "patches.rvp").isFile()) {
            return null;
        }
        Bundle bundle = cache.get(dir.getName());
        long stamp = metaFile.lastModified();
        if (bundle == null || bundle.updated != stamp) {
            try {
                JSONObject meta = new JSONObject(read(metaFile));
                bundle = new Bundle();
                bundle.id = dir.getName();
                bundle.dir = dir;
                bundle.name = meta.optString("name");
                bundle.version = meta.optString("version");
                bundle.description = meta.optString("description");
                bundle.author = meta.optString("author");
                bundle.source = meta.optString("source");
                bundle.website = meta.optString("website");
                bundle.license = meta.optString("license");
                bundle.previousVersion = meta.optString("previousVersion");
                bundle.imported = meta.optLong("imported");
                bundle.enabled = meta.optBoolean("enabled", true);
                bundle.size = meta.optLong("size");
                bundle.sha256 = meta.optString("sha256");
                bundle.scanError = meta.isNull("scanError") ? null : meta.optString("scanError");
                bundle.updated = stamp;
                cache.put(bundle.id, bundle);
                catalogStamp.remove(bundle.id);
            } catch (JSONException | IOException e) {
                return null;
            }
        }
        File catalog = bundle.catalog();
        Long known = catalogStamp.get(bundle.id);
        if (catalog.isFile() && (known == null || known != catalog.lastModified())) {
            try {
                bundle.patches = parseCatalog(bundle, new JSONObject(read(catalog)));
                catalogStamp.put(bundle.id, catalog.lastModified());
            } catch (JSONException | IOException e) {
                bundle.patches = null;
                bundle.scanError = "Повреждён catalog.json: " + e.getMessage();
            }
        } else if (!catalog.isFile()) {
            bundle.patches = null;
        }
        return bundle;
    }

    private static List<Patch> parseCatalog(Bundle bundle, JSONObject root) throws JSONException {
        JSONArray array = root.getJSONArray("patches");
        List<Patch> patches = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.getJSONObject(i);
            Patch patch = new Patch();
            patch.bundle = bundle;
            patch.name = json.getString("name");
            patch.description = json.optString("description");
            patch.use = json.optBoolean("use", true);
            JSONArray compatible = json.optJSONArray("compatible");
            if (compatible != null) {
                patch.targets = new ArrayList<>();
                for (int c = 0; c < compatible.length(); c++) {
                    JSONObject entry = compatible.getJSONObject(c);
                    Target target = new Target();
                    target.packageName = entry.getString("package");
                    JSONArray versions = entry.optJSONArray("versions");
                    if (versions != null) {
                        target.versions = new ArrayList<>();
                        for (int v = 0; v < versions.length(); v++) {
                            target.versions.add(versions.getString(v));
                        }
                    }
                    patch.targets.add(target);
                }
            }
            JSONArray options = json.optJSONArray("options");
            if (options != null) {
                for (int o = 0; o < options.length(); o++) {
                    JSONObject entry = options.getJSONObject(o);
                    Option option = new Option();
                    option.key = entry.getString("key");
                    option.description = entry.optString("description");
                    option.type = entry.optString("type");
                    option.required = entry.optBoolean("required");
                    option.defaultValue = entry.opt("default");
                    JSONArray values = entry.optJSONArray("values");
                    if (values != null) {
                        for (int v = 0; v < values.length(); v++) {
                            JSONObject preset = values.getJSONObject(v);
                            option.presetLabels.add(preset.optString("label"));
                            option.presetValues.add(preset.opt("value"));
                        }
                    }
                    patch.options.add(option);
                }
            }
            patches.add(patch);
        }
        return patches;
    }

    /**
     * Импорт набора патчей из файла. Если набор с таким же именем уже есть, он заменяется
     * (это и есть ручное обновление патчей), сохраняя включённость.
     */
    synchronized ImportResult importBundle(InputStream input, String fileName) throws IOException {
        File staging = new File(root, ".import-" + System.currentTimeMillis());
        staging.mkdirs();
        File staged = new File(staging, "patches.rvp");
        String sha;
        long size;
        try (OutputStream out = new FileOutputStream(staged)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int read;
            long total = 0;
            while ((read = input.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                digest.update(buffer, 0, read);
                total += read;
            }
            size = total;
            sha = hex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        JSONObject meta = new JSONObject();
        try (JarFile jar = new JarFile(staged)) {
            boolean dex = false;
            boolean classes = false;
            java.util.Enumeration<java.util.jar.JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.endsWith(".dex")) {
                    dex = true;
                } else if (name.endsWith(".class")) {
                    classes = true;
                }
            }
            if (!dex) {
                deleteTree(staging);
                throw new IOException(classes
                        ? "В файле только JVM-классы без dex. Нужен .rvp для Android (релиз ReVanced Patches)."
                        : "Это не набор патчей ReVanced: внутри нет classes.dex.");
            }
            Attributes attributes = jar.getManifest() == null ? new Attributes() : jar.getManifest().getMainAttributes();
            String name = attribute(attributes, "Name");
            meta.put("name", name.isEmpty() ? stripExtension(fileName) : name);
            meta.put("version", attribute(attributes, "Version"));
            meta.put("description", attribute(attributes, "Description"));
            meta.put("author", attribute(attributes, "Author"));
            meta.put("source", attribute(attributes, "Source"));
            meta.put("website", attribute(attributes, "Website"));
            meta.put("license", attribute(attributes, "License"));
            meta.put("fileName", fileName == null ? "" : fileName);
            meta.put("sha256", sha);
            meta.put("size", size);
        } catch (JSONException e) {
            deleteTree(staging);
            throw new IOException(e);
        } catch (IOException e) {
            deleteTree(staging);
            throw e.getMessage() != null && e.getMessage().contains("dex") ? e : new IOException("Файл не похож на набор патчей (.rvp): " + e.getMessage(), e);
        }
        ImportResult result = new ImportResult();
        Bundle existing = null;
        for (Bundle bundle : list()) {
            if (bundle.title().equals(meta.optString("name"))) {
                existing = bundle;
                break;
            }
        }
        File dir;
        try {
            if (existing != null) {
                dir = existing.dir;
                result.replaced = true;
                result.oldVersion = existing.version;
                meta.put("previousVersion", existing.version);
                meta.put("imported", existing.imported);
                meta.put("enabled", existing.enabled);
                File old = existing.file();
                old.setWritable(true, true);
                old.delete();
                existing.catalog().delete();
            } else {
                dir = new File(root, "b" + System.currentTimeMillis());
                dir.mkdirs();
                meta.put("imported", System.currentTimeMillis());
                meta.put("enabled", true);
            }
            meta.put("updatedAt", System.currentTimeMillis());
        } catch (JSONException e) {
            throw new IOException(e);
        }
        File target = new File(dir, "patches.rvp");
        if (!staged.renameTo(target)) {
            Files.copy(staged.toPath(), target.toPath());
        }
        // Android 14+ разрешает загружать dex только из файлов, недоступных для записи.
        target.setReadOnly();
        deleteTree(staging);
        write(new File(dir, "meta.json"), meta.toString());
        cache.remove(dir.getName());
        result.bundle = load(dir);
        return result;
    }

    synchronized void setEnabled(Bundle bundle, boolean enabled) {
        updateMeta(bundle, "enabled", enabled);
    }

    synchronized void setScanError(Bundle bundle, String error) {
        updateMeta(bundle, "scanError", error == null ? JSONObject.NULL : error);
    }

    private void updateMeta(Bundle bundle, String key, Object value) {
        File metaFile = new File(bundle.dir, "meta.json");
        try {
            JSONObject meta = new JSONObject(read(metaFile));
            meta.put(key, value);
            write(metaFile, meta.toString());
            cache.remove(bundle.id);
        } catch (JSONException | IOException ignored) {
            // Если meta.json не читается, набор и так не отображается.
        }
    }

    synchronized void delete(Bundle bundle) {
        bundle.file().setWritable(true, true);
        deleteTree(bundle.dir);
        cache.remove(bundle.id);
        catalogStamp.remove(bundle.id);
    }

    private static String attribute(Attributes attributes, String name) {
        String value = attributes.getValue(name);
        return value == null ? "" : value.trim();
    }

    private static String stripExtension(String name) {
        if (name == null || name.isEmpty()) {
            return "Патчи";
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder();
        for (byte b : bytes) {
            builder.append(String.format("%02x", b));
        }
        return builder.toString();
    }

    static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    static void write(File file, String text) throws IOException {
        File tmp = new File(file.getPath() + ".tmp");
        Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
        if (!tmp.renameTo(file)) {
            throw new IOException("Не удалось записать " + file.getName());
        }
    }

    static void deleteTree(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
    }

    static long treeSize(File file) {
        if (file == null || !file.exists()) {
            return 0;
        }
        if (file.isFile()) {
            return file.length();
        }
        long total = 0;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                total += treeSize(child);
            }
        }
        return total;
    }
}

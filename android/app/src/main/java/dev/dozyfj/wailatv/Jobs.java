package dev.dozyfj.wailatv;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * История патчинга. Каждая задача — папка files/jobs/&lt;id&gt; с job.json, log.txt, result.json и patched.apk.
 * Пишет в папку только процесс патчера (кроме отметки «прервано»), поэтому общих файлов-баз нет.
 */
final class Jobs {
    static final class Job {
        String id;
        File dir;
        JSONObject spec;
        JSONObject result;
        long created;

        boolean finished() { return result != null; }
        boolean ok() { return result != null && result.optBoolean("ok"); }
        String label() { return spec.optString("label", spec.optString("packageName")); }
        String packageName() { return spec.optString("packageName"); }
        String version() { return spec.optString("versionName"); }
        File output() { return new File(dir, "patched.apk"); }
        File log() { return new File(dir, "log.txt"); }
        boolean hasOutput() { return ok() && output().isFile(); }

        int patchCount() {
            int count = 0;
            JSONArray bundles = spec.optJSONArray("bundles");
            if (bundles != null) {
                for (int i = 0; i < bundles.length(); i++) {
                    JSONArray patches = bundles.optJSONObject(i).optJSONArray("patches");
                    count += patches == null ? 0 : patches.length();
                }
            }
            return count;
        }

        List<String> patchNames() {
            List<String> names = new ArrayList<>();
            JSONArray bundles = spec.optJSONArray("bundles");
            if (bundles != null) {
                for (int i = 0; i < bundles.length(); i++) {
                    JSONArray patches = bundles.optJSONObject(i).optJSONArray("patches");
                    for (int p = 0; patches != null && p < patches.length(); p++) {
                        names.add(patches.optString(p));
                    }
                }
            }
            return names;
        }

        String error() { return result == null ? null : result.optString("error", null); }
    }

    private final File root;

    Jobs(Context context) {
        root = new File(context.getFilesDir(), "jobs");
        root.mkdirs();
    }

    File newDir() {
        File dir = new File(root, "j" + System.currentTimeMillis());
        dir.mkdirs();
        return dir;
    }

    List<Job> list() {
        List<Job> jobs = new ArrayList<>();
        File[] dirs = root.listFiles(File::isDirectory);
        if (dirs != null) {
            for (File dir : dirs) {
                Job job = load(dir);
                if (job != null) {
                    jobs.add(job);
                }
            }
        }
        Collections.sort(jobs, (a, b) -> Long.compare(b.created, a.created));
        return jobs;
    }

    Job find(String id) {
        return id == null ? null : load(new File(root, id));
    }

    Job load(File dir) {
        File specFile = new File(dir, "job.json");
        if (!specFile.isFile()) {
            return null;
        }
        try {
            Job job = new Job();
            job.id = dir.getName();
            job.dir = dir;
            job.spec = new JSONObject(Bundles.read(specFile));
            job.created = job.spec.optLong("created", dir.lastModified());
            File resultFile = new File(dir, "result.json");
            if (resultFile.isFile()) {
                job.result = new JSONObject(Bundles.read(resultFile));
            }
            return job;
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    /** Задача без result.json, которую сервис не выполняет, — процесс был убит. */
    void markInterrupted(Job job) {
        try {
            JSONObject result = new JSONObject()
                    .put("ok", false)
                    .put("error", "Патчинг прерван: процесс патчера был остановлен (нехватка памяти или отмена).")
                    .put("finished", System.currentTimeMillis())
                    .put("interrupted", true);
            Bundles.write(new File(job.dir, "result.json"), result.toString());
            job.result = result;
            String input = job.spec.optString("input");
            if (!input.isEmpty()) {
                new File(input).delete();
            }
        } catch (IOException | JSONException ignored) {
            // Отметка не критична — задача просто останется «в процессе».
        }
    }

    void delete(Job job) {
        Bundles.deleteTree(job.dir);
    }

    long storage() {
        return Bundles.treeSize(root);
    }

    void clear() {
        File[] dirs = root.listFiles();
        if (dirs != null) {
            for (File dir : dirs) {
                Bundles.deleteTree(dir);
            }
        }
    }
}

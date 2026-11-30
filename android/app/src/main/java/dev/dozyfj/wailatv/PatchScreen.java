package dev.dozyfj.wailatv;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Раздел «Патчер»: выбор APK → выбор патчей и опций → запуск, прогресс и результат. */
final class PatchScreen {
    private final MainActivity a;
    private final Ui ui;

    ApkSource.Apk apk;
    private String busy;
    private boolean installedOpen;
    private boolean showSystem;
    private String installedQuery = "";
    private List<ApkSource.Installed> installedCache;
    private String patchQuery = "";

    private final Set<String> selected = new LinkedHashSet<>();
    private final Map<String, JSONObject> options = new HashMap<>();
    private boolean selectionReady;

    // Живые элементы экрана прогресса.
    private ProgressBar progressBar;
    private TextView percentView;
    private LinearLayout stepsBox;
    private TextView logView;
    private ScrollView logScroll;
    private boolean logScheduled;

    PatchScreen(MainActivity activity) {
        this.a = activity;
        this.ui = activity.ui;
    }

    void save(Bundle state) {
        if (apk != null) {
            state.putString("apk", apk.file.getAbsolutePath());
            state.putString("apkOrigin", apk.origin);
        }
    }

    void restore(Bundle state) {
        String path = state.getString("apk");
        if (path != null && new File(path).isFile()) {
            inspect(new File(path), state.getString("apkOrigin"));
        }
    }

    boolean onBack() {
        if (installedOpen && a.tab == MainActivity.TAB_PATCH && a.sub[MainActivity.TAB_PATCH] == 0) {
            installedOpen = false;
            a.renderContent();
            return true;
        }
        return false;
    }

    void render(LinearLayout content, int sub) {
        progressBar = null;
        logView = null;
        stepsBox = null;
        percentView = null;
        if (sub == 0) {
            renderApk(content);
        } else if (sub == 1) {
            renderPatches(content);
        } else {
            renderRun(content);
        }
    }

    // region APK

    private void renderApk(LinearLayout content) {
        if (busy != null) {
            LinearLayout card = ui.newCard();
            LinearLayout row = ui.row();
            ProgressBar spinner = new ProgressBar(a);
            spinner.setIndeterminateTintList(ColorStateList.valueOf(ui.accent()));
            row.addView(spinner, new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)));
            TextView text = ui.body(busy);
            text.setPadding(ui.dp(12), 0, 0, 0);
            row.addView(text);
            card.addView(row);
            content.addView(card, ui.cardParams());
            return;
        }
        if (installedOpen) {
            renderInstalled(content);
            return;
        }
        if (apk == null) {
            LinearLayout card = ui.newCard();
            LinearLayout head = ui.row();
            head.addView(ui.icon(R.drawable.ic_apk, 28, ui.accent()));
            TextView title = ui.title("Выберите APK");
            title.setPadding(ui.dp(10), 0, 0, 0);
            head.addView(title);
            card.addView(head);
            card.addView(ui.body("Файл копируется во внутреннюю папку WailaTV и никуда не отправляется. "
                    + "Нужен цельный APK (не .apks/.xapk/.apkm)."), ui.gap(8));
            android.widget.Button file = ui.button("Выбрать файл APK", true);
            file.setOnClickListener(v -> a.pickFile(MainActivity.REQ_APK, "*/*"));
            card.addView(file, ui.gap(14));
            android.widget.Button installed = ui.button("Из установленных приложений", false);
            installed.setOnClickListener(v -> openInstalled());
            card.addView(installed, ui.gap(8));
            content.addView(card, ui.cardParams());
            renderYouTube(content);
            renderTargets(content);
            return;
        }
        renderApkCard(content);
        renderCompat(content);
    }

    private void renderApkCard(LinearLayout content) {
        LinearLayout card = ui.newCard();
        LinearLayout row = ui.row();
        ImageView icon = new ImageView(a);
        if (apk.icon != null) {
            icon.setImageDrawable(apk.icon);
        } else {
            icon.setImageResource(R.drawable.ic_apk);
            icon.setImageTintList(ColorStateList.valueOf(ui.accent()));
        }
        row.addView(icon, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        LinearLayout texts = ui.column();
        texts.setPadding(ui.dp(12), 0, 0, 0);
        texts.addView(ui.title(apk.label));
        TextView pkg = ui.body(apk.packageName);
        pkg.setTextIsSelectable(true);
        texts.addView(pkg);
        texts.addView(ui.body("Версия " + MainActivity.emptyDash(apk.versionName) + " (" + apk.versionCode + ") · " + ApkSource.size(apk.size)));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(row);
        LinearLayout chips = ui.row();
        chips.addView(ui.chip(apk.origin == null ? "файл" : apk.origin, ui.muted()));
        addSpace(chips);
        if (apk.installedVersion == null) {
            chips.addView(ui.chip("не установлено", ui.muted()));
        } else if (apk.installedVersion.equals(apk.versionName)) {
            chips.addView(ui.chip("установлена эта версия", ui.muted()));
        } else {
            chips.addView(ui.chip("установлена " + apk.installedVersion, ui.muted()));
        }
        card.addView(wrap(chips), ui.gap(10));
        LinearLayout buttons = ui.row();
        android.widget.Button other = ui.button("Другой APK", false);
        other.setOnClickListener(v -> {
            apk = null;
            selectionReady = false;
            a.renderContent();
        });
        buttons.addView(other, new LinearLayout.LayoutParams(0, -2, 1f));
        android.widget.Button next = ui.button("Выбрать патчи →", true);
        next.setOnClickListener(v -> a.selectSub(1));
        LinearLayout.LayoutParams nextParams = new LinearLayout.LayoutParams(0, -2, 1f);
        nextParams.setMarginStart(ui.dp(8));
        buttons.addView(next, nextParams);
        card.addView(buttons, ui.gap(14));
        content.addView(card, ui.cardParams());
    }

    private void renderCompat(LinearLayout content) {
        LinearLayout card = ui.newCard();
        LinearLayout head = ui.row();
        head.addView(ui.icon(R.drawable.ic_shield, 22, ui.accent()));
        TextView title = ui.title("Совместимость");
        title.setPadding(ui.dp(8), 0, 0, 0);
        head.addView(title);
        card.addView(head);
        List<Bundles.Patch> patches = a.bundles.patches();
        if (patches.isEmpty()) {
            card.addView(ui.body(a.scanning.isEmpty()
                    ? "Библиотека патчей пуста. Импортируйте файл .rvp (например, релиз ReVanced Patches) — он хранится локально."
                    : "Набор патчей ещё читается…"), ui.gap(8));
            android.widget.Button go = ui.button("Импортировать патчи", true);
            go.setOnClickListener(v -> a.pickFile(MainActivity.REQ_BUNDLE, "*/*"));
            card.addView(go, ui.gap(12));
            content.addView(card, ui.cardParams());
            return;
        }
        Compat.Report report = Compat.check(patches, apk.packageName, apk.versionName);
        LinearLayout chips = ui.row();
        chips.addView(ui.chip("подходят: " + report.supported.size(), report.supported.isEmpty() ? ui.muted() : ui.success()));
        if (!report.wrongVersion.isEmpty()) {
            addSpace(chips);
            chips.addView(ui.chip("другая версия: " + report.wrongVersion.size(), ui.warning()));
        }
        if (!report.universal.isEmpty()) {
            addSpace(chips);
            chips.addView(ui.chip("универсальные: " + report.universal.size(), ui.muted()));
        }
        card.addView(wrap(chips), ui.gap(10));
        String verdict;
        int color;
        if (report.specific() == 0) {
            verdict = "Для " + apk.packageName + " в библиотеке нет специальных патчей. Доступны только универсальные.";
            color = ui.warning();
        } else if (report.wrongVersion.isEmpty()) {
            verdict = "Версия " + apk.versionName + " поддерживается всеми патчами для этого приложения.";
            color = ui.success();
        } else if (report.supported.isEmpty()) {
            verdict = "Версия " + apk.versionName + " не поддерживается. Рекомендуемая версия: " + MainActivity.emptyDash(report.recommended()) + ".";
            color = ui.danger();
        } else {
            verdict = "Часть патчей рассчитана на другие версии. Рекомендуемая: " + MainActivity.emptyDash(report.recommended()) + ".";
            color = ui.warning();
        }
        TextView verdictView = ui.text(verdict, 14, color, true);
        card.addView(verdictView, ui.gap(10));
        if (!report.versions.isEmpty()) {
            StringBuilder list = new StringBuilder("Поддерживаемые версии: ");
            int shown = 0;
            for (Map.Entry<String, Integer> entry : report.versions.entrySet()) {
                if (shown++ >= 8) {
                    list.append(" …");
                    break;
                }
                if (shown > 1) {
                    list.append(", ");
                }
                list.append(entry.getKey());
            }
            card.addView(ui.body(list.toString()), ui.gap(6));
        } else if (report.anyVersion) {
            card.addView(ui.body("Патчи подходят для любой версии."), ui.gap(6));
        }
        content.addView(card, ui.cardParams());
    }

    static final String YOUTUBE = "com.google.android.youtube";
    static final String GMSCORE = "app.revanced.android.gms";
    static final String GMSCORE_ASSET = "gmscore/gmscore.apk";

    /** YouTube без рекламы на патчах ReVanced: GmsCore для входа в аккаунт + патчи по умолчанию. */
    private void renderYouTube(LinearLayout content) {
        List<Bundles.Patch> patches = a.bundles.patches();
        Map<String, List<Bundles.Patch>> targets = Compat.byPackage(patches);
        List<Bundles.Patch> forYouTube = targets.get(YOUTUBE);
        boolean gmsAsset = hasAsset(GMSCORE_ASSET);
        if (forYouTube == null && !gmsAsset) {
            return;
        }
        LinearLayout card = ui.newCard();
        card.addView(ui.title("YouTube без рекламы"));
        card.addView(ui.body("Как ReVanced: блокировка рекламы, фоновое воспроизведение, SponsorBlock и другие патчи "
                + "из открытого набора ReVanced Patches. Вход в аккаунт Google — через GmsCore от ReVanced."), ui.gap(6));
        if (forYouTube != null) {
            Compat.Report report = Compat.check(forYouTube, YOUTUBE, null);
            String recommended = report.recommended();
            card.addView(ui.text("Нужна версия YouTube: " + (recommended == null ? "любая" : recommended), 14, ui.ink(), true), ui.gap(8));
            card.addView(ui.body("Скачайте цельный APK этой версии (не .apks/.xapk) и выберите его — патчи по умолчанию включатся сами."), ui.gap(2));
        }
        String gms = installedVersion(GMSCORE);
        card.addView(ui.text("GmsCore: " + (gms == null ? "не установлен" : "установлен " + gms), 14,
                gms == null ? ui.warning() : ui.success(), true), ui.gap(8));
        LinearLayout buttons = ui.row();
        if (gmsAsset) {
            android.widget.Button install = ui.button(gms == null ? "Установить GmsCore" : "Обновить GmsCore", gms == null);
            install.setOnClickListener(v -> installGmsCore());
            buttons.addView(install, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        android.widget.Button pick = ui.button("Выбрать APK YouTube", gms != null || !gmsAsset);
        pick.setOnClickListener(v -> a.pickFile(MainActivity.REQ_APK, "*/*"));
        LinearLayout.LayoutParams pickParams = new LinearLayout.LayoutParams(0, -2, 1f);
        if (buttons.getChildCount() > 0) {
            pickParams.setMarginStart(ui.dp(8));
        }
        buttons.addView(pick, pickParams);
        card.addView(buttons, ui.gap(12));
        content.addView(card, ui.cardParams());
    }

    private boolean hasAsset(String name) {
        try (java.io.InputStream in = a.getAssets().open(name)) {
            return in != null;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private void installGmsCore() {
        a.io.execute(() -> {
            try {
                File target = new File(a.getCacheDir(), "gmscore.apk");
                try (java.io.InputStream in = a.getAssets().open(GMSCORE_ASSET);
                     java.io.OutputStream out = new java.io.FileOutputStream(target)) {
                    ApkSource.copy(in, out);
                }
                a.main.post(() -> a.install(target, GMSCORE));
            } catch (Exception e) {
                a.main.post(() -> a.error("GmsCore", e));
            }
        });
    }

    /** Приложения, для которых в библиотеке есть патчи, — быстрый выбор из установленных. */
    private void renderTargets(LinearLayout content) {
        Map<String, List<Bundles.Patch>> targets = Compat.byPackage(a.bundles.patches());
        if (targets.isEmpty()) {
            return;
        }
        LinearLayout card = ui.newCard();
        card.addView(ui.title("Приложения с патчами"));
        card.addView(ui.body("Нажмите, чтобы взять установленную версию. Если она не подходит, выберите APK нужной версии файлом."), ui.gap(4));
        for (Map.Entry<String, List<Bundles.Patch>> entry : targets.entrySet()) {
            String pkg = entry.getKey();
            String installedVersion = installedVersion(pkg);
            Compat.Report report = Compat.check(entry.getValue(), pkg, installedVersion);
            LinearLayout row = ui.column();
            row.setPadding(0, ui.dp(10), 0, ui.dp(4));
            TextView name = ui.text(appLabel(pkg), 15, ui.ink(), true);
            row.addView(name);
            String recommended = report.recommended();
            String line = entry.getValue().size() + " патч(ей)"
                    + (recommended == null ? " · любая версия" : " · рекомендуется " + recommended)
                    + (installedVersion == null ? " · не установлено" : " · установлено " + installedVersion);
            TextView details = ui.body(line);
            details.setTextSize(12);
            row.addView(details);
            if (installedVersion != null) {
                row.setBackground(ui.ripple(null));
                row.setOnClickListener(v -> pickInstalled(pkg));
            }
            card.addView(row);
        }
        content.addView(card, ui.cardParams());
    }

    private String installedVersion(String pkg) {
        try {
            return a.getPackageManager().getPackageInfo(pkg, 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private String appLabel(String pkg) {
        try {
            return a.getPackageManager().getApplicationLabel(a.getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private void pickInstalled(String pkg) {
        if (installedCache != null) {
            for (ApkSource.Installed app : installedCache) {
                if (app.packageName.equals(pkg)) {
                    useInstalled(app);
                    return;
                }
            }
        }
        busy = "Чтение списка приложений…";
        a.renderContent();
        a.io.execute(() -> {
            List<ApkSource.Installed> list = ApkSource.installed(a, true);
            a.main.post(() -> {
                installedCache = list;
                busy = null;
                for (ApkSource.Installed app : list) {
                    if (app.packageName.equals(pkg)) {
                        useInstalled(app);
                        return;
                    }
                }
                a.renderContent();
            });
        });
    }

    private void openInstalled() {
        installedOpen = true;
        if (installedCache == null) {
            busy = "Чтение списка приложений…";
            a.io.execute(() -> {
                List<ApkSource.Installed> list = ApkSource.installed(a, true);
                a.main.post(() -> {
                    installedCache = list;
                    busy = null;
                    a.renderContent();
                });
            });
        }
        a.renderContent();
    }

    private void renderInstalled(LinearLayout content) {
        LinearLayout top = ui.row();
        android.widget.Button back = ui.button("‹ Назад", false);
        back.setOnClickListener(v -> {
            installedOpen = false;
            a.renderContent();
        });
        top.addView(back, new LinearLayout.LayoutParams(-2, -2));
        EditText search = searchField("Поиск приложения", installedQuery);
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(0, -2, 1f);
        searchParams.setMarginStart(ui.dp(8));
        top.addView(search, searchParams);
        content.addView(top, ui.cardParams());
        Switch system = new Switch(a);
        system.setText("Показывать системные");
        system.setTextColor(ui.ink());
        system.setChecked(showSystem);
        content.addView(system, ui.cardParams());
        LinearLayout list = ui.column();
        content.addView(list, new LinearLayout.LayoutParams(-1, -2));
        system.setOnCheckedChangeListener((v, checked) -> {
            showSystem = checked;
            fillInstalled(list);
        });
        search.addTextChangedListener(new SimpleWatcher(text -> {
            installedQuery = text;
            fillInstalled(list);
        }));
        fillInstalled(list);
    }

    private void fillInstalled(LinearLayout list) {
        list.removeAllViews();
        if (installedCache == null) {
            return;
        }
        Map<String, List<Bundles.Patch>> targets = Compat.byPackage(a.bundles.patches());
        String query = installedQuery.trim().toLowerCase(Locale.ROOT);
        List<ApkSource.Installed> withPatches = new ArrayList<>();
        List<ApkSource.Installed> others = new ArrayList<>();
        for (ApkSource.Installed app : installedCache) {
            if (app.system && !showSystem) {
                continue;
            }
            if (!query.isEmpty() && !app.label.toLowerCase(Locale.ROOT).contains(query) && !app.packageName.contains(query)) {
                continue;
            }
            (targets.containsKey(app.packageName) ? withPatches : others).add(app);
        }
        withPatches.addAll(others);
        int shown = 0;
        for (ApkSource.Installed app : withPatches) {
            if (shown++ >= 150) {
                list.addView(ui.body("Показаны первые 150 — уточните поиск."));
                break;
            }
            List<Bundles.Patch> patches = targets.get(app.packageName);
            LinearLayout row = ui.row();
            row.setBackground(ui.ripple(ui.card()));
            row.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
            TextView avatar = ui.text(app.label.isEmpty() ? "?" : app.label.substring(0, 1).toUpperCase(Locale.ROOT), 16, ui.onAccent(), true);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(ui.accentPill(18));
            row.addView(avatar, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
            LinearLayout texts = ui.column();
            texts.setPadding(ui.dp(12), 0, ui.dp(8), 0);
            TextView label = ui.text(app.label, 15, ui.ink(), true);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(label);
            TextView meta = ui.body(app.packageName + " · " + app.versionName);
            meta.setTextSize(12);
            meta.setSingleLine(true);
            meta.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            texts.addView(meta);
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
            if (app.split) {
                row.addView(ui.chip("сплит", ui.muted()));
            } else if (patches != null) {
                Compat.Report report = Compat.check(patches, app.packageName, app.versionName);
                row.addView(ui.chip(patches.size() + " патч.", report.supported.isEmpty() ? ui.warning() : ui.success()));
            }
            row.setOnClickListener(v -> useInstalled(app));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = ui.dp(8);
            list.addView(row, params);
        }
        if (withPatches.isEmpty()) {
            list.addView(ui.body("Ничего не найдено."));
        }
    }

    private void useInstalled(ApkSource.Installed app) {
        if (app.split) {
            new AlertDialog.Builder(a).setTitle("Сплит-APK")
                    .setMessage("«" + app.label + "» установлено из нескольких APK (сплитов). Патчить можно только цельный APK — "
                            + "найдите полный APK версии " + app.versionName + " и выберите его файлом.")
                    .setPositiveButton("Выбрать файл", (d, w) -> a.pickFile(MainActivity.REQ_APK, "*/*"))
                    .setNegativeButton("Закрыть", null).show();
            return;
        }
        installedOpen = false;
        busy = "Копирование «" + app.label + "»…";
        a.renderContent();
        a.io.execute(() -> {
            try {
                File file = ApkSource.copyInstalled(a, app);
                ApkSource.Apk result = ApkSource.inspect(a, file, "установленное");
                a.main.post(() -> setApk(result));
            } catch (Exception e) {
                a.main.post(() -> {
                    busy = null;
                    a.renderContent();
                    a.error("Не удалось взять APK", e);
                });
            }
        });
    }

    void pickFromUri(Uri uri) {
        a.open(MainActivity.TAB_PATCH, 0);
        busy = "Копирование файла…";
        installedOpen = false;
        a.renderContent();
        a.io.execute(() -> {
            File file = null;
            try {
                file = ApkSource.copyFromUri(a, uri);
                ApkSource.Apk result = ApkSource.inspect(a, file, "файл");
                a.main.post(() -> setApk(result));
            } catch (Exception e) {
                if (file != null) {
                    file.delete();
                }
                a.main.post(() -> {
                    busy = null;
                    a.renderContent();
                    a.error("Не удалось открыть APK", e);
                });
            }
        });
    }

    private void inspect(File file, String origin) {
        busy = "Чтение APK…";
        a.io.execute(() -> {
            try {
                ApkSource.Apk result = ApkSource.inspect(a, file, origin);
                a.main.post(() -> setApk(result));
            } catch (Exception e) {
                a.main.post(() -> {
                    busy = null;
                    a.renderContent();
                });
            }
        });
    }

    private void setApk(ApkSource.Apk value) {
        busy = null;
        File old = apk == null ? null : apk.file;
        apk = value;
        selectionReady = false;
        cleanInputs(old);
        a.renderContent();
    }

    /** Удаляет из кэша прошлые копии APK, которые больше не нужны (экономия места). */
    private void cleanInputs(File old) {
        File[] files = ApkSource.inputDir(a).listFiles();
        if (files == null) {
            return;
        }
        String running = null;
        if (a.runningJob != null) {
            Jobs.Job job = a.jobs.find(a.runningJob);
            running = job == null ? null : job.spec.optString("input");
        }
        for (File file : files) {
            if (apk != null && file.equals(apk.file)) {
                continue;
            }
            if (running != null && file.getAbsolutePath().equals(running)) {
                continue;
            }
            file.delete();
        }
    }

    // endregion

    // region Патчи

    void onLibraryChanged() {
        selectionReady = false;
    }

    private void ensureSelection(Compat.Report report) {
        if (selectionReady) {
            return;
        }
        selectionReady = true;
        selected.clear();
        options.clear();
        Set<String> known = new LinkedHashSet<>();
        for (Bundles.Patch patch : allApplicable(report)) {
            known.add(patch.key());
        }
        String saved = a.prefs.getString("sel:" + apk.packageName, null);
        if (saved != null) {
            try {
                JSONObject json = new JSONObject(saved);
                JSONArray keys = json.optJSONArray("patches");
                for (int i = 0; keys != null && i < keys.length(); i++) {
                    if (known.contains(keys.getString(i))) {
                        selected.add(keys.getString(i));
                    }
                }
                JSONObject savedOptions = json.optJSONObject("options");
                if (savedOptions != null) {
                    Iterator<String> it = savedOptions.keys();
                    while (it.hasNext()) {
                        String key = it.next();
                        if (known.contains(key)) {
                            options.put(key, savedOptions.getJSONObject(key));
                        }
                    }
                }
                if (!selected.isEmpty()) {
                    return;
                }
            } catch (JSONException ignored) {
                // Повреждённый выбор — берём значения по умолчанию.
            }
        }
        applyDefaults(report);
    }

    private void applyDefaults(Compat.Report report) {
        selected.clear();
        for (Bundles.Patch patch : report.supported) {
            if (patch.use) {
                selected.add(patch.key());
            }
        }
        for (Bundles.Patch patch : report.universal) {
            if (patch.use) {
                selected.add(patch.key());
            }
        }
    }

    private List<Bundles.Patch> allApplicable(Compat.Report report) {
        List<Bundles.Patch> list = new ArrayList<>(report.supported);
        list.addAll(report.wrongVersion);
        list.addAll(report.universal);
        return list;
    }

    private boolean allowMismatch() {
        return a.prefs.getBoolean("allowMismatch", false);
    }

    private void renderPatches(LinearLayout content) {
        if (apk == null) {
            hint(content, "Сначала выберите APK", "Патчи подбираются под конкретное приложение и его версию.", "Выбрать APK", () -> a.selectSub(0));
            return;
        }
        List<Bundles.Patch> patches = a.bundles.patches();
        if (patches.isEmpty()) {
            hint(content, "Нет патчей", a.scanning.isEmpty() ? "Импортируйте набор патчей (.rvp) в библиотеку." : "Набор патчей ещё читается…",
                    "Импортировать .rvp", () -> a.pickFile(MainActivity.REQ_BUNDLE, "*/*"));
            return;
        }
        Compat.Report report = Compat.check(patches, apk.packageName, apk.versionName);
        ensureSelection(report);

        LinearLayout summary = ui.newCard();
        TextView counter = ui.title("");
        summary.addView(counter);
        summary.addView(ui.body(apk.label + " " + apk.versionName), ui.gap(2));
        LinearLayout quick = ui.row();
        TextView defaults = smallAction("По умолчанию");
        TextView all = smallAction("Все подходящие");
        TextView none = smallAction("Снять все");
        quick.addView(defaults);
        addSpace(quick);
        quick.addView(all);
        addSpace(quick);
        quick.addView(none);
        summary.addView(wrap(quick), ui.gap(10));
        if (!report.wrongVersion.isEmpty()) {
            Switch mismatch = new Switch(a);
            mismatch.setText("Разрешить патчи для других версий (" + report.wrongVersion.size() + ")");
            mismatch.setTextColor(ui.ink());
            mismatch.setChecked(allowMismatch());
            mismatch.setOnCheckedChangeListener((v, checked) -> {
                a.prefs.edit().putBoolean("allowMismatch", checked).apply();
                if (!checked) {
                    for (Bundles.Patch patch : report.wrongVersion) {
                        selected.remove(patch.key());
                    }
                }
                a.renderContent();
            });
            summary.addView(mismatch, ui.gap(8));
        }
        android.widget.Button go = ui.button("Далее → Запуск", true);
        go.setOnClickListener(v -> a.selectSub(2));
        summary.addView(go, ui.gap(12));
        content.addView(summary, ui.cardParams());

        EditText search = searchField("Поиск патча", patchQuery);
        content.addView(search, ui.cardParams());
        LinearLayout list = ui.column();
        content.addView(list, new LinearLayout.LayoutParams(-1, -2));
        Runnable refresh = () -> {
            counter.setText("Выбрано патчей: " + selected.size());
            fillPatches(list, report, counter);
        };
        defaults.setOnClickListener(v -> {
            applyDefaults(report);
            options.clear();
            refresh.run();
        });
        all.setOnClickListener(v -> {
            for (Bundles.Patch patch : report.supported) {
                selected.add(patch.key());
            }
            refresh.run();
        });
        none.setOnClickListener(v -> {
            selected.clear();
            refresh.run();
        });
        search.addTextChangedListener(new SimpleWatcher(text -> {
            patchQuery = text;
            fillPatches(list, report, counter);
        }));
        refresh.run();
    }

    private void fillPatches(LinearLayout list, Compat.Report report, TextView counter) {
        list.removeAllViews();
        section(list, "Подходят для версии " + apk.versionName, report.supported, true, counter);
        section(list, "Для других версий", report.wrongVersion, allowMismatch(), counter);
        section(list, "Универсальные", report.universal, true, counter);
    }

    private void section(LinearLayout list, String title, List<Bundles.Patch> patches, boolean enabled, TextView counter) {
        String query = patchQuery.trim().toLowerCase(Locale.ROOT);
        List<Bundles.Patch> shown = new ArrayList<>();
        for (Bundles.Patch patch : patches) {
            if (query.isEmpty() || patch.name.toLowerCase(Locale.ROOT).contains(query)
                    || (patch.description != null && patch.description.toLowerCase(Locale.ROOT).contains(query))) {
                shown.add(patch);
            }
        }
        if (shown.isEmpty()) {
            return;
        }
        TextView header = ui.text(title + " · " + shown.size(), 13, ui.muted(), true);
        header.setPadding(ui.dp(4), ui.dp(6), 0, ui.dp(6));
        list.addView(header);
        for (Bundles.Patch patch : shown) {
            list.addView(patchRow(patch, enabled, counter), ui.cardParams());
        }
    }

    private View patchRow(Bundles.Patch patch, boolean enabled, TextView counter) {
        LinearLayout card = ui.newCard();
        card.setPadding(ui.dp(12), ui.dp(10), ui.dp(14), ui.dp(10));
        LinearLayout row = ui.row();
        row.setGravity(Gravity.TOP);
        CheckBox check = new CheckBox(a);
        check.setButtonTintList(ColorStateList.valueOf(ui.accent()));
        check.setChecked(selected.contains(patch.key()));
        check.setEnabled(enabled);
        row.addView(check);
        LinearLayout texts = ui.column();
        TextView name = ui.text(patch.name, 15, enabled ? ui.ink() : ui.muted(), true);
        texts.addView(name);
        if (patch.description != null && !patch.description.isEmpty()) {
            TextView description = ui.body(patch.description);
            description.setTextSize(13);
            texts.addView(description);
        }
        LinearLayout chips = ui.row();
        if (!patch.use) {
            chips.addView(ui.chip("не по умолчанию", ui.muted()));
        }
        if (a.bundles.enabled().size() > 1) {
            addSpaceIfNeeded(chips);
            chips.addView(ui.chip(patch.bundle.title(), ui.muted()));
        }
        if (!patch.options.isEmpty()) {
            addSpaceIfNeeded(chips);
            TextView optionsChip = ui.chip("⚙ опции · " + patch.options.size() + (options.containsKey(patch.key()) ? " ✎" : ""), ui.accent());
            optionsChip.setOnClickListener(v -> editOptions(patch, () -> a.renderContent()));
            chips.addView(optionsChip);
        }
        if (chips.getChildCount() > 0) {
            texts.addView(wrap(chips), ui.gap(6));
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(row);
        View.OnClickListener toggle = v -> {
            if (!enabled) {
                a.toast("Патч рассчитан на другую версию. Включите «Разрешить патчи для других версий».");
                return;
            }
            boolean now = !selected.contains(patch.key());
            if (now) {
                selected.add(patch.key());
            } else {
                selected.remove(patch.key());
            }
            check.setChecked(now);
            counter.setText("Выбрано патчей: " + selected.size());
        };
        check.setOnClickListener(v -> {
            check.setChecked(!check.isChecked());
            toggle.onClick(v);
        });
        card.setOnClickListener(toggle);
        return card;
    }

    private void editOptions(Bundles.Patch patch, Runnable after) {
        JSONObject current = options.containsKey(patch.key()) ? options.get(patch.key()) : new JSONObject();
        LinearLayout form = ui.column();
        form.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8));
        Map<Bundles.Option, View> editors = new LinkedHashMap<>();
        for (Bundles.Option option : patch.options) {
            TextView key = ui.text(option.key + (option.required ? " *" : ""), 15, ui.ink(), true);
            form.addView(key, ui.gap(12));
            if (option.description != null && !option.description.isEmpty()) {
                form.addView(ui.body(option.description));
            }
            Object value = current.has(option.key) ? current.opt(option.key) : option.defaultValue;
            View editor;
            if (option.isBoolean()) {
                Switch toggle = new Switch(a);
                toggle.setText("Включено");
                toggle.setTextColor(ui.ink());
                toggle.setChecked(Boolean.TRUE.equals(value) || "true".equals(String.valueOf(value)));
                editor = toggle;
            } else if (option.isEditable()) {
                EditText field = new EditText(a);
                field.setTextColor(ui.ink());
                field.setHintTextColor(ui.muted());
                field.setText(display(value));
                if (option.isNumber()) {
                    boolean decimal = "Float".equals(option.type) || "Double".equals(option.type);
                    field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED
                            | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
                } else if (option.isStringList()) {
                    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                    field.setHint("По одному значению в строке");
                } else {
                    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                }
                editor = field;
                if (!option.presetLabels.isEmpty()) {
                    LinearLayout presets = ui.row();
                    for (int i = 0; i < option.presetLabels.size(); i++) {
                        Object preset = option.presetValues.get(i);
                        if (presets.getChildCount() > 0) {
                            addSpace(presets);
                        }
                        TextView chip = ui.chip(option.presetLabels.get(i), ui.accent());
                        chip.setOnClickListener(v -> field.setText(display(preset)));
                        presets.addView(chip);
                    }
                    form.addView(wrap(presets), ui.gap(6));
                }
            } else {
                editor = ui.body("Тип «" + option.type + "» задаётся только значением по умолчанию: " + display(option.defaultValue));
            }
            editors.put(option, editor);
            form.addView(editor, ui.gap(4));
        }
        ScrollView scroller = new ScrollView(a);
        scroller.addView(form);
        new AlertDialog.Builder(a)
                .setTitle("Опции: " + patch.name)
                .setView(scroller)
                .setPositiveButton("Сохранить", (d, w) -> {
                    JSONObject result = new JSONObject();
                    try {
                        for (Map.Entry<Bundles.Option, View> entry : editors.entrySet()) {
                            Bundles.Option option = entry.getKey();
                            Object value = read(option, entry.getValue());
                            if (value == NO_VALUE) {
                                continue;
                            }
                            if (option.required && value == JSONObject.NULL) {
                                throw new IllegalArgumentException("«" + option.key + "» обязательна");
                            }
                            if (!sameAsDefault(option, value)) {
                                result.put(option.key, value);
                            }
                        }
                        if (result.length() == 0) {
                            options.remove(patch.key());
                        } else {
                            options.put(patch.key(), result);
                        }
                        after.run();
                    } catch (Exception e) {
                        a.toast("Опции не сохранены: " + e.getMessage());
                    }
                })
                .setNeutralButton("Сбросить", (d, w) -> {
                    options.remove(patch.key());
                    after.run();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private static final Object NO_VALUE = new Object();

    private Object read(Bundles.Option option, View editor) throws JSONException {
        if (editor instanceof Switch) {
            return ((Switch) editor).isChecked();
        }
        if (!(editor instanceof EditText)) {
            return NO_VALUE;
        }
        String text = ((EditText) editor).getText().toString();
        if (text.trim().isEmpty()) {
            return JSONObject.NULL;
        }
        if (option.isStringList()) {
            JSONArray array = new JSONArray();
            for (String line : text.split("\n")) {
                if (!line.trim().isEmpty()) {
                    array.put(line.trim());
                }
            }
            return array;
        }
        if (option.isNumber()) {
            String number = text.trim().replace(',', '.');
            switch (option.type) {
                case "Int":
                    return Integer.parseInt(number);
                case "Long":
                    return Long.parseLong(number);
                default:
                    return Double.parseDouble(number);
            }
        }
        return text;
    }

    private static boolean sameAsDefault(Bundles.Option option, Object value) {
        Object def = option.defaultValue;
        if (def == null || def == JSONObject.NULL) {
            return value == JSONObject.NULL;
        }
        if (def instanceof Number && value instanceof Number) {
            return ((Number) def).doubleValue() == ((Number) value).doubleValue();
        }
        return String.valueOf(def).equals(String.valueOf(value));
    }

    private static String display(Object value) {
        if (value == null || value == JSONObject.NULL) {
            return "";
        }
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < array.length(); i++) {
                if (i > 0) {
                    builder.append('\n');
                }
                builder.append(array.opt(i));
            }
            return builder.toString();
        }
        return String.valueOf(value);
    }

    // endregion

    // region Запуск и прогресс

    private void renderRun(LinearLayout content) {
        if (a.runningJob != null) {
            renderProgress(content);
            return;
        }
        Jobs.Job last = a.jobs.find(a.lastJob);
        if (last != null && last.finished()) {
            renderResult(content, last);
        }
        if (apk == null) {
            if (last == null) {
                hint(content, "Нечего запускать", "Выберите APK и патчи — здесь появится запуск и ход патчинга.", "Выбрать APK", () -> a.selectSub(0));
            }
            return;
        }
        List<Bundles.Patch> patches = a.bundles.patches();
        Compat.Report report = Compat.check(patches, apk.packageName, apk.versionName);
        if (!patches.isEmpty()) {
            ensureSelection(report);
        }
        List<Bundles.Patch> chosen = chosen(patches);
        LinearLayout card = ui.newCard();
        card.addView(ui.title(last != null && last.finished() ? "Новый запуск" : "Готово к патчингу"));
        card.addView(ui.body(apk.label + " · " + apk.packageName + " · " + apk.versionName), ui.gap(4));
        card.addView(ui.body("Патчей: " + chosen.size() + " · ключ подписи: " + a.keys.alias()), ui.gap(2));
        if (!chosen.isEmpty()) {
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < chosen.size() && i < 12; i++) {
                names.append(i == 0 ? "" : ", ").append(chosen.get(i).name);
            }
            if (chosen.size() > 12) {
                names.append(" и ещё ").append(chosen.size() - 12);
            }
            TextView list = ui.body(names.toString());
            list.setTextSize(12);
            card.addView(list, ui.gap(8));
        }
        int mismatched = 0;
        for (Bundles.Patch patch : chosen) {
            if (Compat.state(patch, apk.packageName, apk.versionName) == Compat.WRONG_VERSION) {
                mismatched++;
            }
        }
        if (mismatched > 0) {
            card.addView(ui.text("⚠ " + mismatched + " патч(ей) рассчитаны на другую версию — результат может не работать.", 13, ui.warning(), true), ui.gap(8));
        }
        android.widget.Button start = ui.button("Пропатчить", true);
        start.setEnabled(!chosen.isEmpty());
        start.setAlpha(chosen.isEmpty() ? 0.5f : 1f);
        start.setOnClickListener(v -> start(chosen));
        card.addView(start, ui.gap(14));
        if (chosen.isEmpty()) {
            card.addView(ui.body("Не выбрано ни одного патча."), ui.gap(6));
        }
        content.addView(card, ui.cardParams());
    }

    private List<Bundles.Patch> chosen(List<Bundles.Patch> patches) {
        List<Bundles.Patch> result = new ArrayList<>();
        for (Bundles.Patch patch : patches) {
            if (selected.contains(patch.key())) {
                result.add(patch);
            }
        }
        return result;
    }

    private void start(List<Bundles.Patch> chosen) {
        if (a.runningJob != null) {
            a.toast("Патчинг уже идёт");
            return;
        }
        if (!apk.file.isFile()) {
            a.toast("Файл APK больше не доступен — выберите его заново.");
            apk = null;
            a.open(MainActivity.TAB_PATCH, 0);
            return;
        }
        try {
            Map<String, JSONObject> byBundle = new LinkedHashMap<>();
            for (Bundles.Patch patch : chosen) {
                JSONObject spec = byBundle.get(patch.bundle.id);
                if (spec == null) {
                    spec = new JSONObject()
                            .put("id", patch.bundle.id)
                            .put("path", patch.bundle.file().getAbsolutePath())
                            .put("name", patch.bundle.title())
                            .put("version", patch.bundle.version)
                            .put("patches", new JSONArray())
                            .put("options", new JSONObject());
                    byBundle.put(patch.bundle.id, spec);
                }
                spec.getJSONArray("patches").put(patch.name);
                JSONObject values = options.get(patch.key());
                if (values != null) {
                    spec.getJSONObject("options").put(patch.name, values);
                }
            }
            File dir = a.jobs.newDir();
            JSONObject job = new JSONObject()
                    .put("created", System.currentTimeMillis())
                    .put("input", apk.file.getAbsolutePath())
                    .put("deleteInput", false)
                    .put("packageName", apk.packageName)
                    .put("versionName", apk.versionName)
                    .put("versionCode", apk.versionCode)
                    .put("label", apk.label)
                    .put("apkSize", apk.size)
                    .put("origin", apk.origin)
                    .put("bundles", new JSONArray(byBundle.values()))
                    .put("keystore", a.keys.file().getAbsolutePath())
                    .put("alias", a.keys.alias())
                    .put("password", a.keys.password())
                    .put("signer", "WailaTV")
                    .put("continueOnError", a.prefs.getBoolean("continueOnError", false))
                    .put("keepTemp", a.prefs.getBoolean("keepTemp", false));
            Bundles.write(new File(dir, "job.json"), job.toString());
            JSONObject selection = new JSONObject().put("patches", new JSONArray(selected));
            JSONObject savedOptions = new JSONObject();
            for (Map.Entry<String, JSONObject> entry : options.entrySet()) {
                savedOptions.put(entry.getKey(), entry.getValue());
            }
            selection.put("options", savedOptions);
            a.prefs.edit().putString("sel:" + apk.packageName, selection.toString()).apply();
            a.startPatching(job, dir);
        } catch (Exception e) {
            a.error("Не удалось запустить патчинг", e);
        }
    }

    private void renderProgress(LinearLayout content) {
        Jobs.Job job = a.jobs.find(a.runningJob);
        LinearLayout card = ui.newCard();
        LinearLayout head = ui.row();
        TextView title = ui.title(job == null ? "Патчинг" : "Патчинг «" + job.label() + "»");
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        percentView = ui.text("", 15, ui.accent(), true);
        head.addView(percentView);
        card.addView(head);
        progressBar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(ColorStateList.valueOf(ui.accent()));
        progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(ui.outline()));
        card.addView(progressBar, ui.gap(10));
        stepsBox = ui.column();
        card.addView(stepsBox, ui.gap(8));
        android.widget.Button cancel = ui.button("Отменить", false);
        cancel.setOnClickListener(v -> a.cancelPatching());
        card.addView(cancel, ui.gap(12));
        content.addView(card, ui.cardParams());

        LinearLayout logCard = ui.newCard();
        logCard.addView(ui.title("Журнал"));
        logScroll = new ScrollView(a);
        logScroll.setNestedScrollingEnabled(true);
        logView = ui.mono("");
        logScroll.addView(logView);
        logCard.addView(logScroll, new LinearLayout.LayoutParams(-1, ui.dp(280)));
        content.addView(logCard, ui.cardParams());
        onProgress();
        refreshLog();
    }

    void onProgress() {
        if (progressBar == null || !progressBar.isAttachedToWindow()) {
            if (a.tab == MainActivity.TAB_PATCH && a.sub[MainActivity.TAB_PATCH] == 2 && a.runningJob != null && progressBar == null) {
                a.renderContent();
            }
            return;
        }
        progressBar.setProgress(a.runPercent);
        percentView.setText(a.runPercent + "%");
        stepsBox.removeAllViews();
        for (int i = 0; i < Protocol.STEPS.length - 1; i++) {
            String mark;
            int color;
            String text = Protocol.STEPS[i];
            if (i < a.runStep) {
                mark = "✓ ";
                color = ui.success();
            } else if (i == a.runStep) {
                mark = "● ";
                color = ui.ink();
                if (!a.runDetail.isEmpty()) {
                    text += " — " + a.runDetail;
                }
            } else {
                mark = "○ ";
                color = ui.muted();
            }
            TextView line = ui.text(mark + text, 14, color, i == a.runStep);
            line.setSingleLine(true);
            line.setEllipsize(TextUtils.TruncateAt.END);
            line.setPadding(0, ui.dp(3), 0, ui.dp(3));
            stepsBox.addView(line);
        }
    }

    void onLog(String level, String line) {
        if (logView == null || logScheduled) {
            return;
        }
        logScheduled = true;
        a.main.postDelayed(() -> {
            logScheduled = false;
            refreshLog();
        }, 200);
    }

    private void refreshLog() {
        if (logView == null) {
            return;
        }
        StringBuilder text = new StringBuilder();
        int skip = Math.max(0, a.runLog.size() - 150);
        int index = 0;
        for (String line : a.runLog) {
            if (index++ < skip) {
                continue;
            }
            text.append(line.length() > 600 ? line.substring(0, 600) + "…" : line).append('\n');
        }
        logView.setText(text);
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void renderResult(LinearLayout content, Jobs.Job job) {
        LinearLayout card = ui.newCard();
        boolean ok = job.ok();
        LinearLayout head = ui.row();
        head.addView(ui.chip(ok ? "Готово" : "Ошибка", ok ? ui.success() : ui.danger()));
        TextView title = ui.title(" " + job.label() + " " + job.version());
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(head);
        long duration = job.result.optLong("durationMs") / 1000;
        if (ok) {
            card.addView(ui.body("Применено патчей: " + job.result.optJSONArray("applied").length()
                    + " · " + ApkSource.size(job.output().length()) + " · " + duration + " с"), ui.gap(8));
            LinearLayout buttons = ui.row();
            android.widget.Button install = ui.button("Установить", true);
            install.setOnClickListener(v -> a.install(job.output(), job.packageName()));
            buttons.addView(install, new LinearLayout.LayoutParams(0, -2, 1f));
            android.widget.Button save = ui.button("Сохранить APK", false);
            save.setOnClickListener(v -> a.saveFile(job.output(), fileName(job), "application/vnd.android.package-archive"));
            LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0, -2, 1f);
            saveParams.setMarginStart(ui.dp(8));
            buttons.addView(save, saveParams);
            card.addView(buttons, ui.gap(12));
        } else {
            String error = job.error();
            TextView message = ui.text(error == null ? "Неизвестная ошибка" : (error.length() > 700 ? error.substring(0, 700) + "…" : error), 13, ui.danger(), false);
            message.setTextIsSelectable(true);
            card.addView(message, ui.gap(8));
            JSONArray failed = job.result.optJSONArray("failed");
            if (failed != null && failed.length() > 0) {
                StringBuilder names = new StringBuilder("Не применились: ");
                for (int i = 0; i < failed.length(); i++) {
                    names.append(i == 0 ? "" : ", ").append(failed.optJSONObject(i).optString("name"));
                }
                card.addView(ui.body(names.toString()), ui.gap(6));
            }
        }
        android.widget.Button log = ui.button("Открыть журнал", false);
        log.setOnClickListener(v -> a.historyScreen.showLog(job));
        card.addView(log, ui.gap(8));
        content.addView(card, ui.cardParams());
    }

    static String fileName(Jobs.Job job) {
        String label = job.label().replaceAll("[^\\p{L}\\p{N}._-]+", "-");
        return label + "-" + job.version() + "-wailatv.apk";
    }

    // endregion

    // region Вспомогательное

    private void hint(LinearLayout content, String title, String body, String action, Runnable onClick) {
        LinearLayout card = ui.newCard();
        card.addView(ui.title(title));
        card.addView(ui.body(body), ui.gap(6));
        android.widget.Button button = ui.button(action, true);
        button.setOnClickListener(v -> onClick.run());
        card.addView(button, ui.gap(12));
        content.addView(card, ui.cardParams());
    }

    EditText searchField(String hint, String value) {
        EditText search = new EditText(a);
        search.setHint(hint);
        search.setText(value);
        search.setSingleLine(true);
        search.setTextColor(ui.ink());
        search.setHintTextColor(ui.muted());
        search.setBackground(ui.glass(22));
        search.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10));
        search.setCompoundDrawablePadding(ui.dp(8));
        android.graphics.drawable.Drawable lens = a.getDrawable(R.drawable.ic_search).mutate();
        lens.setTint(ui.muted());
        lens.setBounds(0, 0, ui.dp(18), ui.dp(18));
        search.setCompoundDrawablesRelative(lens, null, null, null);
        return search;
    }

    private TextView smallAction(String label) {
        TextView view = ui.text(label, 13, ui.ink(), true);
        view.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        view.setBackground(ui.ripple(ui.glass(16)));
        view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    void addSpace(LinearLayout row) {
        View space = new View(a);
        row.addView(space, new LinearLayout.LayoutParams(ui.dp(6), 1));
    }

    private void addSpaceIfNeeded(LinearLayout row) {
        if (row.getChildCount() > 0) {
            addSpace(row);
        }
    }

    HorizontalScrollView wrap(LinearLayout row) {
        HorizontalScrollView scroller = new HorizontalScrollView(a);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.addView(row);
        return scroller;
    }

    static final class SimpleWatcher implements TextWatcher {
        interface OnText {
            void changed(String text);
        }

        private final OnText listener;

        SimpleWatcher(OnText listener) {
            this.listener = listener;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {}

        @Override
        public void afterTextChanged(Editable s) {
            listener.changed(s.toString());
        }
    }

    // endregion
}

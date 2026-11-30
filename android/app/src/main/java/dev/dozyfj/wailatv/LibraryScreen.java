package dev.dozyfj.wailatv;

import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Раздел «Библиотека»: наборы патчей (импорт/ручное обновление), все патчи и приложения. */
final class LibraryScreen {
    private final MainActivity a;
    private final Ui ui;
    private String query = "";

    LibraryScreen(MainActivity activity) {
        this.a = activity;
        this.ui = activity.ui;
    }

    void render(LinearLayout content, int sub) {
        if (sub == 0) {
            renderBundles(content);
        } else if (sub == 1) {
            renderAll(content);
        } else {
            renderApps(content);
        }
    }

    private void renderBundles(LinearLayout content) {
        LinearLayout intro = ui.newCard();
        LinearLayout head = ui.row();
        head.addView(ui.icon(R.drawable.ic_import, 24, ui.accent()));
        TextView title = ui.title("Импорт и обновление патчей");
        title.setPadding(ui.dp(8), 0, 0, 0);
        head.addView(title);
        intro.addView(head);
        intro.addView(ui.body("WailaTV не ходит в интернет. Свежий набор ReVanced Patches встроен в APK при сборке; "
                + "новую версию (.rvp) можно скачать любым способом и импортировать — набор с тем же именем заменяется."), ui.gap(6));
        android.widget.Button pick = ui.button("Импортировать .rvp", true);
        pick.setOnClickListener(v -> a.pickFile(MainActivity.REQ_BUNDLE, "*/*"));
        intro.addView(pick, ui.gap(12));
        if (a.hasBundledPatches()) {
            android.widget.Button bundled = ui.button("Восстановить встроенный набор", false);
            bundled.setOnClickListener(v -> a.restoreBundledPatches());
            intro.addView(bundled, ui.gap(8));
        }
        content.addView(intro, ui.cardParams());

        List<Bundles.Bundle> list = a.bundles.list();
        if (list.isEmpty()) {
            content.addView(ui.body("Наборов пока нет."));
            return;
        }
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
        for (Bundles.Bundle bundle : list) {
            LinearLayout card = ui.newCard();
            LinearLayout row = ui.row();
            TextView name = ui.title(bundle.title());
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            Switch enabled = new Switch(a);
            enabled.setChecked(bundle.enabled);
            enabled.setContentDescription("Использовать набор");
            enabled.setOnCheckedChangeListener((v, checked) -> {
                a.bundles.setEnabled(bundle, checked);
                a.patchScreen.onLibraryChanged();
                a.updateStatus();
            });
            row.addView(enabled);
            card.addView(row);
            boolean scanning = a.scanning.contains(bundle.dir.getAbsolutePath());
            String state = scanning ? "читается…"
                    : bundle.patches != null ? "патчей: " + bundle.patches.size()
                    : "не прочитан";
            card.addView(ui.body("Версия " + MainActivity.emptyDash(bundle.version) + " · " + state + " · " + ApkSource.size(bundle.size)), ui.gap(4));
            if (bundle.previousVersion != null && !bundle.previousVersion.isEmpty()) {
                card.addView(ui.body("Обновлён с " + bundle.previousVersion), ui.gap(2));
            }
            if (bundle.description != null && !bundle.description.isEmpty()) {
                card.addView(ui.body(bundle.description), ui.gap(4));
            }
            String meta = "Импортирован " + format.format(new Date(bundle.imported))
                    + (bundle.author.isEmpty() ? "" : " · " + bundle.author)
                    + (bundle.license.isEmpty() ? "" : " · " + bundle.license);
            TextView metaView = ui.body(meta);
            metaView.setTextSize(12);
            card.addView(metaView, ui.gap(4));
            if (bundle.sha256 != null && !bundle.sha256.isEmpty()) {
                TextView sha = ui.mono("SHA-256 " + bundle.sha256);
                sha.setTextColor(ui.muted());
                card.addView(sha, ui.gap(4));
            }
            if (bundle.scanError != null && !scanning) {
                TextView error = ui.text("Ошибка чтения: " + bundle.scanError, 13, ui.danger(), false);
                card.addView(error, ui.gap(6));
            }
            LinearLayout buttons = ui.row();
            android.widget.Button update = ui.button("Обновить файлом", false);
            update.setOnClickListener(v -> a.pickFile(MainActivity.REQ_BUNDLE, "*/*"));
            buttons.addView(update, new LinearLayout.LayoutParams(0, -2, 1f));
            android.widget.Button more = ui.button(bundle.patches == null && !scanning ? "Прочитать" : "Удалить", false);
            more.setOnClickListener(v -> {
                if (bundle.patches == null && !scanning) {
                    a.scanBundle(bundle);
                    a.renderContent();
                } else {
                    a.confirm("Удалить набор?", "«" + bundle.title() + "» будет удалён из библиотеки.", "Удалить", () -> {
                        a.bundles.delete(bundle);
                        a.patchScreen.onLibraryChanged();
                        a.renderContent();
                    });
                }
            });
            LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(0, -2, 1f);
            moreParams.setMarginStart(ui.dp(8));
            buttons.addView(more, moreParams);
            card.addView(buttons, ui.gap(12));
            content.addView(card, ui.cardParams());
        }
    }

    private void renderAll(LinearLayout content) {
        List<Bundles.Patch> patches = a.bundles.patches();
        if (patches.isEmpty()) {
            content.addView(ui.body("Нет прочитанных включённых наборов. Импортируйте .rvp во вкладке «Наборы»."));
            return;
        }
        EditText search = a.patchScreen.searchField("Поиск по " + patches.size() + " патчам", query);
        content.addView(search, ui.cardParams());
        LinearLayout list = ui.column();
        content.addView(list);
        search.addTextChangedListener(new PatchScreen.SimpleWatcher(text -> {
            query = text;
            fillAll(list, patches);
        }));
        fillAll(list, patches);
    }

    private void fillAll(LinearLayout list, List<Bundles.Patch> patches) {
        list.removeAllViews();
        String q = query.trim().toLowerCase(Locale.ROOT);
        int shown = 0;
        for (Bundles.Patch patch : patches) {
            if (!q.isEmpty() && !patch.name.toLowerCase(Locale.ROOT).contains(q)
                    && !patch.description.toLowerCase(Locale.ROOT).contains(q)
                    && !targetsText(patch).toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            if (shown++ >= 200) {
                list.addView(ui.body("Показаны первые 200 — уточните поиск."));
                break;
            }
            LinearLayout card = ui.newCard();
            card.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
            card.addView(ui.text(patch.name, 15, ui.ink(), true));
            if (!patch.description.isEmpty()) {
                TextView description = ui.body(patch.description);
                description.setTextSize(13);
                card.addView(description);
            }
            TextView targets = ui.body(targetsText(patch) + (patch.options.isEmpty() ? "" : " · опций: " + patch.options.size())
                    + (patch.use ? "" : " · не по умолчанию"));
            targets.setTextSize(12);
            targets.setMaxLines(3);
            targets.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(targets, ui.gap(4));
            list.addView(card, ui.cardParams());
        }
        if (shown == 0) {
            list.addView(ui.body("Ничего не найдено."));
        }
    }

    private static String targetsText(Bundles.Patch patch) {
        if (patch.targets == null) {
            return "Универсальный";
        }
        StringBuilder builder = new StringBuilder();
        for (Bundles.Target target : patch.targets) {
            if (builder.length() > 0) {
                builder.append("; ");
            }
            builder.append(target.packageName);
            if (target.versions != null && !target.versions.isEmpty()) {
                List<String> versions = new ArrayList<>(target.versions);
                versions.sort((x, y) -> Compat.compareVersions(y, x));
                builder.append(" (").append(versions.get(0));
                if (versions.size() > 1) {
                    builder.append(" и ещё ").append(versions.size() - 1);
                }
                builder.append(')');
            }
        }
        return builder.toString();
    }

    private void renderApps(LinearLayout content) {
        Map<String, List<Bundles.Patch>> byPackage = Compat.byPackage(a.bundles.patches());
        if (byPackage.isEmpty()) {
            content.addView(ui.body("В библиотеке нет патчей для конкретных приложений."));
            return;
        }
        for (Map.Entry<String, List<Bundles.Patch>> entry : byPackage.entrySet()) {
            String pkg = entry.getKey();
            String installed;
            String label = pkg;
            try {
                android.content.pm.PackageInfo info = a.getPackageManager().getPackageInfo(pkg, 0);
                installed = info.versionName;
                label = a.getPackageManager().getApplicationLabel(info.applicationInfo).toString();
            } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                installed = null;
            }
            Compat.Report report = Compat.check(entry.getValue(), pkg, installed);
            LinearLayout card = ui.newCard();
            card.addView(ui.title(label));
            TextView pkgView = ui.body(pkg);
            pkgView.setTextSize(12);
            card.addView(pkgView);
            LinearLayout chips = ui.row();
            chips.addView(ui.chip("патчей: " + entry.getValue().size(), ui.accent()));
            a.patchScreen.addSpace(chips);
            if (installed == null) {
                chips.addView(ui.chip("не установлено", ui.muted()));
            } else {
                boolean fits = report.wrongVersion.isEmpty() && !report.supported.isEmpty();
                chips.addView(ui.chip("установлено " + installed, fits ? ui.success() : ui.warning()));
            }
            card.addView(a.patchScreen.wrap(chips), ui.gap(8));
            String recommended = report.recommended();
            StringBuilder versions = new StringBuilder(report.anyVersion && report.versions.isEmpty() ? "Любая версия" : "Версии: ");
            int i = 0;
            for (String version : report.versions.keySet()) {
                if (i++ >= 10) {
                    versions.append(" …");
                    break;
                }
                versions.append(i == 1 ? "" : ", ").append(version);
            }
            card.addView(ui.body(versions + (recommended == null ? "" : "\nРекомендуется: " + recommended)), ui.gap(6));
            content.addView(card, ui.cardParams());
        }
    }
}

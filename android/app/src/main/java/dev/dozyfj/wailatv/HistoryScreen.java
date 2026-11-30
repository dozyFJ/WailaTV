package dev.dozyfj.wailatv;

import android.app.AlertDialog;
import android.text.TextUtils;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/** Раздел «История»: все запуски, успешные и ошибки (с журналом сбоев приложения). */
final class HistoryScreen {
    private final MainActivity a;
    private final Ui ui;
    private String expanded;

    HistoryScreen(MainActivity activity) {
        this.a = activity;
        this.ui = activity.ui;
    }

    void render(LinearLayout content, int sub) {
        if (sub == 2) {
            renderErrorLog(content);
        }
        List<Jobs.Job> list = a.jobs.list();
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
        int shown = 0;
        for (Jobs.Job job : list) {
            boolean running = job.id.equals(a.runningJob);
            if (sub == 1 && !job.ok()) {
                continue;
            }
            if (sub == 2 && (job.ok() || running || !job.finished())) {
                continue;
            }
            shown++;
            LinearLayout card = ui.newCard();
            LinearLayout head = ui.row();
            TextView title = ui.title(job.label() + " " + job.version());
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
            if (running) {
                head.addView(ui.chip("идёт · " + a.runPercent + "%", ui.accent()));
            } else if (!job.finished()) {
                head.addView(ui.chip("не завершено", ui.warning()));
            } else {
                head.addView(ui.chip(job.ok() ? "успешно" : "ошибка", job.ok() ? ui.success() : ui.danger()));
            }
            card.addView(head);
            String meta = format.format(new Date(job.created)) + " · патчей: " + job.patchCount();
            if (job.ok()) {
                meta += " · " + ApkSource.size(job.output().length());
                if (!job.output().isFile()) {
                    meta += " (APK удалён)";
                }
            }
            if (job.finished()) {
                meta += " · " + job.result.optLong("durationMs") / 1000 + " с";
            }
            card.addView(ui.body(job.packageName() + "\n" + meta), ui.gap(4));
            if (!job.ok() && job.error() != null) {
                TextView error = ui.text(job.error(), 13, ui.danger(), false);
                error.setMaxLines(expanded != null && expanded.equals(job.id) ? 40 : 3);
                error.setEllipsize(TextUtils.TruncateAt.END);
                card.addView(error, ui.gap(6));
            }
            if (job.id.equals(expanded)) {
                renderDetails(card, job);
            }
            card.setOnClickListener(v -> {
                expanded = job.id.equals(expanded) ? null : job.id;
                a.renderContent();
            });
            content.addView(card, ui.cardParams());
        }
        if (shown == 0) {
            content.addView(ui.body(sub == 2 ? "Неудачных запусков нет." : "История пуста. Пропатченные APK появятся здесь."));
        }
    }

    private void renderDetails(LinearLayout card, Jobs.Job job) {
        List<String> names = job.patchNames();
        TextView patches = ui.body("Патчи: " + TextUtils.join(", ", names));
        patches.setTextSize(12);
        card.addView(patches, ui.gap(8));
        LinearLayout buttons = ui.row();
        if (job.hasOutput()) {
            android.widget.Button install = ui.button("Установить", true);
            install.setOnClickListener(v -> a.install(job.output(), job.packageName()));
            buttons.addView(install, new LinearLayout.LayoutParams(0, -2, 1f));
            android.widget.Button save = ui.button("Сохранить", false);
            save.setOnClickListener(v -> a.saveFile(job.output(), PatchScreen.fileName(job), "application/vnd.android.package-archive"));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
            params.setMarginStart(ui.dp(8));
            buttons.addView(save, params);
            card.addView(buttons, ui.gap(10));
        }
        LinearLayout second = ui.row();
        android.widget.Button log = ui.button("Журнал", false);
        log.setOnClickListener(v -> showLog(job));
        second.addView(log, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!job.id.equals(a.runningJob)) {
            android.widget.Button delete = ui.button("Удалить", false);
            delete.setTextColor(ui.danger());
            delete.setOnClickListener(v -> a.confirm("Удалить запись?", "Будут удалены журнал и пропатченный APK.", "Удалить", () -> {
                a.jobs.delete(job);
                expanded = null;
                a.renderContent();
            }));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
            params.setMarginStart(ui.dp(8));
            second.addView(delete, params);
        }
        card.addView(second, ui.gap(8));
    }

    private void renderErrorLog(LinearLayout content) {
        File file = App.crashLog(a);
        LinearLayout card = ui.newCard();
        card.addView(ui.title("Журнал ошибок приложения"));
        card.addView(ui.body(file.isFile() && file.length() > 0
                ? "Сбои, ошибки чтения наборов и установки · " + ApkSource.size(file.length())
                : "Ошибок не зафиксировано."), ui.gap(4));
        if (file.isFile() && file.length() > 0) {
            LinearLayout buttons = ui.row();
            android.widget.Button open = ui.button("Открыть", false);
            open.setOnClickListener(v -> showText("Журнал ошибок", file, "wailatv-errors.txt"));
            buttons.addView(open, new LinearLayout.LayoutParams(0, -2, 1f));
            android.widget.Button clear = ui.button("Очистить", false);
            clear.setOnClickListener(v -> a.confirm("Очистить журнал ошибок?", "Записи будут удалены.", "Очистить", () -> {
                file.delete();
                new File(file.getPath() + ".old").delete();
                a.renderContent();
            }));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
            params.setMarginStart(ui.dp(8));
            buttons.addView(clear, params);
            card.addView(buttons, ui.gap(10));
        }
        content.addView(card, ui.cardParams());
    }

    void showLog(Jobs.Job job) {
        showText("Журнал: " + job.label(), job.log(), "wailatv-" + job.id + ".log");
    }

    private void showText(String title, File file, String saveName) {
        String text;
        try {
            text = file.isFile() ? Bundles.read(file) : "Журнал пуст.";
        } catch (IOException e) {
            text = "Не удалось прочитать журнал: " + e.getMessage();
        }
        final String full = text;
        String shown = full.length() > 120_000 ? "…\n" + full.substring(full.length() - 120_000) : full;
        TextView view = ui.mono(shown);
        view.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        ScrollView scroll = new ScrollView(a);
        scroll.addView(view);
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("Закрыть", null)
                .setNeutralButton("Поделиться", (d, w) -> a.shareText(full, title))
                .setNegativeButton("Сохранить", (d, w) -> a.saveText(full, saveName))
                .show();
    }
}

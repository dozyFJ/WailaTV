package dev.dozyfj.wailatv;

import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.InputStream;

/** Раздел «Настройки»: тема и поведение патчера, ключ подписи, сведения и лицензии. */
final class SettingsScreen {
    private final MainActivity a;
    private final Ui ui;
    private String fingerprint;
    private boolean keyBusy;

    SettingsScreen(MainActivity activity) {
        this.a = activity;
        this.ui = activity.ui;
    }

    void render(LinearLayout content, int sub) {
        if (sub == 0) {
            renderGeneral(content);
        } else if (sub == 1) {
            renderSigning(content);
        } else {
            renderAbout(content);
        }
    }

    private void renderGeneral(LinearLayout content) {
        LinearLayout theme = ui.newCard();
        theme.addView(ui.title("Тема"));
        String current = a.prefs.getString("theme", "system");
        String[] values = {"light", "dark", "system"};
        String[] labels = {"Светлая", "Тёмная", "Системная"};
        SlidingTabs tabs = new SlidingTabs(a, ui.accentPill(20));
        GradientDrawable track = new GradientDrawable();
        track.setColor(ui.dark ? 0x26FFFFFF : 0x16000000);
        track.setCornerRadius(ui.dp(22));
        tabs.setBackground(track);
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        tabs.addView(row, new FrameLayout.LayoutParams(-1, -2));
        TextView selected = null;
        for (int i = 0; i < 3; i++) {
            final String value = values[i];
            boolean active = value.equals(current);
            TextView choice = ui.text(labels[i], 14, active ? ui.onAccent() : ui.ink(), true);
            choice.setGravity(Gravity.CENTER);
            choice.setOnClickListener(v -> {
                if (!value.equals(a.prefs.getString("theme", "system"))) {
                    a.prefs.edit().putString("theme", value).apply();
                    a.recreate();
                }
            });
            row.addView(choice, new LinearLayout.LayoutParams(0, ui.dp(38), 1f));
            if (active) {
                selected = choice;
            }
        }
        theme.addView(tabs, ui.gap(10));
        final TextView target = selected;
        if (target != null) {
            tabs.post(() -> tabs.moveTo(target, false));
        }
        content.addView(theme, ui.cardParams());

        LinearLayout patcher = ui.newCard();
        patcher.addView(ui.title("Патчинг"));
        patcher.addView(toggle("Продолжать при ошибке патча", "Иначе патчинг останавливается на первой ошибке, как в ReVanced Manager.", "continueOnError", false), ui.gap(6));
        patcher.addView(toggle("Разрешить патчи для других версий", "Можно выбрать патчи, рассчитанные на другую версию приложения. Результат может не работать.", "allowMismatch", false), ui.gap(6));
        patcher.addView(toggle("Сохранять временные файлы", "Для отладки: декодированные ресурсы остаются в кэше. Занимает много места.", "keepTemp", false), ui.gap(6));
        content.addView(patcher, ui.cardParams());

        LinearLayout memory = ui.newCard();
        memory.addView(ui.title("Память и хранилище"));
        ActivityManager manager = a.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        memory.addView(ui.body("Патчер работает в отдельном процессе с лимитом ~" + manager.getLargeMemoryClass()
                + " МБ и завершается сразу после задачи. Интерфейс: лимит " + manager.getMemoryClass() + " МБ.\n"
                + "Свободно ОЗУ: " + ApkSource.size(info.availMem) + " из " + ApkSource.size(info.totalMem)
                + (info.lowMemory ? " — мало памяти, закройте другие приложения" : "")), ui.gap(6));
        long history = a.jobs.storage();
        long cache = Bundles.treeSize(a.getCacheDir());
        memory.addView(ui.body("История (APK и журналы): " + ApkSource.size(history) + "\nКэш: " + ApkSource.size(cache)), ui.gap(6));
        LinearLayout buttons = ui.row();
        android.widget.Button clearCache = ui.button("Очистить кэш", false);
        clearCache.setOnClickListener(v -> {
            if (a.runningJob != null) {
                a.toast("Дождитесь окончания патчинга");
                return;
            }
            File[] files = a.getCacheDir().listFiles();
            if (files != null) {
                for (File file : files) {
                    if (a.patchScreen.apk != null && file.equals(a.patchScreen.apk.file.getParentFile())) {
                        continue;
                    }
                    Bundles.deleteTree(file);
                }
            }
            a.renderContent();
        });
        buttons.addView(clearCache, new LinearLayout.LayoutParams(0, -2, 1f));
        android.widget.Button clearHistory = ui.button("Очистить историю", false);
        clearHistory.setOnClickListener(v -> {
            if (a.runningJob != null) {
                a.toast("Дождитесь окончания патчинга");
                return;
            }
            a.confirm("Очистить историю?", "Будут удалены все записи, журналы и пропатченные APK.", "Очистить", () -> {
                a.jobs.clear();
                a.lastJob = null;
                a.renderContent();
            });
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        params.setMarginStart(ui.dp(8));
        buttons.addView(clearHistory, params);
        memory.addView(buttons, ui.gap(12));
        content.addView(memory, ui.cardParams());
    }

    private LinearLayout toggle(String title, String description, String key, boolean def) {
        LinearLayout box = ui.column();
        Switch toggle = new Switch(a);
        toggle.setText(title);
        toggle.setTextColor(ui.ink());
        toggle.setTextSize(15);
        toggle.setChecked(a.prefs.getBoolean(key, def));
        toggle.setOnCheckedChangeListener((v, checked) -> a.prefs.edit().putBoolean(key, checked).apply());
        box.addView(toggle);
        TextView hint = ui.body(description);
        hint.setTextSize(12);
        box.addView(hint);
        return box;
    }

    private void renderSigning(LinearLayout content) {
        LinearLayout card = ui.newCard();
        LinearLayout head = ui.row();
        head.addView(ui.icon(R.drawable.ic_key, 24, ui.accent()));
        TextView title = ui.title("Ключ подписи");
        title.setPadding(ui.dp(8), 0, 0, 0);
        head.addView(title);
        card.addView(head);
        card.addView(ui.body("Пропатченные APK подписываются этим ключом на устройстве. Сохраните его копию: "
                + "без того же ключа обновление поверх установленного приложения невозможно."), ui.gap(6));
        if (!a.keys.exists() || keyBusy) {
            card.addView(ui.body(keyBusy ? "Работа с ключом…" : "Ключ создаётся (RSA 4096)…"), ui.gap(8));
            if (!keyBusy) {
                a.main.postDelayed(() -> {
                    if (a.tab == MainActivity.TAB_SETTINGS && a.sub[MainActivity.TAB_SETTINGS] == 1) {
                        a.renderContent();
                    }
                }, 1500);
            }
        } else {
            card.addView(ui.body("Псевдоним: " + a.keys.alias()), ui.gap(8));
            if (fingerprint == null) {
                fingerprint = "…";
                a.io.execute(() -> {
                    String value;
                    try {
                        value = a.keys.fingerprint();
                    } catch (Exception e) {
                        value = "не удалось прочитать: " + e.getMessage();
                    }
                    String result = value;
                    a.main.post(() -> {
                        fingerprint = result;
                        if (a.tab == MainActivity.TAB_SETTINGS) {
                            a.renderContent();
                        }
                    });
                });
            }
            TextView sha = ui.mono("SHA-256\n" + fingerprint);
            sha.setTextColor(ui.muted());
            card.addView(sha, ui.gap(6));
        }
        content.addView(card, ui.cardParams());

        LinearLayout actions = ui.newCard();
        android.widget.Button export = ui.button("Экспортировать ключ", true);
        export.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "wailatv.keystore");
            a.startActivityForResult(intent, MainActivity.REQ_KEY_EXPORT);
        });
        export.setEnabled(a.keys.exists());
        actions.addView(export);
        android.widget.Button importKey = ui.button("Импортировать ключ (BKS / PKCS12)", false);
        importKey.setOnClickListener(v -> a.pickFile(MainActivity.REQ_KEY_IMPORT, "*/*"));
        actions.addView(importKey, ui.gap(8));
        TextView note = ui.body("Подходит хранилище, экспортированное из ReVanced Manager: тогда WailaTV сможет обновлять уже установленные пропатченные приложения.");
        note.setTextSize(12);
        actions.addView(note, ui.gap(6));
        android.widget.Button regenerate = ui.button("Создать новый ключ", false);
        regenerate.setTextColor(ui.danger());
        regenerate.setOnClickListener(v -> a.confirm("Создать новый ключ?",
                "Старый ключ будет удалён. Приложения, подписанные им, придётся удалить перед установкой новых сборок. Сначала экспортируйте ключ.",
                "Создать", () -> runKeyTask(() -> a.keys.regenerate(), "Создан новый ключ")));
        actions.addView(regenerate, ui.gap(8));
        content.addView(actions, ui.cardParams());
    }

    private interface KeyTask {
        void run() throws Exception;
    }

    private void runKeyTask(KeyTask task, String done) {
        keyBusy = true;
        fingerprint = null;
        a.renderContent();
        a.io.execute(() -> {
            try {
                task.run();
                a.main.post(() -> a.toast(done));
            } catch (Exception e) {
                a.main.post(() -> a.error("Ключ подписи", e));
            }
            a.main.post(() -> {
                keyBusy = false;
                fingerprint = null;
                a.renderContent();
            });
        });
    }

    void onKeystorePicked(Uri uri) {
        a.io.execute(() -> {
            try (InputStream in = a.getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new java.io.IOException("Файл недоступен");
                }
                byte[] data = Keys.readAll(in);
                String guess = Keys.guessAlias(data);
                a.main.post(() -> askKeyCredentials(data, guess));
            } catch (Exception e) {
                a.main.post(() -> a.error("Импорт ключа", e));
            }
        });
    }

    private void askKeyCredentials(byte[] data, String guess) {
        LinearLayout form = ui.column();
        form.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
        EditText alias = new EditText(a);
        alias.setHint("Псевдоним ключа");
        alias.setText(guess == null ? "ReVanced Key" : guess);
        alias.setTextColor(ui.ink());
        form.addView(alias);
        EditText password = new EditText(a);
        password.setHint("Пароль ключа (может быть пустым)");
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setTextColor(ui.ink());
        form.addView(password);
        new AlertDialog.Builder(a)
                .setTitle("Импорт ключа")
                .setView(form)
                .setPositiveButton("Импортировать", (d, w) -> {
                    String aliasValue = alias.getText().toString().trim();
                    String passwordValue = password.getText().toString();
                    runKeyTask(() -> a.keys.importKeystore(data, aliasValue, passwordValue), "Ключ импортирован");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void renderAbout(LinearLayout content) {
        String version = "?";
        try {
            PackageInfo info = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            version = info.versionName + " (" + info.getLongVersionCode() + ")";
        } catch (Exception ignored) {
            // Версия не критична.
        }
        LinearLayout card = ui.newCard();
        LinearLayout head = ui.row();
        head.addView(ui.icon(R.drawable.ic_waila_mark, 32, ui.accent()));
        LinearLayout texts = ui.column();
        texts.setPadding(ui.dp(10), 0, 0, 0);
        texts.addView(ui.title("WailaTV " + version));
        texts.addView(ui.body("Локальный менеджер патчей для Android"));
        head.addView(texts);
        card.addView(head);
        card.addView(ui.body("• Полностью офлайн: у приложения нет разрешения на доступ в интернет.\n"
                + "• Без сервера, аккаунтов и аналитики.\n"
                + "• Патчинг, подпись и установка — на устройстве, без root.\n"
                + "• Android " + Build.VERSION.RELEASE + " · " + String.join(", ", Build.SUPPORTED_ABIS)), ui.gap(10));
        card.addView(ui.body("Исходный код: github.com/dozyFJ/WailaTV"), ui.gap(8));
        content.addView(card, ui.cardParams());

        LinearLayout licenses = ui.newCard();
        licenses.addView(ui.title("Лицензии"));
        licenses.addView(ui.body("WailaTV распространяется по GNU GPL v3 (или новее). Используются:"), ui.gap(6));
        String[][] parts = {
                {"ReVanced Patcher 22.0.2-dev.1", "GPL-3.0 · github.com/ReVanced/revanced-patcher"},
                {"ReVanced Manager (aapt2, логика сессии патчинга)", "GPL-3.0 · github.com/ReVanced/revanced-manager"},
                {"ReVanced Library (запись и подпись APK)", "GPL-3.0 · github.com/ReVanced/revanced-library"},
                {"Apktool (форк ReVanced 2.10.1.1)", "Apache-2.0 · github.com/ReVanced/Apktool"},
                {"multidexlib2", "GPL-3.0 · github.com/ReVanced/multidexlib2"},
                {"smali / dexlib2", "BSD-3-Clause · github.com/google/smali"},
                {"apksig, apkzlib, aapt2", "Apache-2.0 · Android Open Source Project"},
                {"ARSCLib / APKEditor (склейка сплитов)", "Apache-2.0 · github.com/REAndroid/APKEditor"},
                {"Bouncy Castle", "MIT · bouncycastle.org"},
                {"Kotlin, Guava, Apache Commons", "Apache-2.0"},
                {"Дизайн Glass UI", "из Pulse / chatPuls (dozyFJ)"},
        };
        for (String[] part : parts) {
            TextView name = ui.text(part[0], 14, ui.ink(), true);
            licenses.addView(name, ui.gap(8));
            TextView license = ui.body(part[1]);
            license.setTextSize(12);
            licenses.addView(license);
        }
        TextView trademark = ui.body("WailaTV не связан с проектом ReVanced. Наборы патчей пользователь импортирует сам; "
                + "соблюдайте их лицензии и условия использования приложений, которые патчите.");
        trademark.setTextSize(12);
        licenses.addView(trademark, ui.gap(12));
        content.addView(licenses, ui.cardParams());
    }
}

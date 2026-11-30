package dev.dozyfj.wailatv;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Единственная Activity. Оболочка как в Pulse: стеклянная шапка с Pill Tab Bar подразделов,
 * прокручиваемое содержимое и нижняя навигация (док) из четырёх разделов.
 */
public final class MainActivity extends Activity implements PatcherClient.Listener, Installer.Listener {
    static final int TAB_PATCH = 0;
    static final int TAB_LIBRARY = 1;
    static final int TAB_HISTORY = 2;
    static final int TAB_SETTINGS = 3;

    static final String[] TAB_TITLES = {"Патчер", "Библиотека", "История", "Настройки"};
    static final int[] TAB_ICONS = {R.drawable.ic_nav_patch, R.drawable.ic_nav_library, R.drawable.ic_nav_history, R.drawable.ic_nav_settings};
    static final String[][] SUB_TABS = {
            {"APK", "Патчи", "Запуск"},
            {"Наборы", "Все патчи", "Приложения"},
            {"Все", "Успешно", "Ошибки"},
            {"Общие", "Подпись", "О программе"},
    };

    static final int REQ_APK = 1;
    static final int REQ_BUNDLE = 2;
    static final int REQ_SAVE_APK = 3;
    static final int REQ_SAVE_TEXT = 4;
    static final int REQ_KEY_IMPORT = 5;
    static final int REQ_KEY_EXPORT = 6;

    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newSingleThreadExecutor();
    SharedPreferences prefs;
    Ui ui;
    Bundles bundles;
    Jobs jobs;
    Keys keys;
    PatcherClient client;

    PatchScreen patchScreen;
    LibraryScreen libraryScreen;
    HistoryScreen historyScreen;
    SettingsScreen settingsScreen;

    int tab;
    final int[] sub = new int[4];

    // Состояние текущей задачи патчинга.
    String runningJob;
    int runStep;
    int runPercent;
    String runDetail = "";
    final ArrayDeque<String> runLog = new ArrayDeque<>();
    String lastJob;

    // Ожидающие результаты системных диалогов.
    File pendingSaveFile;
    String pendingSaveText;
    final Set<String> scanning = new LinkedHashSet<>();
    final Map<String, String> scanErrors = new HashMap<>();

    private ScrollView scroll;
    private LinearLayout content;
    private TextView headerTitle;
    private TextView headerStatus;
    private SlidingTabs subTabs;
    private final TextView[] subChoices = new TextView[3];
    private LinearLayout dock;
    private float swipeX;
    private float swipeY;
    private boolean swipeWatch;

    @Override
    protected void onCreate(Bundle state) {
        prefs = getSharedPreferences("wailatv", MODE_PRIVATE);
        boolean dark = isDark();
        setTheme(dark ? R.style.WailaDarkTheme : R.style.WailaTheme);
        super.onCreate(state);
        ui = new Ui(this, dark);
        bundles = new Bundles(this);
        jobs = new Jobs(this);
        keys = new Keys(this, prefs);
        client = new PatcherClient(this, this);
        patchScreen = new PatchScreen(this);
        libraryScreen = new LibraryScreen(this);
        historyScreen = new HistoryScreen(this);
        settingsScreen = new SettingsScreen(this);
        if (state != null) {
            tab = state.getInt("tab");
            int[] saved = state.getIntArray("sub");
            if (saved != null && saved.length == 4) {
                System.arraycopy(saved, 0, sub, 0, 4);
            }
            lastJob = state.getString("lastJob");
            patchScreen.restore(state);
        }
        buildShell();
        render();
        io.execute(() -> {
            try {
                keys.ensure();
            } catch (Exception e) {
                App.recordCrash(this, "создание ключа", e);
            }
        });
        importBundledPatchesOnce();
        scanMissingCatalogs();
        reconnectToRunningJob();
        handleIntent(getIntent());
    }

    boolean isDark() {
        String theme = prefs.getString("theme", "system");
        if ("dark".equals(theme)) {
            return true;
        }
        if ("light".equals(theme)) {
            return false;
        }
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("tab", tab);
        state.putIntArray("sub", sub);
        state.putString("lastJob", lastJob);
        patchScreen.save(state);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Installer.setListener(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        Installer.setListener(null);
    }

    @Override
    protected void onDestroy() {
        client.release();
        io.shutdown();
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    /** «Открыть с помощью» для .apk и .rvp. */
    private void handleIntent(Intent intent) {
        if (intent == null || intent.getData() == null || !Intent.ACTION_VIEW.equals(intent.getAction())) {
            return;
        }
        Uri uri = intent.getData();
        String name = ApkSource.displayName(this, uri).toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".rvp") || name.endsWith(".jar")) {
            importBundle(uri);
        } else {
            patchScreen.pickFromUri(uri);
        }
        setIntent(new Intent());
    }

    // region Оболочка

    private void buildShell() {
        FrameLayout root = new FrameLayout(this);
        LinearLayout column = ui.column();
        column.setBackground(new DoodleBackground(this, ui.background(), ui.dark ? 0x1CFFFFFF : 0x24404855));
        root.addView(column, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        applySystemBarColors(ui.background());

        LinearLayout header = ui.column();
        header.setBackground(ui.barSurface(Gravity.BOTTOM));
        int inset = ui.dp(getResources().getConfiguration().screenWidthDp >= 360 ? 18.0f : 12.0f);
        header.setPadding(inset, ui.dp(8.0f), inset, ui.dp(10.0f));
        column.addView(header, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout brandRow = ui.row();
        brandRow.setMinimumHeight(ui.dp(44.0f));
        ImageView mark = ui.icon(R.drawable.ic_waila_mark, 26, ui.accent());
        brandRow.addView(mark);
        TextView wordmark = ui.text("WailaTV", 20, ui.ink(), true);
        wordmark.setPadding(ui.dp(8.0f), 0, ui.dp(10.0f), 0);
        brandRow.addView(wordmark);
        LinearLayout heading = ui.column();
        headerTitle = ui.text("", 14, ui.ink(), true);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(TextUtils.TruncateAt.END);
        heading.addView(headerTitle);
        headerStatus = ui.text("", 11, ui.muted(), false);
        headerStatus.setSingleLine(true);
        headerStatus.setEllipsize(TextUtils.TruncateAt.END);
        heading.addView(headerStatus);
        brandRow.addView(heading, new LinearLayout.LayoutParams(0, -2, 1.0f));
        TextView offline = ui.chip("офлайн", ui.muted());
        offline.setContentDescription("Работает без интернета");
        brandRow.addView(offline);
        header.addView(brandRow, new LinearLayout.LayoutParams(-1, -2));

        // Pill Tab Bar подразделов.
        subTabs = new SlidingTabs(this, ui.accentPill(22));
        GradientDrawable track = new GradientDrawable();
        track.setColor(ui.dark ? 0x26FFFFFF : 0x16000000);
        track.setCornerRadius(ui.dp(24.0f));
        subTabs.setBackground(track);
        LinearLayout pillRow = ui.row();
        pillRow.setPadding(ui.dp(3.0f), ui.dp(3.0f), ui.dp(3.0f), ui.dp(3.0f));
        subTabs.addView(pillRow, new FrameLayout.LayoutParams(-1, -2));
        for (int i = 0; i < 3; i++) {
            final int index = i;
            TextView choice = ui.text("", 14, ui.ink(), true);
            choice.setGravity(Gravity.CENTER);
            choice.setSingleLine(true);
            choice.setFocusable(true);
            choice.setOnClickListener(v -> selectSub(index));
            subChoices[i] = choice;
            pillRow.addView(choice, new LinearLayout.LayoutParams(0, ui.dp(40.0f), 1.0f));
        }
        pillRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) {
                subTabs.moveTo(subChoices[sub[tab]], false);
            }
        });
        header.addView(subTabs, ui.gap(8));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = ui.column();
        content.setPadding(ui.dp(16.0f), ui.dp(14.0f), ui.dp(16.0f), ui.dp(20.0f));
        scroll.addView(content);
        column.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1.0f));

        // Нижняя навигация (док) в стиле Pulse.
        dock = ui.row();
        dock.setPadding(ui.dp(8.0f), ui.dp(6.0f), ui.dp(8.0f), ui.dp(6.0f));
        dock.setBackground(ui.barSurface(Gravity.TOP));
        for (int i = 0; i < 4; i++) {
            final int index = i;
            LinearLayout item = ui.column();
            item.setGravity(Gravity.CENTER);
            item.setFocusable(true);
            item.setContentDescription(TAB_TITLES[i]);
            item.setOnClickListener(v -> selectTab(index));
            ImageView icon = ui.icon(TAB_ICONS[i], 20, ui.ink());
            item.addView(icon);
            TextView label = ui.text(TAB_TITLES[i], 11, ui.ink(), true);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            item.addView(label);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ui.dp(54.0f), 1.0f);
            if (i > 0) {
                params.setMarginStart(ui.dp(6.0f));
            }
            dock.addView(item, params);
        }
        column.addView(dock, new LinearLayout.LayoutParams(-1, -2));
    }

    private void applySystemBarColors(int background) {
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(background);
        WindowInsetsController insets = Build.VERSION.SDK_INT >= 30 ? getWindow().getInsetsController() : null;
        int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if (insets != null) {
            insets.setSystemBarsAppearance(ui.dark ? 0 : light, light);
        } else if (!ui.dark) {
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    void selectTab(int index) {
        if (tab == index) {
            scroll.smoothScrollTo(0, 0);
            return;
        }
        tab = index;
        render();
        scroll.scrollTo(0, 0);
    }

    void selectSub(int index) {
        if (sub[tab] == index) {
            return;
        }
        sub[tab] = index;
        subTabs.moveTo(subChoices[index], true);
        renderContent();
        scroll.scrollTo(0, 0);
    }

    void open(int tabIndex, int subIndex) {
        sub[tabIndex] = subIndex;
        if (tab != tabIndex) {
            tab = tabIndex;
            render();
        } else {
            subTabs.moveTo(subChoices[subIndex], true);
            renderContent();
        }
        scroll.scrollTo(0, 0);
    }

    void render() {
        for (int i = 0; i < 3; i++) {
            subChoices[i].setText(SUB_TABS[tab][i]);
        }
        subTabs.moveTo(subChoices[sub[tab]], false);
        for (int i = 0; i < dock.getChildCount(); i++) {
            LinearLayout item = (LinearLayout) dock.getChildAt(i);
            boolean active = i == tab;
            int color = active ? ui.onAccent() : ui.ink();
            item.setSelected(active);
            item.setBackground(ui.ripple(active ? ui.accentPill(22) : ui.glass(22)));
            ((ImageView) item.getChildAt(0)).setImageTintList(ColorStateList.valueOf(color));
            ((TextView) item.getChildAt(1)).setTextColor(color);
        }
        renderContent();
    }

    void renderContent() {
        for (int i = 0; i < 3; i++) {
            subChoices[i].setTextColor(i == sub[tab] ? ui.onAccent() : ui.ink());
        }
        content.removeAllViews();
        headerTitle.setText(TAB_TITLES[tab] + " · " + SUB_TABS[tab][sub[tab]]);
        updateStatus();
        switch (tab) {
            case TAB_PATCH:
                patchScreen.render(content, sub[TAB_PATCH]);
                break;
            case TAB_LIBRARY:
                libraryScreen.render(content, sub[TAB_LIBRARY]);
                break;
            case TAB_HISTORY:
                historyScreen.render(content, sub[TAB_HISTORY]);
                break;
            default:
                settingsScreen.render(content, sub[TAB_SETTINGS]);
                break;
        }
    }

    void updateStatus() {
        String status;
        if (runningJob != null) {
            status = "Патчинг: " + Protocol.STEPS[runStep] + " · " + runPercent + "%";
        } else if (!scanning.isEmpty()) {
            status = "Чтение набора патчей…";
        } else {
            int count = 0;
            for (Bundles.Bundle bundle : bundles.enabled()) {
                count += bundle.patches == null ? 0 : bundle.patches.size();
            }
            status = count == 0 ? "Нет патчей — импортируйте .rvp" : "Патчей в библиотеке: " + count;
        }
        headerStatus.setText(status);
    }

    /** Горизонтальный свайп по содержимому переключает вкладки Pill Tab Bar (как в Pulse). */
    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                swipeX = event.getRawX();
                swipeY = event.getRawY();
                swipeWatch = containsTouch(scroll, event) && swipeX > ui.dp(24.0f);
                break;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                if (!swipeWatch) {
                    break;
                }
                float dx = event.getRawX() - swipeX;
                float dy = Math.abs(event.getRawY() - swipeY);
                if (dy > ui.dp(24.0f) && dy > Math.abs(dx)) {
                    swipeWatch = false;
                    break;
                }
                if (Math.abs(dx) >= ui.dp(72.0f) && Math.abs(dx) > dy * 2.0f) {
                    swipeWatch = false;
                    int next = Math.max(0, Math.min(2, sub[tab] + (dx < 0 ? 1 : -1)));
                    if (next != sub[tab]) {
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        selectSub(next);
                        return true;
                    }
                }
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    swipeWatch = false;
                }
                break;
            default:
                swipeWatch = false;
                break;
        }
        return super.dispatchTouchEvent(event);
    }

    private static boolean containsTouch(View view, MotionEvent event) {
        if (view == null || !view.isShown()) {
            return false;
        }
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        float x = event.getRawX() - location[0];
        float y = event.getRawY() - location[1];
        return x >= 0 && y >= 0 && x < view.getWidth() && y < view.getHeight();
    }

    @Override
    public void onBackPressed() {
        if (patchScreen.onBack()) {
            return;
        }
        if (sub[tab] != 0) {
            selectSub(0);
            return;
        }
        if (tab != TAB_PATCH) {
            selectTab(TAB_PATCH);
            return;
        }
        super.onBackPressed();
    }

    // endregion

    // region Общие действия

    void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    void error(String title, Throwable error) {
        App.recordCrash(this, title, error);
        String message = error.getMessage() == null ? error.toString() : error.getMessage();
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("ОК", null).show();
    }

    void confirm(String title, String message, String action, Runnable onConfirm) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setPositiveButton(action, (d, w) -> onConfirm.run())
                .setNegativeButton("Отмена", null)
                .show();
    }

    void pickFile(int request, String mime) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime);
        try {
            startActivityForResult(intent, request);
        } catch (android.content.ActivityNotFoundException e) {
            toast("Нет приложения для выбора файлов");
        }
    }

    void saveFile(File file, String name, String mime) {
        pendingSaveFile = file;
        pendingSaveText = null;
        createDocument(REQ_SAVE_APK, name, mime);
    }

    void saveText(String text, String name) {
        pendingSaveFile = null;
        pendingSaveText = text;
        createDocument(REQ_SAVE_TEXT, name, "text/plain");
    }

    private void createDocument(int request, String name, String mime) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime)
                .putExtra(Intent.EXTRA_TITLE, name);
        try {
            startActivityForResult(intent, request);
        } catch (android.content.ActivityNotFoundException e) {
            toast("Нет приложения для сохранения файлов");
        }
    }

    void shareText(String text, String subject) {
        String limited = text.length() > 200_000 ? "…\n" + text.substring(text.length() - 200_000) : text;
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, limited);
        startActivity(Intent.createChooser(intent, subject));
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        switch (request) {
            case REQ_APK:
                patchScreen.pickFromUri(uri);
                break;
            case REQ_BUNDLE:
                importBundle(uri);
                break;
            case REQ_SAVE_APK:
            case REQ_SAVE_TEXT:
                writeTo(uri);
                break;
            case REQ_KEY_IMPORT:
                settingsScreen.onKeystorePicked(uri);
                break;
            case REQ_KEY_EXPORT:
                io.execute(() -> {
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        keys.export(out);
                        main.post(() -> toast("Ключ экспортирован. Храните файл в надёжном месте."));
                    } catch (Exception e) {
                        main.post(() -> error("Экспорт ключа", e));
                    }
                });
                break;
            default:
                break;
        }
    }

    private void writeTo(Uri uri) {
        final File file = pendingSaveFile;
        final String text = pendingSaveText;
        pendingSaveFile = null;
        pendingSaveText = null;
        io.execute(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) {
                    throw new java.io.IOException("Файл недоступен для записи");
                }
                if (file != null) {
                    try (InputStream in = new java.io.FileInputStream(file)) {
                        ApkSource.copy(in, out);
                    }
                } else if (text != null) {
                    out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                main.post(() -> toast("Сохранено"));
            } catch (Exception e) {
                main.post(() -> error("Сохранение", e));
            }
        });
    }

    // endregion

    // region Наборы патчей

    void importBundle(Uri uri) {
        String name = ApkSource.displayName(this, uri);
        toast("Импорт «" + name + "»…");
        io.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new java.io.IOException("Файл недоступен");
                }
                Bundles.ImportResult result = bundles.importBundle(in, name);
                main.post(() -> {
                    String version = result.bundle.version == null || result.bundle.version.isEmpty() ? "" : " " + result.bundle.version;
                    toast(result.replaced
                            ? "Набор «" + result.bundle.title() + "» обновлён: " + emptyDash(result.oldVersion) + " → " + emptyDash(result.bundle.version)
                            : "Импортирован набор «" + result.bundle.title() + "»" + version);
                    scanBundle(result.bundle);
                    renderContent();
                });
            } catch (Exception e) {
                main.post(() -> error("Импорт набора патчей", e));
            }
        });
    }

    static String emptyDash(String value) {
        return value == null || value.isEmpty() ? "—" : value;
    }

    void scanBundle(Bundles.Bundle bundle) {
        scanning.add(bundle.dir.getAbsolutePath());
        scanErrors.remove(bundle.dir.getAbsolutePath());
        client.scan(bundle.dir);
        updateStatus();
    }

    static final String BUNDLED_ASSET = "patches/revanced-patches.rvp";

    boolean hasBundledPatches() {
        try (InputStream in = getAssets().open(BUNDLED_ASSET)) {
            return in != null;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    /** При первом запуске кладём в библиотеку набор патчей, встроенный в APK при сборке (офлайн). */
    private void importBundledPatchesOnce() {
        long installed = 0;
        try {
            installed = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
        } catch (PackageManager.NameNotFoundException ignored) {
            // Без времени установки просто импортируем один раз.
        }
        if (prefs.getLong("bundledImported", -1) == installed || !hasBundledPatches()) {
            return;
        }
        final long stamp = installed;
        io.execute(() -> {
            try (InputStream in = getAssets().open(BUNDLED_ASSET)) {
                Bundles.ImportResult result = bundles.importBundle(in, "revanced-patches.rvp");
                prefs.edit().putLong("bundledImported", stamp).apply();
                main.post(() -> {
                    if (!result.replaced || !emptyDash(result.oldVersion).equals(emptyDash(result.bundle.version))) {
                        scanBundle(result.bundle);
                    }
                    renderContent();
                });
            } catch (Exception e) {
                App.recordCrash(this, "встроенные патчи", e);
            }
        });
    }

    void restoreBundledPatches() {
        prefs.edit().remove("bundledImported").apply();
        importBundledPatchesOnce();
        toast("Встроенный набор патчей восстанавливается…");
    }

    private void scanMissingCatalogs() {
        for (Bundles.Bundle bundle : bundles.list()) {
            if (!bundle.catalog().isFile() && bundle.scanError == null) {
                scanBundle(bundle);
            }
        }
    }

    @Override
    public void onScanDone(String bundleDir, boolean ok, String detail, String error) {
        if (bundleDir == null) {
            for (String dir : scanning) {
                scanErrors.put(dir, error);
            }
            scanning.clear();
        } else {
            scanning.remove(bundleDir);
            Bundles.Bundle bundle = findBundleByDir(bundleDir);
            if (bundle != null) {
                bundles.setScanError(bundle, ok ? null : error);
            }
            if (!ok) {
                scanErrors.put(bundleDir, error);
                App.recordError(this, "чтение набора", error);
                toast("Набор не прочитан: " + error);
            } else {
                toast("Патчей в наборе: " + detail);
            }
        }
        patchScreen.onLibraryChanged();
        renderContent();
    }

    private Bundles.Bundle findBundleByDir(String dir) {
        for (Bundles.Bundle bundle : bundles.list()) {
            if (bundle.dir.getAbsolutePath().equals(dir)) {
                return bundle;
            }
        }
        return null;
    }

    // endregion

    // region Патчинг

    void startPatching(JSONObject spec, File dir) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 10);
        }
        runningJob = dir.getName();
        lastJob = runningJob;
        runStep = 0;
        runPercent = 0;
        runDetail = "";
        runLog.clear();
        client.startPatch(dir);
        open(TAB_PATCH, 2);
    }

    private void reconnectToRunningJob() {
        for (Jobs.Job job : jobs.list()) {
            if (!job.finished()) {
                runningJob = job.id;
                lastJob = job.id;
                client.watch();
                return;
            }
        }
    }

    void cancelPatching() {
        confirm("Отменить патчинг?", "Процесс патчера будет остановлен, временные файлы удалены.", "Остановить", () -> {
            String job = runningJob;
            killPatcherProcess();
            Jobs.Job record = jobs.find(job);
            if (record != null && !record.finished()) {
                jobs.markInterrupted(record);
            }
            runningJob = null;
            client.release();
            renderContent();
        });
    }

    private void killPatcherProcess() {
        android.app.ActivityManager manager = getSystemService(android.app.ActivityManager.class);
        List<android.app.ActivityManager.RunningAppProcessInfo> processes = manager == null ? null : manager.getRunningAppProcesses();
        if (processes != null) {
            for (android.app.ActivityManager.RunningAppProcessInfo process : processes) {
                if ((getPackageName() + ":patcher").equals(process.processName)) {
                    android.os.Process.killProcess(process.pid);
                }
            }
        }
        android.app.NotificationManager notifications = getSystemService(android.app.NotificationManager.class);
        if (notifications != null) {
            notifications.cancel(dev.dozyfj.wailatv.engine.PatcherService.NOTIFY_ID);
        }
        Bundles.deleteTree(new File(getCacheDir(), "patcher"));
    }

    @Override
    public void onSnapshot(boolean running, String job, int step, int percent, String detail, List<String> lines) {
        if (running) {
            runningJob = job;
            lastJob = job;
            runStep = step;
            runPercent = percent;
            runDetail = detail == null ? "" : detail;
            runLog.clear();
            runLog.addAll(lines);
        } else if (runningJob != null) {
            Jobs.Job record = jobs.find(runningJob);
            if (record != null && !record.finished()) {
                jobs.markInterrupted(record);
            }
            runningJob = null;
        }
        if (tab == TAB_PATCH || tab == TAB_HISTORY) {
            renderContent();
        } else {
            updateStatus();
        }
    }

    @Override
    public void onLog(String level, String line) {
        runLog.addLast(level + " " + line);
        while (runLog.size() > 400) {
            runLog.removeFirst();
        }
        patchScreen.onLog(level, line);
    }

    @Override
    public void onProgress(String job, int step, int percent, String detail) {
        runStep = step;
        runPercent = percent;
        runDetail = detail == null ? "" : detail;
        patchScreen.onProgress();
        updateStatus();
    }

    @Override
    public void onDone(String job, boolean ok) {
        String finished = job != null ? job : runningJob;
        if (job == null && finished != null) {
            Jobs.Job record = jobs.find(finished);
            if (record != null && !record.finished()) {
                jobs.markInterrupted(record);
            }
        }
        runningJob = null;
        lastJob = finished;
        Jobs.Job record = jobs.find(finished);
        boolean success = record != null && record.ok();
        toast(success ? "Готово! APK можно устанавливать." : "Патчинг завершился с ошибкой — подробности в журнале.");
        renderContent();
    }

    // endregion

    // region Установка

    void install(File apk, String packageName) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            confirm("Разрешение на установку",
                    "Чтобы установить пропатченный APK, разрешите WailaTV устанавливать приложения. Root не нужен.",
                    "Открыть настройки",
                    () -> startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))));
            return;
        }
        toast("Установка…");
        io.execute(() -> {
            try {
                Installer.install(this, apk, packageName);
            } catch (Exception e) {
                main.post(() -> error("Установка", e));
            }
        });
    }

    @Override
    public void onInstallResult(String packageName, int status, String message) {
        if (status == android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT
                || status == android.content.pm.PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) {
            new AlertDialog.Builder(this)
                    .setTitle("Не удалось установить")
                    .setMessage(Installer.describe(status, message) + "\n\nОбычно это значит, что установлена версия с другой подписью (например, из магазина). "
                            + "Удалите её и установите пропатченную заново.")
                    .setPositiveButton("Удалить оригинал", (d, w) -> startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + packageName))))
                    .setNegativeButton("Закрыть", null)
                    .show();
        } else {
            toast(Installer.describe(status, message));
        }
        renderContent();
    }

    // endregion
}

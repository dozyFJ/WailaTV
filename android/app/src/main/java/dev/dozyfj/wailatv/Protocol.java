package dev.dozyfj.wailatv;

/**
 * Общие константы для обмена между процессом интерфейса и процессом патчера ({@code :patcher}).
 * Патчер вынесен в отдельный процесс с largeHeap: интерфейс остаётся лёгким, а вся память,
 * занятая Apktool/smali, освобождается сразу после завершения задачи.
 */
public final class Protocol {
    private Protocol() {}

    // Клиент → сервис
    public static final int MSG_REGISTER = 1;
    public static final int MSG_UNREGISTER = 2;
    public static final int MSG_SCAN = 3;

    // Сервис → клиент
    public static final int MSG_LOG = 10;
    public static final int MSG_PROGRESS = 11;
    public static final int MSG_DONE = 12;
    public static final int MSG_SCAN_DONE = 13;
    public static final int MSG_SNAPSHOT = 14;

    public static final String ACTION_PATCH = "dev.dozyfj.wailatv.PATCH";
    public static final String EXTRA_JOB_DIR = "jobDir";

    public static final String KEY_JOB = "job";
    public static final String KEY_LINE = "line";
    public static final String KEY_LEVEL = "level";
    public static final String KEY_STEP = "step";
    public static final String KEY_STEP_TITLE = "stepTitle";
    public static final String KEY_PERCENT = "percent";
    public static final String KEY_DETAIL = "detail";
    public static final String KEY_OK = "ok";
    public static final String KEY_ERROR = "error";
    public static final String KEY_BUNDLE_DIR = "bundleDir";
    public static final String KEY_LINES = "lines";
    public static final String KEY_RUNNING = "running";

    /** Шаги патчинга — в том же порядке, что и в интерфейсе. */
    public static final String[] STEPS = {
            "Подготовка", "Загрузка патчей", "Чтение APK", "Применение патчей", "Запись APK", "Подпись", "Готово"
    };
    public static final int STEP_PREPARE = 0;
    public static final int STEP_LOAD = 1;
    public static final int STEP_READ = 2;
    public static final int STEP_PATCH = 3;
    public static final int STEP_WRITE = 4;
    public static final int STEP_SIGN = 5;
    public static final int STEP_DONE = 6;

    public static final String LEVEL_INFO = "I";
    public static final String LEVEL_WARN = "W";
    public static final String LEVEL_ERROR = "E";
}

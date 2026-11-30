# AGENTS.md — для ИИ-агентов

**WailaTV** — локальный аналог ReVanced Manager. Android, Java (интерфейс) + Kotlin (движок патчинга), без XML-разметки: UI строится кодом, как в Pulse.

## Устройство
- `MainActivity` — оболочка: шапка с Pill Tab Bar (`SlidingTabs`), содержимое, док. Разделы: `PatchScreen`, `LibraryScreen`, `HistoryScreen`, `SettingsScreen`.
- `Ui` — дизайн-система Pulse (glass, accentPill, тёмная тема). Новые карточки — через `ui.newCard()`.
- `engine/PatcherService` — процесс `:patcher`; связь через `Messenger` (`Protocol`). `PatchJob` — один запуск, `CatalogWriter` — описание набора в JSON.
- Данные: `files/bundles/<id>/{patches.rvp, meta.json, catalog.json}`, `files/jobs/<id>/{job.json, log.txt, result.json, patched.apk}`, `files/signing/wailatv.keystore`, `files/errors.log`.

## Правила
- **Никаких сетевых разрешений и запросов.** Приложение офлайн по определению.
- Интерфейс не должен грузить dex патчей — только `catalog.json`.
- `patches.rvp` должен быть только для чтения (Android 14+).
- R8 выключен намеренно: патчи загружаются динамически.
- Не меняй `applicationId` и ключ `android/signing/wailatv-release.jks` — иначе обновления не встанут поверх.
- При изменениях увеличивай `versionCode`.
- Интерфейс и тексты — на русском.

# Сторонние компоненты

| Компонент | Версия / коммит | Лицензия | Где используется |
|---|---|---|---|
| [ReVanced Patcher](https://github.com/ReVanced/revanced-patcher) | v22.0.2-dev.1 (`d7f12ab`) | GPL-3.0 | библиотека патчинга (`third_party/m2`) |
| [ReVanced Manager](https://github.com/ReVanced/revanced-manager) | `2a88257` | GPL-3.0 | бинарники `libaapt2.so` (`app/src/main/jniLibs`), логика сессии патчинга и импорта ключа |
| [ReVanced Library](https://github.com/ReVanced/revanced-library) | v4.0.0 | GPL-3.0 | `engine/ApkWriter.kt`, `engine/ApkSigner.kt` (адаптировано) |
| [Apktool (форк ReVanced)](https://github.com/ReVanced/Apktool) | 2.10.1.1 (`49eeed6`) | Apache-2.0 | декодирование/сборка ресурсов |
| [multidexlib2](https://github.com/ReVanced/multidexlib2) | 3.0.3.r3 | GPL-3.0 | чтение/запись multidex |
| [smali / dexlib2](https://github.com/google/smali) | 3.0.x | BSD-3-Clause | байткод Dalvik |
| apksig, apkzlib, aapt2 | AOSP | Apache-2.0 | подпись, запись APK, компиляция ресурсов |
| [ARSCLib / APKEditor](https://github.com/REAndroid/APKEditor) | ARSCLib.jar из APKEditor 1.4.9 | Apache-2.0 | склейка сплит-APK (`split/`, `app/libs/ARSCLib.jar`) |
| Bouncy Castle | 1.83 | MIT | ключи и сертификаты |
| Kotlin, Guava, Apache Commons | — | Apache-2.0 | зависимости патчера |

Изменения в сборочных скриптах сторонних проектов (только для локальной публикации артефактов, без изменения кода) описаны в `scripts/build-revanced-deps.sh`.

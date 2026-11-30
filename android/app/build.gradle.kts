plugins { id("com.android.application") }

val releaseSigning = listOf("WAILA_KEYSTORE", "WAILA_STORE_PASSWORD", "WAILA_KEY_ALIAS", "WAILA_KEY_PASSWORD")
    .map { System.getenv(it) }

android {
    namespace = "dev.dozyfj.wailatv"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.dozyfj.wailatv"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.3.0"
    }
    signingConfigs {
        create("wailaRelease") {
            if (releaseSigning.all { !it.isNullOrBlank() }) {
                storeFile = file(releaseSigning[0]!!)
                storePassword = releaseSigning[1]
                keyAlias = releaseSigning[2]
                keyPassword = releaseSigning[3]
            } else {
                // Постоянный ключ из репозитория: обновления APK ставятся поверх без удаления.
                storeFile = rootProject.file("signing/wailatv-release.jks")
                storePassword = "wailatv-public"
                keyAlias = "wailatv"
                keyPassword = "wailatv-public"
            }
        }
    }
    buildTypes {
        release {
            // Патчи грузятся динамически и обращаются к классам патчера, smali, Kotlin и Apktool,
            // поэтому R8 выключен (как и в ReVanced Manager).
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("wailaRelease")
        }
        debug {
            signingConfig = signingConfigs.getByName("wailaRelease")
        }
    }
    packaging {
        // aapt2 поставляется как libaapt2.so и должен быть распакован в nativeLibraryDir, чтобы его можно было запустить.
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += listOf(
                "META-INF/*.version", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/*.kotlin_module", "kotlin/**.kotlin_builtins",
                "**/*.proto", "DebugProbesKt.bin", "META-INF/INDEX.LIST",
            )
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("app.revanced:patcher-android:22.0.2-dev.1")
    // Для записи и подписи APK (как в revanced-library).
    implementation("com.android.tools.build:apkzlib:9.0.0")
    implementation("com.android.tools.build:apksig:9.0.0")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.83")
    // apkzlib использует типы Guava в публичном API.
    implementation("com.google.guava:guava:33.3.1-jre")
    // ARSCLib (REAndroid, Apache-2.0) — склейка сплит-APK, как в APKEditor.
    // Из jar убраны заглушки android.* и org.xmlpull.*: на Android они есть в системе.
    implementation(files("libs/ARSCLib.jar"))
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.freeCompilerArgs.addAll(
        // ReVanced Patcher собран с экспериментальными возможностями Kotlin (context parameters).
        "-Xskip-prerelease-check",
        "-Xcontext-parameters",
    )
}

// Прогон движка WailaTV на JVM: те же CatalogWriter / ApkWriter / ApkSigner, что и в приложении,
// и тот же ReVanced Patcher (JVM-вариант). Запускается в CI после сборки APK.
plugins {
    kotlin("jvm") version "2.3.10"
    application
}

kotlin { jvmToolchain(17) }

sourceSets["main"].kotlin.srcDirs(
    "src/main/kotlin",
    "../android/app/src/main/java/dev/dozyfj/wailatv/engine/shared",
)

dependencies {
    implementation("app.revanced:patcher-jvm:22.0.2-dev.1")
    implementation("com.android.tools.build:apkzlib:9.0.0")
    implementation("com.android.tools.build:apksig:9.0.0")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.83")
    implementation("com.google.guava:guava:33.3.1-jre")
    implementation("org.json:json:20250517")
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.freeCompilerArgs.addAll("-Xskip-prerelease-check", "-Xcontext-parameters")
}

application { mainClass.set("SmokeKt") }

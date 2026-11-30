pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Собранные из исходников ReVanced Patcher, Apktool (форк ReVanced) и multidexlib2.
        // GitHub Packages требует токен даже для чтения, поэтому артефакты лежат в репозитории.
        // Пересобрать: scripts/build-revanced-deps.sh
        maven(url = uri("${rootDir}/third_party/m2"))
        google()
        mavenCentral()
    }
}
rootProject.name = "WailaTV"
include(":app")

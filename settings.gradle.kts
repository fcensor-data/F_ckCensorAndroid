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
        google()
        mavenCentral()
        // Xposed API — только для компиляции, в модуль не попадает
        maven("https://api.xposed.info/")
    }
}

rootProject.name = "F_ckCensor-Android"
// app — приложение F_ckCensor: патчит Яндекс Музыку на телефоне;
// module — модуль подмены, который вшивается в ЯМ
include(":app", ":module")

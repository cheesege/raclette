// 在 Android（ICU 的 regex）上跑全部樣本：Android 的 java.util.regex 不是 OpenJDK 的實作，\d、\s 等的意義可能不同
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
    }
}

rootProject.name = "raclette-android-test"

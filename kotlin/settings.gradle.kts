rootProject.name = "raclette"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // 只有 R8 冒煙測試用到（com.android.tools:r8）
        google {
            content { includeGroup("com.android.tools") }
        }
    }
}

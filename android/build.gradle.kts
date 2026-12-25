plugins {
    id("com.android.library") version "9.4.1"
}

android {
    namespace = "io.github.cheesege.raclette.android"
    compileSdk = 36

    defaultConfig {
        // java.time 從 API 26 開始有
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    // 直接編譯 kotlin/ 的原始碼，測的就是發布出去的同一份程式
    sourceSets {
        getByName("main") { kotlin.directories.add("../kotlin/src/main/kotlin") }
        getByName("androidTest") { assets.directories.add(layout.buildDirectory.dir("testAssets").get().asFile.path) }
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("junit:junit:4.13.2")
}

// 樣本和共用案例複製成測試用的 assets
val copyTestAssets = tasks.register<Sync>("copyTestAssets") {
    from(rootDir.resolve("../rules")) { into("rules") }
    from(rootDir.resolve("../conformance")) { into("conformance") }
    into(layout.buildDirectory.dir("testAssets"))
}
tasks.matching { it.name.startsWith("merge") && it.name.contains("AndroidTest") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(copyTestAssets)
}

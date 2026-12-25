import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.20"
    `java-library`
    `maven-publish`
}

// JitPack 建置時會給 GROUP（com.github.cheesege）和 VERSION（tag）
group = System.getenv("GROUP") ?: "io.github.cheesege"
version = System.getenv("VERSION") ?: rootDir.resolve("../VERSION").readText().trim()

// 編譯成 JVM 11 bytecode，Android 也能用
java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
    withSourcesJar()
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        explicitApi()
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    testImplementation("junit:junit:4.13.2")
}

val repoRoot: File = rootDir.parentFile

// 把 rules/ 打包成 raclette-rules.json 放進 jar，Raclette.bundled() 讀得到（和函式庫同一個版本）
val bundleRules = tasks.register("bundleRules") {
    val rulesDir = repoRoot.resolve("rules")
    val versionFile = repoRoot.resolve("VERSION")
    val out = layout.buildDirectory.file("generated/rules/io/github/cheesege/raclette/raclette-rules.json")
    inputs.dir(rulesDir)
    inputs.file(versionFile)
    outputs.file(out)
    doLast {
        val providers = rulesDir.walk().filter { it.isFile && it.name == "rules.json" }
            .sortedBy { it.relativeTo(rulesDir).invariantSeparatorsPath }
            .map {
                @Suppress("UNCHECKED_CAST")
                (groovy.json.JsonSlurper().parse(it) as MutableMap<String, Any?>).apply { remove("\$schema") }
            }
            .toList()
        val doc = linkedMapOf(
            "schema_version" to 1,
            "version" to versionFile.readText().trim(),
            "license" to "Apache-2.0",
            "source" to "https://github.com/cheesege/raclette",
            "providers" to providers,
        )
        out.get().asFile.apply {
            parentFile.mkdirs()
            writeText(groovy.json.JsonOutput.toJson(doc))
        }
    }
}
sourceSets["main"].resources.srcDir(layout.buildDirectory.dir("generated/rules"))
tasks.named("processResources") { dependsOn(bundleRules) }
tasks.named("sourcesJar") { dependsOn(bundleRules) }

tasks.test {
    systemProperty("raclette.repo", repoRoot.absolutePath)
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// 把 rules/ 和 conformance/ 所有樣本的完整輸出寫成 JSON，給 tools/cross_check.py 和 Python 的輸出比對
tasks.register<JavaExec>("dumpSamples") {
    description = "Dump the parse result of every sample as JSON"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("io.github.cheesege.raclette.SampleDumpKt")
    workingDir = repoRoot
    args(
        (project.findProperty("out") ?: "kotlin/build/samples-kotlin.json").toString(),
        "rules",
        "conformance",
    )
}

// R8 冒煙測試：用 R8 混淆函式庫（Raclette 類別會被改名、搬到根 package，模擬 App 開 minify），
// 再執行 src/r8Smoke 的進入點，確認 bundled() 還讀得到規則
val r8Smoke = sourceSets.create("r8Smoke") {
    compileClasspath += sourceSets["main"].output + configurations["runtimeClasspath"]
    runtimeClasspath += output + compileClasspath
}
val r8 = configurations.create("r8")
dependencies { r8("com.android.tools:r8:9.6.3") }

val r8SmokeJar = tasks.register<Jar>("r8SmokeJar") {
    archiveClassifier.set("r8smoke")
    from(r8Smoke.output)
}

val r8Shrink = tasks.register<JavaExec>("r8Shrink") {
    val out = layout.buildDirectory.file("r8/shrunk.jar")
    val rules = file("src/r8Smoke/rules.pro")
    val program = files(tasks.named("jar"), r8SmokeJar, configurations["runtimeClasspath"])
    inputs.files(program, rules)
    outputs.file(out)
    classpath = r8
    mainClass.set("com.android.tools.r8.R8")
    doFirst {
        args(
            listOf("--release", "--classfile", "--output", out.get().asFile.path, "--pg-conf", rules.path, "--lib", System.getProperty("java.home")) +
                program.files.map { it.path },
        )
    }
}

tasks.register<JavaExec>("r8Check") {
    description = "Run the bundled-rules smoke test against an R8-obfuscated build"
    dependsOn(r8Shrink)
    classpath = files(layout.buildDirectory.file("r8/shrunk.jar"))
    mainClass.set("io.github.cheesege.raclette.smoke.SmokeMainKt")
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifactId = "raclette"
            from(components["java"])
            pom {
                name.set("Raclette")
                description.set("Scrape transaction data from Taiwanese bank and payment app notifications")
                url.set("https://github.com/cheesege/raclette")
                licenses {
                    license {
                        name.set("Apache-2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0")
                    }
                }
            }
        }
    }
}

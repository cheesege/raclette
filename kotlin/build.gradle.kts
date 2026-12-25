import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.20"
    `java-library`
    `maven-publish`
}

group = "io.github.cheesege"
version = rootDir.resolve("../VERSION").readText().trim()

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

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifactId = "raclette"
            from(components["java"])
            pom {
                name.set("Raclette")
                description.set("Community rules that scrape transaction data from bank and payment app notifications (Taiwan first)")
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

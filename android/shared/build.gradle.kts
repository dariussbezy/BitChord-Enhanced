// The iPhone app's shared module, compiled for the JVM. Everything in
// ../../shared/src/commonMain is used as it is; src/jvmMain is what appleMain is
// on the iPhone.
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

// See ../../shared/build.gradle.kts: a party server is the distributor's choice.
val partyServer = (System.getenv("LISTEN_TOGETHER_SERVER") ?: "").trim()
    .replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
val generated = layout.buildDirectory.dir("generated/defaults")
val generateDefaults = tasks.register("generateDefaults") {
    val out = generated.map { it.file("com/music/bitchord/BuildDefaults.kt") }
    val text = "package com.music.bitchord\n\nobject BuildDefaults {\n    const val LISTEN_TOGETHER_SERVER: String = \"$partyServer\"\n}\n"
    inputs.property("text", text)
    outputs.dir(generated)
    doLast { out.get().asFile.apply { parentFile.mkdirs() }.writeText(text) }
}

kotlin {
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }
    sourceSets {
        commonMain {
            kotlin.srcDir("../../shared/src/commonMain/kotlin")
            kotlin.srcDir(generateDefaults)
            dependencies {
                api(project(":innertubex"))
                api("io.ktor:ktor-client-core:3.6.3")
                implementation("io.ktor:ktor-client-content-negotiation:3.6.3")
                implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.3")
                api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
                api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
            }
        }
        jvmMain.dependencies {
            api("io.ktor:ktor-client-okhttp:3.6.3")
        }
        commonTest {
            kotlin.srcDir("../../shared/src/commonTest/kotlin")
            dependencies {
                implementation(kotlin("test"))
                implementation("io.ktor:ktor-client-mock:3.6.3")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
            }
        }
    }
}

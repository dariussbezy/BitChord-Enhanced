// The iPhone app's module, compiled for the JVM: its sources stay in ../../vendor.
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}
kotlin {
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }
    sourceSets {
        all {
            languageSettings.optIn("kotlin.RequiresOptIn")
            languageSettings.optIn("kotlin.ExperimentalStdlibApi")
        }
        commonMain {
            kotlin.srcDir("../../vendor/innertubex/src/commonMain/kotlin")
            dependencies {
                implementation("io.ktor:ktor-client-encoding:3.6.3")
                implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.3")
                implementation("io.ktor:ktor-client-content-negotiation:3.6.3")
                api("io.ktor:ktor-client-core:3.6.3")
                api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
                api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
                implementation(project(":quackjs"))
            }
        }
    }
}

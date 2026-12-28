// BitChord Enhanced for Android: the iPhone app's own shared Kotlin and Rust
// engine, with the SwiftUI screens written again in Compose.
pluginManagement {
    repositories {
        google()
        // Maven Central rate-limits CI runners (HTTP 429), so CI asks Google's mirror of it first.
        if (System.getenv("CI") != null) maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        val kotlin = "2.5.0"
        id("com.android.application") version "9.5.3"
        id("org.jetbrains.kotlin.multiplatform") version kotlin
        id("org.jetbrains.kotlin.plugin.serialization") version kotlin
        id("org.jetbrains.kotlin.plugin.compose") version kotlin
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        if (System.getenv("CI") != null) maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "BitChord Enhanced"
include(":quackjs", ":innertubex", ":shared", ":app")

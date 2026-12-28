// The iPhone app's module, compiled for the JVM: its sources stay in ../../vendor.
plugins { kotlin("multiplatform") }
kotlin {
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    sourceSets.commonMain { kotlin.srcDir("../../vendor/quackjs/src/commonMain/kotlin") }
}

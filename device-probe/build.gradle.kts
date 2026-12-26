plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "com.netonstream.privchat.ptsprobe"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.netonstream.privchat.ptsprobe"
        minSdk = 26
        targetSdk = 35
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}
androidComponents.beforeVariants { if (it.buildType != "debug") it.enable = false }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8) } }
dependencies {
    implementation(project(":sdk"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}

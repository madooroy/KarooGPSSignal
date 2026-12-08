plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.madooroy.gpssignal"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.madooroy.gpssignal"
        // Karoo 2 runs Android 8.1 (API 27); Karoo 3 runs Android 13 (API 33)
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.0.1-probe"
    }

    buildTypes {
        release {
            // Same key as every later release, or updates will not install over this one
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        // AGP's release lint can crash on Android Studio's bundled JDK 25 (seen on blib-sram, 2026-12)
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation("io.hammerhead:karoo-ext:1.1.9")
    // karoo-ext's inline event consumers decode JSON in the calling module
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("com.jakewharton.timber:timber:5.0.1")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")

    testImplementation("junit:junit:4.13.2")
}

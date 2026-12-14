plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.pacificsystems.universe3d.ar"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pacificsystems.universe3d.ar"
        minSdk = 26
        targetSdk = 34
        versionCode = 32
        versionName = "2.2.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        create("universe") {
            // fixed key so every new build installs over the old one
            storeFile = file("universe3d.keystore"); storePassword = "universe3d"
            keyAlias = "universe3d"; keyPassword = "universe3d"
        }
    }
    buildTypes {
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("universe") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += listOf("glb", "task", "filamat", "ktx", "mp4") }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    // AR: ARCore + Filament rendering (SceneView)
    implementation("io.github.sceneview:arsceneview:2.2.1")
    // Hand tracking: MediaPipe Hand Landmarker (21 points)
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    // Real apps inside: Shizuku (free, open source)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}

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
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildTypes {
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += listOf("glb", "task", "filamat", "ktx") }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    // AR: ARCore + Filament rendering (SceneView)
    implementation("io.github.sceneview:arsceneview:2.2.1")
    // Hand tracking: MediaPipe Hand Landmarker (21 points)
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
}

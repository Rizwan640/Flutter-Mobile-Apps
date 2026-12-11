plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.rizwan.airbridge"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.rizwan.airbridge"
        minSdk = 28
        targetSdk = 35
        versionCode = 6
        versionName = "0.6.0"
    }

    buildFeatures { compose = true }

    androidResources {
        noCompress += listOf("task")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

extra["ASSET_DIR"] = "$projectDir/src/main/assets"
apply(from = "download_tasks.gradle.kts")

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.15.0")

    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("com.google.mediapipe:tasks-vision:0.10.35")
    implementation("com.google.android.gms:play-services-nearby:19.5.1")
}

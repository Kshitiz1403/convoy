import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Firebase config is optional at build time so the project compiles before Firebase is set up.
// Without it the app starts on a "setup needed" screen.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

// Google Maps API key, from MAPS_API_KEY=... in local.properties (which isn't committed).
// Without a key the app uses OpenFreeMap only.
val mapsApiKey: String = Properties().run {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    getProperty("MAPS_API_KEY", "").trim()
}

android {
    namespace = "app.convoy"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.convoy"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // Real phones are ARM; dropping x86 (emulator-only) map libraries roughly halves the APK.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }

        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey
        buildConfigField("boolean", "HAS_MAPS_KEY", mapsApiKey.isNotEmpty().toString())
    }

    buildTypes {
        release {
            // Sideloaded to a few friends: no shrinking, signed with this machine's debug key.
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")

    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-database")
    implementation("com.google.firebase:firebase-auth")

    implementation("com.google.android.gms:play-services-location:21.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")

    // Google Maps (main map), with MapLibre + OpenFreeMap kept as the fallback.
    implementation("com.google.android.gms:play-services-maps:20.1.0")
    implementation("com.google.maps.android:maps-compose:9.0.1")
    implementation("org.maplibre.gl:android-sdk:13.8.0")
}

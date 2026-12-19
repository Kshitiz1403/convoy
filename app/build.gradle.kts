import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    // Screenshot tests: renders screens to PNGs on the PC (./gradlew recordRoborazziDebug)
    id("io.github.takahirom.roborazzi")
}

// Firebase config is optional at build time so the project compiles before Firebase is set up.
// Without it the app starts on a "setup needed" screen.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
    apply(plugin = "com.google.firebase.crashlytics")
}

// Google Maps API key, from MAPS_API_KEY=... in local.properties (which isn't committed).
// Without a key the app uses OpenFreeMap only.
val mapsApiKey: String = Properties().run {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    getProperty("MAPS_API_KEY", "").trim()
}

// Group links (https://<host>/join/K7QX2M) open Convoy. The host is the Firebase project's Hosting site,
// which serves the page and /.well-known/assetlinks.json (see hosting/). Another project: change both.
val joinHost = "convoy-57bb8.web.app"

android {
    namespace = "app.convoy"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.convoy"
        minSdk = 26
        targetSdk = 36
        versionCode = 43
        versionName = "0.37.0"
        // Real phones are ARM; dropping x86 (emulator-only) map libraries roughly halves the APK.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }

        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey
        manifestPlaceholders["JOIN_HOST"] = joinHost
        buildConfigField("String", "JOIN_HOST", "\"$joinHost\"")
        buildConfigField("boolean", "HAS_MAPS_KEY", mapsApiKey.isNotEmpty().toString())
        // The Places SDK takes the key in code (the Maps SDK reads it from the manifest).
        buildConfigField("String", "MAPS_API_KEY", "\"$mapsApiKey\"")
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

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Sharper screenshot rendering (shadows, elevation) in Robolectric
            all { it.systemProperty("robolectric.pixelCopyRenderMode", "hardware") }
        }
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
    implementation("com.google.firebase:firebase-crashlytics")
    implementation("com.google.firebase:firebase-messaging")

    implementation("com.google.android.gms:play-services-location:21.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")

    // Google Maps (main map), with MapLibre + OpenFreeMap kept as the fallback.
    implementation("com.google.android.gms:play-services-maps:20.1.0")
    implementation("com.google.maps.android:maps-compose:9.0.1")
    // Place search: Google Places (New), with Photon / OpenStreetMap as the fallback.
    implementation("com.google.android.libraries.places:places:6.1.0")
    implementation("org.maplibre.gl:android-sdk:13.8.0")

    // Tests run on the PC: alert logic (plain JUnit) and screenshots (Robolectric + Roborazzi).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.81.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.81.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// Shared, UI-free code used by the app (and later by other front ends). Same toolchain settings as :app.
android {
    namespace = "app.grappin.core"
    compileSdk = 35

    defaultConfig {
        minSdk = 30
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = false
    }
}

dependencies {
    // Format.appLocale() reads the in-app language through AppCompatDelegate (same version as :app).
    implementation("androidx.appcompat:appcompat:1.7.0")
}

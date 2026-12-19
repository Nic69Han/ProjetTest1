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
    // CookieStore exposes a StateFlow.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    // The streaming parsers read the public HTML pages of the services (a pure parser, no network, same version as :app).
    implementation("org.jsoup:jsoup:1.18.3")
}

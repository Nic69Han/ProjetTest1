plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// The network adapters shared by the phone and the TV app: OkHttp and NewPipeExtractor only (no database, no scheduler, no UI, no
// download engine, no resources). Same toolchain settings as :core.
android {
    namespace = "app.grappin.remote"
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
    api(project(":core"))
    // Same versions as :app. The extractor and the HTTP client appear in the public types of this module.
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
}

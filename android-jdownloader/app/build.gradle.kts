plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("app.cash.paparazzi")
}

android {
    namespace = "app.grappin"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.grappin"
        minSdk = 26
        targetSdk = 35
        // Overridden by the release workflow: -PversionName=X.Y.Z -PversionCode=N
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (project.findProperty("versionName") as String?)?.takeIf { it.isNotBlank() } ?: "1.0.0"
    }

    // Release signing: the keystore is never in the repository. The release workflow decodes it to a temporary file and
    // passes it through these environment variables; without them (local builds) the release is signed with the debug key.
    val releaseKeystore = System.getenv("GRAPPIN_KEYSTORE_FILE")?.takeIf { it.isNotBlank() && File(it).isFile }
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = File(releaseKeystore)
                storePassword = System.getenv("GRAPPIN_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("GRAPPIN_KEY_ALIAS")
                keyPassword = System.getenv("GRAPPIN_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8 stays off: the rules needed by youtubedl-android, media3, sshj and BouncyCastle are risky to get right
            // without a device to test on, and the APK is dominated by native libraries anyway.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // BouncyCastle (SFTP) ships multi-release manifests that clash when merged
        resources.excludes += "/META-INF/versions/**"
        // youtubedl-android ships yt-dlp/ffmpeg/python as native libs that must be extracted to disk to be executed.
        jniLibs { useLegacyPackaging = true }
    }
    // One APK per ABI (the native yt-dlp/python/ffmpeg bundles are large) + a universal APK.
    // By default only the arm64-v8a APK is built (almost every phone sold since ~2017).
    // Pass -PallAbis=true to also build armeabi-v7a, x86, x86_64 and the universal APK.
    val allAbis = (project.findProperty("allAbis") as String?)?.toBoolean() == true
    splits {
        abi {
            isEnable = true
            reset()
            if (allAbis) include("armeabi-v7a", "arm64-v8a", "x86", "x86_64") else include("arm64-v8a")
            isUniversalApk = allAbis
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Paparazzi (screenshots) needs the merged resources on the test classpath
        unitTests.isIncludeAndroidResources = true
    }
}

// ---- Marketing screenshots (Paparazzi): test-only, nothing of this reaches the APK.
// The shots live in app.grappin.screenshots and only run for the Paparazzi tasks (recordPaparazziDebug / verifyPaparazziDebug);
// the normal testDebugUnitTest skips them, and the record task runs nothing else.
val paparazziRun = gradle.startParameter.taskNames.any { it.contains("Paparazzi", ignoreCase = true) }
tasks.withType<Test>().configureEach {
    if (paparazziRun) filter.includeTestsMatching("app.grappin.screenshots.*")
    else filter.excludeTestsMatching("app.grappin.screenshots.*")
    jvmArgs("-Duser.language=en", "-Duser.country=US")
}
// Copy the recorded PNGs to <repo>/marketing/screens as <shot>-<light|dark>.png
val exportMarketingScreens by tasks.registering(Copy::class) {
    from(layout.projectDirectory.dir("src/test/snapshots/images"))
    include("app.grappin.screenshots_MarketingShots_*.png")
    into(rootProject.layout.projectDirectory.dir("marketing/screens"))
    rename { it.removePrefix("app.grappin.screenshots_MarketingShots_").replace("_light.png", "-light.png").replace("_dark.png", "-dark.png") }
}
val exportLogo by tasks.registering(Copy::class) {
    from(layout.projectDirectory.dir("src/test/snapshots/images"))
    include("app.grappin.screenshots_MarketingLogo_logo.png")
    into(rootProject.layout.projectDirectory.dir("marketing"))
    rename { "logo.png" }
}
tasks.matching { it.name == "recordPaparazziDebug" }.configureEach { finalizedBy(exportLogo) }
tasks.matching { it.name == "recordPaparazziDebug" }.configureEach { finalizedBy(exportMarketingScreens) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.13.1")
    // Per-app language (AppCompatDelegate.setApplicationLocales) on every API level
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jsoup:jsoup:1.18.3")

    // yt-dlp for Android (GPL-3.0): library = python + yt-dlp, ffmpeg = merge/convert/embed, aria2c = optional downloader
    val ytdlAndroid = "0.18.1"
    implementation("io.github.junkfood02.youtubedl-android:library:$ytdlAndroid")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$ytdlAndroid")
    implementation("io.github.junkfood02.youtubedl-android:aria2c:$ytdlAndroid")
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Built-in player: background playback with the system media notification, lock-screen and Bluetooth controls
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-ui:$media3")

    // Archives: 7z (+ xz codec), RAR (RAR 1.x-4.x only), password-protected ZIP
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
    implementation("com.github.junrar:junrar:7.5.5")
    implementation("net.lingala.zip4j:zip4j:2.11.5")
    // UI: frosted-glass navigation bar, drag-and-drop reordering
    implementation("dev.chrisbanes.haze:haze:1.1.1")
    implementation("sh.calvin.reorderable:reorderable:2.4.3")
    // Scheduler
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // FTP / FTPS (Apache-2.0) and SFTP (sshj, Apache-2.0; needs BouncyCastle, MIT, for its key exchange / host key algorithms)
    implementation("commons-net:commons-net:3.11.1")
    implementation("com.hierynomus:sshj:0.39.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.3")
    // Local HTTP server for the download engine tests (same version as OkHttp; test-only)
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20240303")
    // In-process servers for the FTP / SFTP integration tests (test-only, never shipped)
    testImplementation("org.apache.ftpserver:ftpserver-core:1.2.0")
    testImplementation("org.apache.sshd:sshd-core:2.13.1")
    testImplementation("org.apache.sshd:sshd-sftp:2.13.1")
    testImplementation("org.slf4j:slf4j-nop:2.0.13")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

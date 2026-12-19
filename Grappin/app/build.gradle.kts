import app.grappin.buildlogic.AppVersioning
import app.grappin.buildlogic.GateCodeDerivation
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("app.cash.paparazzi")
}

// ---- Version: the single source of truth is version.properties (X.Y.Z or X.Y.Z-alpha|beta|rc.N), see RELEASING.md.
// CI may override the name with -PversionName=...; it goes through the same validation. versionCode is always derived from
// the version (AppVersioning in buildSrc), never passed in, so it cannot disagree with the name.
val appVersion: AppVersioning.Parsed = run {
    val file = rootProject.file("version.properties")
    val fromFile = if (file.isFile) Properties().apply { file.inputStream().use { load(it) } }.getProperty("version")?.trim().orEmpty() else ""
    val override = (project.findProperty("versionName") as String?)?.trim().orEmpty()
    val raw = override.ifEmpty { fromFile }
    if (raw.isEmpty()) throw GradleException("No version: set version=X.Y.Z in ${file.path} (or pass -PversionName=X.Y.Z).")
    try { AppVersioning.parse(raw) } catch (e: IllegalArgumentException) {
        throw GradleException((e.message ?: "Invalid version") + " Source: " + (if (override.isNotEmpty()) "-PversionName" else "version.properties") + ".")
    }
}
val appVersionCode: Int = AppVersioning.versionCode(appVersion)

// Local/debug builds are named "<version>+debug.<short git sha>" ("+debug" without git). The "+..." part is SemVer build metadata:
// it is ignored when versions are compared, so the updater sees a debug build as exactly <version>.
// versionCode is the SAME as the release code of that version (not lower, not a special range). Android only refuses to install a
// LOWER code over a higher one; an equal or higher code installs as an update. In practice a debug build never replaces an installed
// release anyway: they are signed with different keys, so Android asks to uninstall first (INSTALL_FAILED_UPDATE_INCOMPATIBLE).
val debugSuffix: String = run {
    val sha = try {
        val r = providers.exec {
            commandLine("git", "rev-parse", "--short", "HEAD")
            workingDir = rootProject.projectDir
            isIgnoreExitValue = true
        }
        if (r.result.get().exitValue == 0) r.standardOutput.asText.get().trim().takeIf { it.matches(Regex("[0-9a-f]{4,40}")) } else null
    } catch (_: Exception) { null }   // git not installed
    if (sha != null) "+debug.$sha" else "+debug"
}

val aptabaseKey: String = run {
    val raw = ((project.findProperty("GRAPPIN_APTABASE_KEY") as String?) ?: System.getenv("GRAPPIN_APTABASE_KEY")).orEmpty().trim()
    if (raw.isEmpty() || Regex("A-[A-Z]{2}-[0-9]{6,20}").matches(raw)) raw
    else { logger.warn("GRAPPIN_APTABASE_KEY ignored: not an Aptabase app key (A-EU-... / A-US-...)."); "" }
}

// Optional lock code: GRAPPIN_GATE_CODE (Gradle property or environment variable, like the Aptabase key), 4 to 8 digits. Only its PBKDF2
// fingerprint (GateCodeDerivation) goes into BuildConfig; the plain code is never in the source, in git or in the APK. A release build
// without a valid code gets an empty fingerprint (the lock can then never open). Debug builds fall back to 0000 when it is absent.
val gateCode: String = run {
    val raw = ((project.findProperty("GRAPPIN_GATE_CODE") as String?) ?: System.getenv("GRAPPIN_GATE_CODE")).orEmpty().trim()
    if (raw.isEmpty() || GateCodeDerivation.isValidCode(raw)) raw
    else { logger.warn("GRAPPIN_GATE_CODE ignored: it must be 4 to 8 digits."); "" }
}
val gateHashRelease: String = if (gateCode.isEmpty()) "" else GateCodeDerivation.derive(gateCode)
val gateHashDebug: String = GateCodeDerivation.derive(gateCode.ifEmpty { "0000" })
val gateLength: Int = gateCode.ifEmpty { "0000" }.length

android {
    namespace = "app.grappin"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.grappin"
        minSdk = 30
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = appVersionCode
        versionName = appVersion.toString()
        // Optional anonymous analytics (opt-in in the app). The Aptabase app key is never in the source: it comes from the Gradle property
        // GRAPPIN_APTABASE_KEY or the environment variable of the same name. Absent or malformed: empty, and analytics are completely off.
        buildConfigField("String", "APTABASE_KEY", "\"$aptabaseKey\"")
        // The optional lock (see gateCode above): fingerprint, salt, iterations, number of digits. Empty fingerprint = never opens.
        buildConfigField("String", "GATE_HASH", "\"$gateHashRelease\"")
        buildConfigField("String", "GATE_SALT", "\"${GateCodeDerivation.SALT}\"")
        buildConfigField("int", "GATE_ITERATIONS", "${GateCodeDerivation.ITERATIONS}")
        buildConfigField("int", "GATE_LENGTH", "$gateLength")
        // In-app updates check the public releases of the app. Only the release build has anything to update to: the test build
        // (see "debug" below) is another app and must never offer to "update" itself to the release APK.
        buildConfigField("boolean", "UPDATES_ENABLED", "true")
        // The label of the launcher entry, the widgets and the quick settings tile (AndroidManifest.xml).
        manifestPlaceholders["appLabel"] = "@string/app_name"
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
        debug {
            versionNameSuffix = debugSuffix
            // The debug build is a "test build" that installs next to the real app: own package, own data, own label.
            // Everything keyed on the application id in the manifest uses ${applicationId} (FileProvider authority, reader task affinity).
            applicationIdSuffix = ".test"
            manifestPlaceholders["appLabel"] = "Grappin test"
            buildConfigField("boolean", "UPDATES_ENABLED", "false")
            buildConfigField("String", "GATE_HASH", "\"$gateHashDebug\"")
        }
        release {
            // R8 (code shrinking, obfuscation) + resource shrinking. The keep rules and the reason for each block are in
            // proguard-rules.pro; mapping.txt (to read a stack trace) is produced in app/build/outputs/mapping/release/.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        // The release build (same R8 and resource shrinking, same rules) signed with the debug key: this is
        // the variant the CI runs the on-device test suite against (-PminifiedTests=true, see testBuildType below), so a missing
        // keep rule fails a test instead of a user. It is never published. Run it by hand: ./gradlew :app:assembleMinifiedDebug
        create("minifiedDebug") {
            initWith(getByName("release"))
            // NOT debuggable on purpose: AGP turns obfuscation and optimisation off for debuggable builds, which would test nothing.
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            versionNameSuffix = debugSuffix
            matchingFallbacks += listOf("release")
            // What the test APK calls by its original name (see the file); the release build does not get it.
            proguardFiles("proguard-androidtest-keep.pro", "proguard-androidtest-pinned.pro")
            testProguardFiles("proguard-androidtest-rules.pro")
        }
    }
    // -PminifiedTests=true: connectedAndroidTest / assembleAndroidTest run against the minified app instead of the debug one.
    if ((project.findProperty("minifiedTests") as String?)?.toBoolean() == true) testBuildType = "minifiedDebug"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Readium (EPUB reader) declares that it needs java.time / java.util.* APIs desugared (AAR metadata check).
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // The catalogue list of Project Gutenberg packed in the assets (pg_catalog.bin) is already gzip: stored as it is (read straight from the APK, nothing to unpack twice).
    androidResources { noCompress += "bin" }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // BouncyCastle (SFTP) ships multi-release manifests that clash when merged
        resources.excludes += "/META-INF/versions/**"
        // youtubedl-android ships yt-dlp/ffmpeg/python as native libs that must be extracted to disk to be executed.
        jniLibs { useLegacyPackaging = true }
        // With minSdk >= 28 AGP stores dex uncompressed by default (faster first start, but +55 MB to download here):
        // the APK is downloaded from GitHub, so keep it compressed.
        dex { useLegacyPackaging = true }
    }
    // One APK per ABI (the native yt-dlp/python/ffmpeg bundles are large) + a universal APK.
    // By default only the arm64-v8a APK is built (almost every phone sold since ~2017).
    // Pass -PallAbis=true to also build armeabi-v7a, x86, x86_64 and the universal APK.
    // Pass -PemulatorAbi=true to build only x86_64 (what the CI emulator runs; a quarter of the native payload, see TESTING.md).
    val allAbis = (project.findProperty("allAbis") as String?)?.toBoolean() == true
    val emulatorAbi = (project.findProperty("emulatorAbi") as String?)?.toBoolean() == true
    splits {
        abi {
            isEnable = true
            reset()
            if (allAbis) include("armeabi-v7a", "arm64-v8a", "x86", "x86_64") else if (emulatorAbi) include("x86_64") else include("arm64-v8a")
            isUniversalApk = allAbis
        }
    }
    // Only the shared version rules are compiled into the tests (not the whole buildSrc): AppVersioning is unit-tested next to Version
    sourceSets.getByName("test").java.srcDir(rootProject.file("buildSrc/src/main/kotlin/app/grappin/buildlogic"))
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Paparazzi (screenshots) needs the merged resources on the test classpath
        unitTests.isIncludeAndroidResources = true
    }
}

// ---- Keep rules of the minified test variant (app/proguard-androidtest-keep.pro), generated with R8's TraceReferences.
// The instrumented tests call app and library members by their original names; R8 cannot see them from the app build. TraceReferences
// lists exactly the members the DEBUG test APK references in the UNMINIFIED app and libraries, as `-keep,allowobfuscation` member rules
// (AGP applies the app's mapping to the test APK, so names may still be obfuscated, members must only survive).
// The file is committed; CI regenerates it before the minified run (see TESTING.md). Run: ./gradlew :app:generateAndroidTestKeepRules
// Needs the SDK's cmdline-tools (their lib/r8.jar), as on GitHub's runners.
afterEvaluate {
    val sdk = android.sdkDirectory
    val keepFile = layout.projectDirectory.file("proguard-androidtest-keep.pro")
    val rawOut = layout.buildDirectory.file("tmp/trace-references/keep.pro")
    val libClasses = configurations.getByName("debugRuntimeClasspath").incoming.artifactView {
        attributes.attribute(Attribute.of("artifactType", String::class.java), "android-classes-jar")
    }.files
    val appClasses = layout.buildDirectory.file("intermediates/runtime_app_classes_jar/debug/bundleDebugClassesToRuntimeJar/classes.jar")
    val testApk = layout.buildDirectory.file("outputs/apk/androidTest/debug/app-debug-androidTest.apk")
    tasks.register<JavaExec>("generateAndroidTestKeepRules") {
        group = "verification"
        description = "Regenerates proguard-androidtest-keep.pro: what the instrumented tests reference in the app and its libraries (R8 TraceReferences)."
        dependsOn("assembleDebugAndroidTest", "bundleDebugClassesToRuntimeJar")
        inputs.files(libClasses)
        inputs.file(appClasses)
        outputs.file(keepFile)
        val r8 = File(sdk, "cmdline-tools/latest/lib/r8.jar")
        classpath(r8)
        mainClass.set("com.android.tools.r8.tracereferences.TraceReferences")
        argumentProviders.add(CommandLineArgumentProvider {
            val args = mutableListOf("--keep-rules", "--allowobfuscation",
                "--lib", File(sdk, "platforms/android-35/android.jar").path,
                "--source", testApk.get().asFile.path, "--target", appClasses.get().asFile.path)
            libClasses.files.sortedBy { it.path }.forEach { args += listOf("--target", it.path) }
            // Classes of the test-only libraries (android.test, ...) that android.jar does not have are not an error here.
            args += listOf("--map-diagnostics", "error", "info", "--output", rawOut.get().asFile.path)
            args
        })
        doFirst {
            if (!r8.isFile) throw GradleException("R8 not found: install the Android SDK cmdline-tools (expected $r8).")
            rawOut.get().asFile.parentFile.mkdirs()
        }
        doLast {
            val rules = rawOut.get().asFile.readLines().filter { it.isNotBlank() }
            keepFile.asFile.writeText(
                "# GENERATED by `./gradlew :app:generateAndroidTestKeepRules` (R8 TraceReferences): do not edit. CI regenerates it before the minified run.\n" +
                "# Added ONLY to the `minifiedDebug` build (see build.gradle.kts), never to release: what the instrumented tests reference by\n" +
                "# their original names in the app and its libraries. `allowobfuscation`: AGP applies the app's mapping to the test APK, so\n" +
                "# the members only have to survive shrinking and inlining.\n" + rules.joinToString("\n") + "\n")
        }
    }
}

// `./gradlew -q printVersion` prints what the release workflow needs (one implementation of the rules, no copy in shell).
tasks.register("printVersion") {
    val name = appVersion.toString(); val code = appVersionCode; val pre = appVersion.isPrerelease
    doLast {
        println("version=$name")
        println("versionCode=$code")
        println("prerelease=$pre")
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
// ---- Robolectric tests (Readium's Locator wraps android.net.Uri) run in a JVM of their own, after the normal unit tests: Robolectric registers
// security providers and other state JVM-wide, which breaks the SFTP (sshd) tests when both share a JVM. Run with ./gradlew :app:testDebugUnitTest.
val robolectricTests = listOf("app.grappin.BookLocatorsTest", "app.grappin.PhoneSettingsRobolectricTest", "app.grappin.ShareRobolectricTest", "app.grappin.DateSortPrefsTest", "app.grappin.AutoKeepPrefsTest", "app.grappin.NextPreloadCacheTest", "app.grappin.StreamCacheFreeSpaceTest", "app.grappin.PlaybackPrefsStoreTest")
afterEvaluate {
    val unit = tasks.named<Test>("testDebugUnitTest")
    val robolectric = tasks.register<Test>("testDebugUnitTestRobolectric") {
        group = "verification"
        description = "Unit tests that need Robolectric (own JVM)."
        testClassesDirs = unit.get().testClassesDirs
        classpath = unit.get().classpath
        robolectricTests.forEach { filter.includeTestsMatching(it) }
        jvmArgs("-Duser.language=en", "-Duser.country=US")
        shouldRunAfter(unit)
    }
    unit.configure {
        robolectricTests.forEach { filter.excludeTestsMatching(it) }
        // Not for the Paparazzi tasks: they run testDebugUnitTest with only the screenshot classes, and the extra task would run
        // those classes again (it gets the same screenshots-only filter) without Paparazzi's setup.
        if (!paparazziRun) finalizedBy(robolectric)
    }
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

// :core is built without the Compose compiler: its immutable value classes read by the screens are declared stable here.
composeCompiler {
    stabilityConfigurationFile.set(layout.projectDirectory.file("compose_stability.conf"))
}

dependencies {
    implementation(project(":core"))
    implementation(project(":player"))
    implementation(project(":remote"))
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    // Test builds only: finds leaked objects on its own (no setup, nothing sent anywhere). Never in release.
    debugImplementation("com.squareup.leakcanary:leakcanary-android:2.14")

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
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // Moments: the automatic film of a day or a trip is rendered on the phone (Transformer + its effects), nothing is uploaded
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-muxer:$media3")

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
    // Home screen widget (Jetpack Glance) and the QR code of "Share Grappin" (zxing core: encoder only, no camera)
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("com.google.zxing:core:3.5.3")
    // FTP / FTPS (Apache-2.0) and SFTP (sshj, Apache-2.0; needs BouncyCastle, MIT, for its key exchange / host key algorithms)
    implementation("commons-net:commons-net:3.11.1")
    implementation("com.hierynomus:sshj:0.39.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")

    // Built-in EPUB reader: Readium Kotlin toolkit (BSD-3-Clause). 3.0.3 is the newest release that builds with this project's Kotlin 2.0 /
    // compileSdk 35 / Media3 1.5 (3.2+ needs Kotlin 2.3+, 3.4 needs Kotlin 2.4 and compileSdk 36+); see README "EPUB reader".
    val readium = "3.0.3"
    implementation("org.readium.kotlin-toolkit:readium-shared:$readium")
    implementation("org.readium.kotlin-toolkit:readium-streamer:$readium")
    implementation("org.readium.kotlin-toolkit:readium-navigator:$readium")

    // NewPipeExtractor (GPL-3.0, JitPack): fast search and stream addresses for YouTube / SoundCloud (downloads stay on yt-dlp). It brings
    // nanojson, Rhino (MPL-2.0), jsoup (the newer one wins over the 1.18.3 above), protobuf-lite and jsr305. Needs desugaring (below).
    // v0.27.1 is the newest tag that builds on JitPack (Java 17 bytecode); see README "Moteur de recherche rapide".
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.3")
    // Local HTTP server for the download engine tests (same version as OkHttp; test-only)
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20240303")
    // Readium's Locator / Url wrap android.net.Uri: the reader's locator persistence test runs on Robolectric (only that test class)
    testImplementation("org.robolectric:robolectric:4.14.1")
    // In-process servers for the FTP / SFTP integration tests (test-only, never shipped)
    testImplementation("org.apache.ftpserver:ftpserver-core:1.2.0")
    testImplementation("org.apache.sshd:sshd-core:2.13.1")
    testImplementation("org.apache.sshd:sshd-sftp:2.13.1")
    testImplementation("org.slf4j:slf4j-nop:2.0.13")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")

    // On-device smoke tests (src/androidTest, run by `connectedDebugAndroidTest`; never shipped). Compose UI test comes from the BOM above.
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit-ktx:1.2.1")
    // Local server for the download end-to-end tests (same version as OkHttp)
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

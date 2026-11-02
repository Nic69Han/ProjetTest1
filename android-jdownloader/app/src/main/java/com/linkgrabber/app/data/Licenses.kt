package com.linkgrabber.app.data

data class LicenseEntry(val name: String, val license: String, val url: String)

/** Third-party components shown in Settings > About. Keep in sync with README.md and LICENSE. */
object Licenses {
    const val APP_LICENSE = "GPL-3.0-or-later"

    val all: List<LicenseEntry> = listOf(
        LicenseEntry("yt-dlp", "Unlicense (public domain)", "https://github.com/yt-dlp/yt-dlp"),
        LicenseEntry("youtubedl-android (library, ffmpeg, aria2c)", "GPL-3.0", "https://github.com/yausername/youtubedl-android"),
        LicenseEntry("FFmpeg (build bundled by youtubedl-android)", "LGPL-2.1+ / GPL-2.0+", "https://ffmpeg.org"),
        LicenseEntry("aria2", "GPL-2.0-or-later", "https://github.com/aria2/aria2"),
        LicenseEntry("Python (embedded runtime)", "PSF License", "https://www.python.org"),
        LicenseEntry("QuickJS", "MIT", "https://bellard.org/quickjs"),
        LicenseEntry("Jsoup", "MIT", "https://jsoup.org"),
        LicenseEntry("OkHttp", "Apache-2.0", "https://square.github.io/okhttp"),
        LicenseEntry("Coil", "Apache-2.0", "https://coil-kt.github.io/coil"),
        LicenseEntry("Jackson", "Apache-2.0", "https://github.com/FasterXML/jackson"),
        LicenseEntry("AndroidX, Jetpack Compose, Room", "Apache-2.0", "https://developer.android.com/jetpack"),
        LicenseEntry("Kotlin coroutines", "Apache-2.0", "https://github.com/Kotlin/kotlinx.coroutines"),
    )
}

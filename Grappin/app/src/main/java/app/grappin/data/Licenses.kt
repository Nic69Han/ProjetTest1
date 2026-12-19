package app.grappin.data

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
        LicenseEntry("NewPipeExtractor (fast search and stream addresses)", "GPL-3.0-or-later", "https://github.com/TeamNewPipe/NewPipeExtractor"),
        LicenseEntry("nanojson (NewPipe fork)", "Apache-2.0", "https://github.com/TeamNewPipe/nanojson"),
        LicenseEntry("Rhino (JavaScript engine, used by NewPipeExtractor)", "MPL-2.0", "https://github.com/mozilla/rhino"),
        LicenseEntry("Protocol Buffers (lite runtime)", "BSD-3-Clause", "https://github.com/protocolbuffers/protobuf"),
        LicenseEntry("QuickJS", "MIT", "https://bellard.org/quickjs"),
        LicenseEntry("Jsoup", "MIT", "https://jsoup.org"),
        LicenseEntry("OkHttp", "Apache-2.0", "https://square.github.io/okhttp"),
        LicenseEntry("LeakCanary by Square (test builds only)", "Apache-2.0", "https://square.github.io/leakcanary"),
        LicenseEntry("Coil", "Apache-2.0", "https://coil-kt.github.io/coil"),
        LicenseEntry("Jackson", "Apache-2.0", "https://github.com/FasterXML/jackson"),
        LicenseEntry("AndroidX, Jetpack Compose, Room", "Apache-2.0", "https://developer.android.com/jetpack"),
        LicenseEntry("Figtree (font)", "SIL Open Font License 1.1", "https://github.com/erikdkennedy/figtree"),
        LicenseEntry("Apache Commons Compress", "Apache-2.0", "https://commons.apache.org/proper/commons-compress"),
        LicenseEntry("XZ for Java", "Public domain / 0BSD", "https://tukaani.org/xz/java.html"),
        LicenseEntry("Junrar (RAR extraction)", "UnRAR licence (freeware, extraction only; not GPL-compatible)", "https://github.com/junrar/junrar"),
        LicenseEntry("Zip4j", "Apache-2.0", "https://github.com/srikanth-lingala/zip4j"),
        LicenseEntry("Haze (frosted-glass blur)", "Apache-2.0", "https://github.com/chrisbanes/haze"),
        LicenseEntry("Compose Reorderable", "Apache-2.0", "https://github.com/Calvin-LL/Reorderable"),
        LicenseEntry("AndroidX Media3 (ExoPlayer, HLS, MediaSession, UI, Transformer, Effect, Muxer)", "Apache-2.0", "https://developer.android.com/media/media3"),
        LicenseEntry("AndroidX WorkManager", "Apache-2.0", "https://developer.android.com/jetpack/androidx/releases/work"),
        LicenseEntry("Apache Commons Net (FTP / FTPS)", "Apache-2.0", "https://commons.apache.org/proper/commons-net"),
        LicenseEntry("sshj (SFTP)", "Apache-2.0", "https://github.com/hierynomus/sshj"),
        LicenseEntry("Bouncy Castle (cryptography for SFTP)", "MIT", "https://www.bouncycastle.org/java.html"),
        LicenseEntry("EdDSA-Java (Ed25519 keys for SFTP)", "CC0-1.0", "https://github.com/str4d/ed25519-java"),
        LicenseEntry("SLF4J API", "MIT", "https://www.slf4j.org"),
        LicenseEntry("Readium Kotlin toolkit (EPUB reader: shared, streamer, navigator)", "BSD-3-Clause", "https://github.com/readium/kotlin-toolkit"),
        LicenseEntry("Readium CSS (reader styles)", "BSD-3-Clause", "https://github.com/readium/readium-css"),
        LicenseEntry("OpenDyslexic (font bundled with Readium)", "SIL Open Font License 1.1", "https://opendyslexic.org"),
        LicenseEntry("Timber, Joda-Time, kotlinx.serialization (Readium dependencies)", "Apache-2.0", "https://github.com/JakeWharton/timber"),
        LicenseEntry("Kotlin coroutines", "Apache-2.0", "https://github.com/Kotlin/kotlinx.coroutines"),
        LicenseEntry("ZXing core (QR code of \"Share Grappin\")", "Apache-2.0", "https://github.com/zxing/zxing"),
        // Data sources of "Découvrir" (public data read over the network, nothing bundled).
        LicenseEntry("Radio Browser (community directory of radio stations: data)", "Open data, public API", "https://www.radio-browser.info"),
        LicenseEntry("Project Gutenberg (public-domain books and catalogue; a copy of its catalogue list, public-domain data, is included in the app)", "Public domain / public catalogue", "https://www.gutenberg.org"),
        LicenseEntry("Internet Archive (texts free to read and copy: search data and files)", "Public domain / open licences, public API", "https://archive.org"),
        LicenseEntry("LibriVox (free audiobook readings, public domain) and the Internet Archive audio collection that hosts them: search data and audio files", "Public domain recordings, public API", "https://librivox.org"),
        LicenseEntry("Standard Ebooks (public-domain editions and catalogue)", "Public domain / public catalogue", "https://standardebooks.org"),
        LicenseEntry("Wikisource (free texts and its EPUB export)", "Public domain / CC BY-SA, public API", "https://wikisource.org"),
        LicenseEntry("Open Library (book catalogue: search data)", "Open data, public API", "https://openlibrary.org"),
        LicenseEntry("Apple Music RSS feeds (chart data)", "Public feed", "https://rss.marketingtools.apple.com"),
        LicenseEntry("LRCLIB (song lyrics: data)", "Public API, open data", "https://lrclib.net"),
        LicenseEntry("Deezer public API (chart, search, genre and podcast data)", "Public API", "https://developers.deezer.com"),
        LicenseEntry("Apple Podcasts directory (iTunes Search API and top-podcasts feeds: show data, categories and covers)", "Public API and feeds", "https://performance-partners.apple.com/search-api"),
        LicenseEntry("Dailymotion public API (video listings)", "Public API", "https://developers.dailymotion.com"),
        LicenseEntry("Podcast feeds (each show's own public RSS feed: episodes and audio files)", "Public feeds, published by the shows", "https://www.rssboard.org/rss-specification"),
    )
}

/** Notice required by the SIL Open Font License for the bundled Figtree font (full text: assets/licenses/OFL-Figtree.txt). */
const val FIGTREE_NOTICE = "Copyright 2022 The Figtree Project Authors (https://github.com/erikdkennedy/figtree). " +
    "This Font Software is licensed under the SIL Open Font License, Version 1.1 (https://openfontlicense.org)."

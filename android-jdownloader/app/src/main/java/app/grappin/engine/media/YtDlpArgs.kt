package app.grappin.engine.media

/** Builds the yt-dlp argument list (without the URL) for a media download. Pure, unit-tested. */
object YtDlpArgs {
    const val OUTPUT_TEMPLATE = "%(title).200B [%(id)s].%(ext)s"
    const val SPONSORBLOCK_CATEGORIES = "sponsor,selfpromo,interaction"
    const val ARIA2C_BIN = "libaria2c.so"

    /** Presets whose container supports an embedded cover (mp4/m4a/mp3). */
    private fun canEmbedThumbnail(p: MediaPreset) = p != MediaPreset.AUDIO_ORIGINAL && p != MediaPreset.CUSTOM

    fun download(o: MediaOptions, outDir: String): List<String> {
        val a = ArrayList<String>()
        a += listOf("--no-playlist", "--newline", "--no-mtime", "--continue")
        a += listOf("-P", outDir, "-o", OUTPUT_TEMPLATE)

        when (o.preset) {
            MediaPreset.AUDIO_MP3 -> a += listOf("-f", "ba/b", "-x", "--audio-format", "mp3", "--audio-quality", "0")
            MediaPreset.AUDIO_M4A -> a += listOf("-f", "ba[ext=m4a]/ba/b", "-x", "--audio-format", "m4a")
            // Original stream (usually opus in webm, or m4a): no conversion at all.
            MediaPreset.AUDIO_ORIGINAL -> a += listOf("-f", "ba/b")
            MediaPreset.CUSTOM -> {
                val f = o.customFormat.trim()
                if (f.isEmpty()) a += videoArgs(0) else a += listOf("-f", f, "--merge-output-format", "mp4")
            }
            else -> a += videoArgs(o.preset.maxHeight)
        }

        if (o.embedMetadata) {
            a += "--embed-metadata"
            if (canEmbedThumbnail(o.preset)) a += "--embed-thumbnail"
        }
        // Subtitles only make sense with a picture: audio-only downloads never fetch them (one request less that can
        // be rate-limited by the site and fail the whole download).
        if (o.subtitles && !o.preset.audioOnly) {
            val langs = o.subtitleLangs.trim().ifEmpty { "en" }
            a += listOf("--write-subs", "--write-auto-subs", "--sub-langs", langs)
            // Video: embed in the mp4 (the .vtt is removed by yt-dlp). Custom: keep the subtitle file.
            if (o.preset != MediaPreset.CUSTOM) a += "--embed-subs"
        }
        if (o.sponsorBlock) a += listOf("--sponsorblock-remove", SPONSORBLOCK_CATEGORIES)
        if (o.rateLimitKb > 0) a += listOf("--limit-rate", "${o.rateLimitKb}K")
        if (o.useAria2c) a += listOf("--downloader", ARIA2C_BIN)
        return a
    }

    private fun videoArgs(maxHeight: Int): List<String> {
        val a = arrayListOf("-f", "bv*+ba/b")
        if (maxHeight > 0) a += listOf("-S", "res:$maxHeight")
        a += listOf("--merge-output-format", "mp4")
        return a
    }

    /** Makes a run use the Netscape cookies file at [path] (a temporary file the caller deletes afterwards). */
    fun cookies(path: String): List<String> = listOf("--cookies", path)

    /** Arguments of the metadata query (playlist aware, no download). */
    fun info(maxEntries: Int): List<String> =
        listOf("--dump-single-json", "--flat-playlist", "--no-warnings", "--skip-download",
            "--playlist-end", maxEntries.toString(), "--socket-timeout", "20")
}

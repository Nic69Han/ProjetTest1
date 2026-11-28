package app.grappin.engine.media

/** Builds the yt-dlp argument list (without the URL) for a media download. Pure, unit-tested. */
object YtDlpArgs {
    const val OUTPUT_TEMPLATE = "%(title).200B [%(id)s].%(ext)s"
    const val SPONSORBLOCK_CATEGORIES = "sponsor,selfpromo,interaction"
    const val ARIA2C_BIN = "libaria2c.so"

    /** Presets whose container supports an embedded cover (mp4/m4a/mp3). */
    private fun canEmbedThumbnail(p: MediaPreset) = p != MediaPreset.AUDIO_ORIGINAL && p != MediaPreset.AUDIO_OPUS && p != MediaPreset.CUSTOM

    /**
     * Escapes [s] as the literal source of a `--parse-metadata` rule: `%` is the template escape, `:` separates the source from the
     * field, and a source made only of word characters would be read as a FIELD NAME ("Coastline" would become the field %(Coastline)s),
     * so an empty-default field is appended, which makes it a template that yields the text itself.
     */
    internal fun metadataLiteral(s: String): String =
        s.replace('\\', '/').replace(Regex("""[\r\n]+"""), " ").replace("%", "%%").replace(":", "\\:") + "%(x|)s"

    /** `--parse-metadata` rules that set the tags of a track (the metadata step then writes them over the page's own). */
    internal fun tagArgs(t: TrackTags): List<String> {
        val a = ArrayList<String>()
        fun rule(value: String?, field: String) {
            if (!value.isNullOrBlank()) a += listOf("--parse-metadata", "${metadataLiteral(value.trim())}:%(meta_$field)s")
        }
        rule(t.title, "title")
        rule(t.artist, "artist")
        rule(t.album, "album")
        rule(t.albumArtist, "album_artist")
        if (t.number > 0) rule(t.number.toString(), "track")
        return a
    }

    /**
     * Output template of a track with its own name: the literal name, then the extension the engine chooses. The engine expands
     * environment variables in the template ("$HOME", "${X}"), so a `$` that could start one is replaced by its full-width form.
     */
    internal fun nameTemplate(name: String): String =
        // Cut BEFORE escaping (a cut "%%" would leave a lone "%"), and in bytes: a file name holds at most 255 bytes, not characters.
        utf8Prefix(name.replace('\\', ' ').replace('/', ' ').replace(Regex("""\$(?=[A-Za-z0-9_{])"""), "\uFF04").trim(), 200)
            .trim().ifEmpty { "track" }.replace("%", "%%") + ".%(ext)s"

    /** The longest prefix of [s] that takes at most [maxBytes] bytes in UTF-8, never splitting a character. */
    private fun utf8Prefix(s: String, maxBytes: Int): String {
        var bytes = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n = when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
            if (bytes + n > maxBytes) break
            bytes += n
            i += Character.charCount(cp)
        }
        return s.substring(0, i)
    }

    fun download(o: MediaOptions, outDir: String): List<String> {
        val a = ArrayList<String>()
        a += listOf("--no-playlist", "--newline", "--no-mtime", "--continue")
        a += listOf("-P", outDir, "-o", o.tags?.let { nameTemplate(it.title) } ?: OUTPUT_TEMPLATE)

        when (o.preset) {
            MediaPreset.AUDIO_MP3 -> a += listOf("-f", "ba/b", "-x", "--audio-format", "mp3", "--audio-quality", "0")
            MediaPreset.AUDIO_M4A -> a += listOf("-f", "ba[ext=m4a]/ba/b", "-x", "--audio-format", "m4a")
            // Original stream (usually opus in webm, or m4a): no conversion at all.
            MediaPreset.AUDIO_ORIGINAL -> a += listOf("-f", "ba/b")
            MediaPreset.AUDIO_OPUS -> a += listOf("-f", "ba/b", "-x", "--audio-format", "opus")
            MediaPreset.CUSTOM -> {
                val f = o.customFormat.trim()
                if (f.isEmpty()) a += videoArgs(0, o.codecLimit) else a += listOf("-f", f, "--merge-output-format", "mp4")
            }
            else -> a += videoArgs(o.preset.maxHeight, o.codecLimit)
        }

        // Tags of a track found from a streaming link are written by the metadata step, so it runs even when "embed metadata" is off.
        if (o.embedMetadata || o.tags != null) {
            a += "--embed-metadata"
            if (o.tags != null) a += tagArgs(o.tags)
            if (o.embedMetadata && canEmbedThumbnail(o.preset)) a += "--embed-thumbnail"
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

    private fun videoArgs(maxHeight: Int, codecLimit: String?): List<String> {
        val a = arrayListOf("-f", "bv*+ba/b")
        VideoCodecs.sortValue(maxHeight, codecLimit)?.let { a += listOf("-S", it) }
        a += listOf("--merge-output-format", "mp4")
        return a
    }

    /** Makes a run use the Netscape cookies file at [path] (a temporary file the caller deletes afterwards). */
    fun cookies(path: String): List<String> = listOf("--cookies", path)

    /** Makes a run present itself with exactly [userAgent] (the one the person's browser had when its cookies were given). */
    fun userAgent(userAgent: String): List<String> = listOf("--user-agent", userAgent)

    /** Arguments of the metadata query (playlist aware, no download). */
    fun info(maxEntries: Int): List<String> =
        listOf("--dump-single-json", "--flat-playlist", "--no-warnings", "--skip-download",
            "--playlist-end", maxEntries.toString(), "--socket-timeout", "20")

    /** Arguments of the query that finds a playable address (no download): one media, every format listed, no playlist. */
    fun stream(): List<String> =
        listOf("--dump-single-json", "--no-playlist", "--no-warnings", "--skip-download", "--socket-timeout", "20")
}

package app.grappin.journal

import app.grappin.engine.plugins.MediaErrorText
import java.util.concurrent.CancellationException

/**
 * What the existing diagnostic points of the app write to the journal. Each line is built from codes, counts and domain names: never a link, a
 * title or a file name. The private section of the app never calls this (see the isolation tests).
 */
object JournalEvents {
    private val HTTP_STATUS = Regex("""\bHTTP (?:Error )?(\d{3})\b""")

    // ---- downloads ----

    /** A short code for why a download failed: "ERR_HTTP_403", "ERR_PROTECTED", "ERR_TIMEOUT"... */
    fun downloadCode(isMedia: Boolean, error: Throwable?, message: String?): Pair<String, Int?> {
        val m = message ?: error?.message
        HTTP_STATUS.find(m.orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.let { return "ERR_HTTP_$it" to it }
        if (isMedia) when (MediaErrorText.classify(m)) {
            MediaErrorText.Kind.FORBIDDEN -> return "ERR_HTTP_403" to 403
            MediaErrorText.Kind.NOT_FOUND -> return "ERR_HTTP_404" to 404
            MediaErrorText.Kind.LOGIN -> return "ERR_LOGIN" to null
            MediaErrorText.Kind.DRM -> return "ERR_PROTECTED" to null
            MediaErrorText.Kind.OTHER -> {}
        }
        if (error is java.io.IOException) return JournalNetListener.codeOf(error) to null
        return "ERR_" + (error?.javaClass?.simpleName?.takeIf { it.isNotEmpty() }?.take(30) ?: "FAILED") to null
    }

    fun downloadFailed(url: String, isMedia: Boolean, error: Throwable) {
        if (error is CancellationException) return
        val (code, http) = downloadCode(isMedia, error, error.message)
        Journal.log.log(JournalLevel.ERROR, JournalTag.DL, "Failed · ${JournalRedactor.domain(url)}", Journal.detail(code = code, http = http, engine = engineOf(url, isMedia)))
    }

    fun downloadRetry(url: String, attempt: Int, max: Int, error: Throwable) {
        val (code, http) = downloadCode(false, error, error.message)
        Journal.log.log(JournalLevel.WARN, JournalTag.DL, "Retry $attempt of $max · ${JournalRedactor.domain(url)}", Journal.detail(code = code, http = http, retries = attempt, engine = engineOf(url, false)))
    }

    /** A file's source did not answer before any byte: the next source of the same file takes over (domains and a code only, never an address). */
    fun downloadFailover(from: String, to: String, error: Throwable) {
        val (code, http) = downloadCode(false, error, error.message)
        Journal.log.log(JournalLevel.WARN, JournalTag.DL, "Source changed · ${JournalRedactor.domain(from)} → ${JournalRedactor.domain(to)}", Journal.detail(code = code, http = http, engine = engineOf(from, false)))
    }

    /** A full edition of a book gave nothing in time: its lighter (text-only) edition on the same host is asked instead (domain and a code only). */
    fun downloadLighter(from: String, error: Throwable) {
        val (code, http) = downloadCode(false, error, error.message)
        Journal.log.log(JournalLevel.WARN, JournalTag.DL, "Lighter edition · ${JournalRedactor.domain(from)}", Journal.detail(code = code, http = http, engine = engineOf(from, false)))
    }

    /** The media engine tried again after a refusal (its own update) or without the subtitles. */
    fun engineRetry(url: String, code: String, attempt: Int) =
        Journal.log.log(JournalLevel.WARN, JournalTag.DL, "Engine retry · ${JournalRedactor.domain(url)}", Journal.detail(code = code, retries = attempt, engine = "yt-dlp"))

    fun linkFailed(url: String, message: String?) {
        val (code, http) = downloadCode(true, null, message)
        Journal.log.log(JournalLevel.WARN, JournalTag.DL, "Link check failed · ${JournalRedactor.domain(url)}", Journal.detail(code = code, http = http, engine = "yt-dlp"))
    }

    fun engineOf(url: String, isMedia: Boolean): String =
        if (isMedia) "yt-dlp" else url.substringBefore("://", "").lowercase().takeIf { it in setOf("http", "https", "ftp", "ftps", "sftp", "magnet") } ?: "other"

    // ---- playback ----

    fun playbackError(errorCode: Int, errorCodeName: String?, stream: Boolean) {
        val name = errorCodeName.orEmpty().removePrefix("ERROR_CODE_").ifEmpty { "UNKNOWN" }
        val words = name.lowercase().replace('_', ' ')
        val code = "ERR_" + name.take(40)
        Journal.log.log(JournalLevel.ERROR, JournalTag.PLAY, "Playback error · $words ($errorCode)", Journal.detail(code = code, engine = if (stream) "stream" else "local"))
    }

    fun streamNotFound(url: String, error: Throwable) {
        if (error is CancellationException) return
        val (code, http) = downloadCode(true, error, error.message)
        Journal.log.log(JournalLevel.ERROR, JournalTag.PLAY, "Stream not found · ${JournalRedactor.domain(url)}", Journal.detail(code = code, http = http, engine = "yt-dlp"))
    }

    // ---- streaming links (a service, a kind of link, codes and counts: never a title, an artist or an address) ----

    /** A pasted streaming link was read ([code] null) or not; [fallback] is "share-text", "slug" or "none" (what the track was looked for with when the page could not be read). */
    fun streamRead(service: String, kind: String, code: String?, ms: Long, fallback: String) {
        val head = "Streaming link · ${service.lowercase()} · ${kind.lowercase()}"
        if (code == null) Journal.log.log(JournalLevel.INFO, JournalTag.NET, "$head · read ok", Journal.detail(code = "OK", ms = ms))
        else Journal.log.log(JournalLevel.WARN, JournalTag.NET, "$head · read failed · fallback $fallback", Journal.detail(code = code, http = HTTP_STATUS.find(code.replace("ERR_HTTP_", "HTTP "))?.groupValues?.get(1)?.toIntOrNull(), ms = ms))
    }

    /** A short link of a streaming service could not be followed to an item. */
    fun streamShortFailed(service: String?) =
        Journal.log.log(JournalLevel.WARN, JournalTag.NET, "Streaming short link · ${service?.lowercase() ?: "unknown"} · not an item", Journal.detail(code = "ERR_UNSUPPORTED"))

    /** A share page that did not redirect was read for the item it stands for: [code] is resolved-by-anchor, no-anchor, blocked or fetch-failed. */
    fun streamSharePage(service: String, code: String) =
        Journal.log.log(if (code == "resolved-by-anchor") JournalLevel.INFO else JournalLevel.WARN, JournalTag.NET, "Streaming share page · ${service.lowercase()} · $code", Journal.detail(code = code))

    /** The page of an album could not be read: the track list came from another catalogue ([fallback] is deezer-album or title-only; [tracks] a count). */
    fun streamAlbumFallback(service: String, fallback: String, tracks: Int) =
        Journal.log.log(JournalLevel.WARN, JournalTag.NET, "Streaming album · ${service.lowercase()} · fallback $fallback · $tracks tracks", Journal.detail(code = fallback))

    /** One line of what the searches of a pasted link did (see MatchStats). */
    fun streamSearch(warn: Boolean, message: String, code: String) =
        Journal.log.log(if (warn) JournalLevel.WARN else JournalLevel.INFO, JournalTag.NET, message, Journal.detail(code = code))

    // ---- a link shared to the app (a mode, a shape and a code: never an address or a title) ----

    /** [outcome] is "ok", or "fallback(<code>)" when the link went to the review page; [mode] play / ask / download, [shape] single / multi. */
    fun share(mode: String, shape: String, outcome: String) =
        Journal.log.log(if (outcome == "ok") JournalLevel.INFO else JournalLevel.WARN, JournalTag.PLAY, "Share · $mode · $shape · $outcome", Journal.detail(code = outcome))

    // ---- news and free books ----

    fun news(source: String, category: String, items: Int, code: String?, ok: Int, total: Int) {
        val d = Journal.detail(code = code ?: "OK")
        if (code == null) Journal.log.log(JournalLevel.INFO, JournalTag.NEWS, "$source · $category · $items items" + if (total > 0) " ($ok of $total answered)" else "", d)
        else Journal.log.log(JournalLevel.WARN, JournalTag.NEWS, "$source · $category · failed" + if (total > 0) " ($ok of $total answered)" else "", d)
    }

    fun books(books: Int, code: String?, bytes: Long, ms: Long, bundled: Boolean) {
        val src = if (bundled) "bundled copy" else "update"
        if (code == null) Journal.log.log(JournalLevel.INFO, JournalTag.BOOKS, "Catalogue ready · $books books ($src)", Journal.detail(code = "OK", ms = ms))
        else Journal.log.log(JournalLevel.ERROR, JournalTag.BOOKS, "Catalogue failed ($src)", Journal.detail(code = code, ms = ms))
    }

    // ---- audiobooks and temporary copies of books (a domain and a code: never a title, a name or an address) ----

    /** A search, a shelf or the chapters of a reading could not be read. */
    fun audiobookFailed(url: String, error: Throwable) {
        if (error is CancellationException) return
        val (code, http) = downloadCode(false, error, error.message)
        Journal.log.log(JournalLevel.WARN, JournalTag.BOOKS, "Audiobook source failed · ${JournalRedactor.domain(url)}", Journal.detail(code = code, http = http, engine = engineOf(url, false)))
    }

    /** The audio of a reading could not be played or its chapters not kept. */
    fun audiobookTransfer(url: String, code: String) =
        Journal.log.log(JournalLevel.WARN, JournalTag.BOOKS, "Audiobook transfer failed · ${JournalRedactor.domain(url)}", Journal.detail(code = code, engine = engineOf(url, false)))

    /** The temporary copy of a book ("Read") could not be made: [code] is the short failure code ("HTTP_503", "TIMEOUT"). */
    fun tempCopyFailed(url: String, code: String) =
        Journal.log.log(JournalLevel.WARN, JournalTag.BOOKS, "Temporary copy failed · ${JournalRedactor.domain(url)}", Journal.detail(code = "ERR_$code", engine = engineOf(url, false)))

    // ---- library ----

    private val lastScan = java.util.concurrent.atomic.AtomicInteger(-1)

    /** A scan that found the same number of items as the last one is not worth a line (the scan runs at every change of the media collections). */
    fun libraryScan(items: Int, ms: Long) {
        if (lastScan.getAndSet(items) == items) return
        Journal.log.log(JournalLevel.INFO, JournalTag.LIB, "Scan finished · $items items", Journal.detail(code = "OK", ms = ms))
    }

    fun libraryError(what: String, error: Throwable) {
        if (error is CancellationException) return
        Journal.log.log(JournalLevel.ERROR, JournalTag.LIB, "$what failed", Journal.detail(code = "ERR_" + (error.javaClass.simpleName.ifEmpty { "FAILED" }).take(30)))
    }

    // ---- the app ----

    fun appStart(version: String, tier: String, network: String, region: String) =
        Journal.log.log(JournalLevel.INFO, JournalTag.APP, "Start · $version · $tier · $network · $region")

    fun engineReady(version: String?) =
        Journal.log.log(JournalLevel.INFO, JournalTag.APP, "Engine ready · yt-dlp ${version ?: "unknown"}", Journal.detail(code = "OK", engine = "yt-dlp"))

    fun engineFailed(error: String?) =
        Journal.log.log(JournalLevel.ERROR, JournalTag.APP, "Engine failed", Journal.detail(code = "ERR_ENGINE"))
}

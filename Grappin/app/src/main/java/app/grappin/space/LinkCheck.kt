package app.grappin.space

import app.grappin.engine.media.MediaFormat

/** The answer of the "is the link still valid?" check shown before a re-download. */
sealed interface LinkCheck {
    /** The check is running. */
    data object Checking : LinkCheck
    /** The link answers. [sizeBytes] and [etaSeconds] are null when unknown (a page, a media link without a size, no speed to estimate with). */
    data class Valid(val sizeBytes: Long?, val etaSeconds: Long?) : LinkCheck
    /** The link is dead, expired or refuses us; [reason] is short and has no link or login in it ("HTTP 404", "timeout"). */
    data class Expired(val reason: String?) : LinkCheck
}

object LinkChecks {
    /** Rounded up to the minute so "environ 1 min" never reads 0; null when the size or the speed is unknown. */
    fun eta(sizeBytes: Long?, bytesPerSecond: Long): Long? {
        if (sizeBytes == null || sizeBytes <= 0 || bytesPerSecond <= 0) return null
        return ((sizeBytes / bytesPerSecond + 59) / 60 * 60).coerceAtLeast(60)
    }

    /** From what an HTTP / FTP resolution found. */
    fun fromResolved(online: Boolean, sizeBytes: Long, error: String?, bytesPerSecond: Long): LinkCheck =
        if (online) sizeBytes.takeIf { it >= 0 }.let { LinkCheck.Valid(it, eta(it, bytesPerSecond)) } else LinkCheck.Expired(error?.takeIf { it.isNotBlank() })

    /** From a media (not a file) lookup: the biggest format size we were told, or the size the old download had. */
    fun fromMedia(estimatedBytes: Long?, bytesPerSecond: Long): LinkCheck =
        LinkCheck.Valid(estimatedBytes?.takeIf { it > 0 }, eta(estimatedBytes, bytesPerSecond))

    /** The size of a media download when only formats are known: the biggest video stream plus the biggest audio-only stream. */
    fun mediaEstimate(formats: List<MediaFormat>): Long? {
        val video = formats.filter { it.hasVideo }.mapNotNull { it.sizeBytes }.maxOrNull() ?: 0L
        val audio = formats.filter { !it.hasVideo && it.hasAudio }.mapNotNull { it.sizeBytes }.maxOrNull() ?: 0L
        return (video + audio).takeIf { it > 0 }
    }
}

/** What happened to a "Re-download" tap. */
enum class RedownloadResult { QUEUED, PRESENT, STILL_TRASHED, EXPIRED, UNKNOWN }

enum class RedownloadAction { CLEAR_REMOVED, OFFER_RESTORE, REFUSE_EXPIRED, REFUSE_UNKNOWN, QUEUE }

/** The order of the checks before a file is downloaded again (pure, unit tested). Nothing is queued unless every one passes. */
object RedownloadPlan {
    fun decide(file: FileState, check: LinkCheck, tryAnyway: Boolean): RedownloadAction = when {
        file is FileState.Present -> RedownloadAction.CLEAR_REMOVED
        file is FileState.Trashed -> RedownloadAction.OFFER_RESTORE
        file == FileState.Unknown -> RedownloadAction.REFUSE_UNKNOWN
        check is LinkCheck.Expired && !tryAnyway -> RedownloadAction.REFUSE_EXPIRED
        else -> RedownloadAction.QUEUE
    }
}

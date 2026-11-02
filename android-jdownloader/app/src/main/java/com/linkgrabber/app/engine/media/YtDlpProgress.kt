package com.linkgrabber.app.engine.media

import kotlin.math.max
import kotlin.math.min

enum class MediaPhase { PREPARING, DOWNLOADING, MERGING, CONVERTING, EMBEDDING, SPONSORBLOCK }

/** What can be read out of one yt-dlp (or aria2c) output line. Null fields = not present on that line. */
data class ProgressLine(
    val percent: Double? = null,
    val totalBytes: Long? = null,
    val speedBytes: Long? = null,
    val destination: Boolean = false,
    val phase: MediaPhase? = null,
)

object YtDlpProgress {
    private val PERCENT = Regex("""\[download]\s+(\d+(?:\.\d+)?)%""")
    private val TOTAL = Regex("""\bof\s+~?\s*(\d+(?:\.\d+)?)\s*([KMGT]?i?B)\b""")
    private val SPEED = Regex("""\bat\s+(\d+(?:\.\d+)?)\s*([KMGT]?i?B)/s""")
    // aria2c summary: [#2089b0 400KiB/10MiB(3%) CN:1 DL:115KiB ETA:1m25s]
    private val ARIA = Regex("""\[#\w+\s+[\d.]+[KMGT]?i?B/([\d.]+)([KMGT]?i?B)\((\d+)%\).*?DL:([\d.]+)([KMGT]?i?B)""")

    fun unit(u: String): Long = when (u.uppercase().replace("I", "")) {
        "B" -> 1L
        "KB" -> 1L shl 10
        "MB" -> 1L shl 20
        "GB" -> 1L shl 30
        "TB" -> 1L shl 40
        else -> 1L
    }

    private fun bytes(n: String, u: String): Long = (n.toDouble() * unit(u)).toLong()

    /** Bytes per second out of a yt-dlp progress line ("at 2.50MiB/s"), null when absent or "Unknown B/s". */
    fun parseSpeed(line: String): Long? {
        ARIA.find(line)?.let { return bytes(it.groupValues[4], it.groupValues[5]) }
        return SPEED.find(line)?.let { bytes(it.groupValues[1], it.groupValues[2]) }
    }

    fun parse(line: String): ProgressLine {
        val t = line.trim()
        ARIA.find(t)?.let {
            return ProgressLine(
                percent = it.groupValues[3].toDouble(), totalBytes = bytes(it.groupValues[1], it.groupValues[2]),
                speedBytes = bytes(it.groupValues[4], it.groupValues[5]), phase = MediaPhase.DOWNLOADING,
            )
        }
        val phase = when {
            t.startsWith("[Merger]") -> MediaPhase.MERGING
            t.startsWith("[ExtractAudio]") || t.startsWith("[VideoConvertor]") || t.startsWith("[Fixup") -> MediaPhase.CONVERTING
            t.startsWith("[EmbedThumbnail]") || t.startsWith("[Metadata]") || t.startsWith("[EmbedSubtitle]") ||
                t.startsWith("[ThumbnailsConvertor]") -> MediaPhase.EMBEDDING
            t.startsWith("[SponsorBlock]") || t.startsWith("[ModifyChapters]") -> MediaPhase.SPONSORBLOCK
            t.startsWith("[download]") -> MediaPhase.DOWNLOADING
            else -> null
        }
        val pct = PERCENT.find(t)?.groupValues?.get(1)?.toDoubleOrNull()
        val total = TOTAL.find(t)?.let { bytes(it.groupValues[1], it.groupValues[2]) }
        return ProgressLine(
            percent = pct, totalBytes = total, speedBytes = SPEED.find(t)?.let { bytes(it.groupValues[1], it.groupValues[2]) },
            destination = t.startsWith("[download] Destination:"), phase = phase,
        )
    }
}

/**
 * Folds yt-dlp output lines into one monotonic progress value. Video+audio downloads are two successive
 * streams ("Destination:" starts a new one); sizes of finished streams are accumulated.
 */
class MediaProgressTracker {
    data class Snapshot(
        val fraction: Float,
        val doneBytes: Long,
        /** Sum of the sizes of the streams seen so far, -1 when no size was ever reported. */
        val totalBytes: Long,
        val speed: Long,
        val phase: MediaPhase,
    )

    private var prevTotal = 0L
    private var curTotal = 0L
    private var curPct = 0.0
    private var streams = 0
    private var fraction = 0f
    private var speed = 0L
    private var phase = MediaPhase.PREPARING

    fun onLine(line: String) {
        val p = YtDlpProgress.parse(line)
        if (p.destination) {
            if (streams > 0) { prevTotal += curTotal }
            streams++
            curTotal = 0; curPct = 0.0
        }
        p.phase?.let { phase = it }
        if (p.percent != null) {
            if (streams == 0) streams = 1
            curPct = p.percent
            p.totalBytes?.let { curTotal = it }
            speed = p.speedBytes ?: if (p.percent >= 100.0) 0L else speed
            val total = prevTotal + curTotal
            val raw = if (total > 0) ((prevTotal + curTotal * curPct / 100.0) / total).toFloat() else (curPct / 100.0).toFloat()
            // Never go backwards (a second stream grows the total) and stay below 100% until yt-dlp is done.
            fraction = max(fraction, min(raw, 0.99f))
        }
    }

    fun snapshot(): Snapshot {
        val total = prevTotal + curTotal
        return Snapshot(
            fraction = fraction,
            doneBytes = if (total > 0) (fraction * total).toLong() else 0L,
            totalBytes = if (total > 0) total else -1L,
            speed = speed, phase = phase,
        )
    }
}

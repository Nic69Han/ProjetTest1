package app.grappin.moments

import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.min

/** How a photo moves on screen (Ken Burns). A clip does not move. */
enum class Motion { NONE, ZOOM_IN, ZOOM_OUT, PAN_LEFT, PAN_RIGHT }

/** One piece of the film: a photo shown for [durationMs], or [durationMs] of a clip from [sourceStartMs]. */
data class Segment(val item: MomentItem, val sourceStartMs: Long, val durationMs: Long, val motion: Motion)

/** The whole film: the pieces in order, then the end card; [musicStartMs] is where the music starts in its file. */
data class Timeline(val segments: List<Segment>, val endCardMs: Long, val musicStartMs: Long = 0) {
    val bodyMs: Long get() = segments.sumOf { it.durationMs }
    val totalMs: Long get() = bodyMs + endCardMs
}

/** The music of a film: a track of the library, or the calm default made by [CalmPad]. */
sealed interface MusicSource {
    data class Track(val location: String, val title: String, val artist: String?) : MusicSource
    data object Calm : MusicSource
}

/** Plans the length of every piece so that the film lasts 30 to 60 s and fits the music. Pure, unit-tested. */
object TimelinePlanner {
    const val MIN_TOTAL_MS = 30_000L
    const val MAX_TOTAL_MS = 60_000L
    const val DEFAULT_TOTAL_MS = 45_000L
    const val END_CARD_MS = 2_000L
    const val MIN_PHOTO_MS = 1_800L
    const val MAX_PHOTO_MS = 4_000L
    const val CLIP_MS = 4_000L
    const val MIN_CLIP_MS = 3_000L
    const val MAX_CLIP_MS = 5_000L

    /** The film's length: that of the music, kept between 30 and 60 s (45 s with no music). */
    fun targetMs(musicMs: Long?): Long = if (musicMs == null || musicMs <= 0) DEFAULT_TOTAL_MS else musicMs.coerceIn(MIN_TOTAL_MS, MAX_TOTAL_MS)

    private fun clipLength(i: MomentItem): Long = if (i.durationMs <= 0) CLIP_MS else min(CLIP_MS, i.durationMs).coerceAtLeast(min(MIN_CLIP_MS, i.durationMs))

    /** Where a segment of a clip starts: a quarter in (the first seconds are often shaky), but always with the whole segment left. */
    fun clipStart(i: MomentItem, lengthMs: Long): Long {
        if (i.durationMs <= lengthMs) return 0
        return min(i.durationMs / 4, i.durationMs - lengthMs).let { it / 100 * 100 }
    }

    private val MOTIONS = listOf(Motion.ZOOM_IN, Motion.PAN_RIGHT, Motion.ZOOM_OUT, Motion.PAN_LEFT)

    /** [picked] is in the order of the film. Items are dropped (the lowest scores first) when they do not fit the target. */
    fun plan(picked: List<Picked>, musicMs: Long?, musicStartMs: Long = 0): Timeline {
        val body = targetMs(musicMs) - END_CARD_MS
        var kept = picked
        // Too many: every photo needs its minimum time and every clip its own.
        fun minNeed(l: List<Picked>) = l.sumOf { if (it.item.video) clipLength(it.item).coerceAtMost(MIN_CLIP_MS.coerceAtLeast(1)) else MIN_PHOTO_MS }
        while (kept.size > 1 && minNeed(kept) > body) kept = kept - kept.minBy { it.score }
        val clips = kept.filter { it.item.video }
        val clipTotal = clips.sumOf { clipLength(it.item) }
        val photos = kept.count { it.item.photo }
        val photoMs = if (photos == 0) 0L else ((body - clipTotal).coerceAtLeast(MIN_PHOTO_MS * photos) / photos).coerceIn(MIN_PHOTO_MS, MAX_PHOTO_MS) / 100 * 100
        var photoIndex = 0
        val segments = kept.map { p ->
            if (p.item.video) {
                val len = clipLength(p.item)
                Segment(p.item, clipStart(p.item, len), len, Motion.NONE)
            } else Segment(p.item, 0, photoMs, MOTIONS[photoIndex++ % MOTIONS.size])
        }
        return Timeline(segments, END_CARD_MS, musicStartMs)
    }
}

/** What a Ken Burns frame looks like: scale about the centre and a shift, both in the units of the frame's [-1, 1] square. */
data class Placement(val scale: Float, val dx: Float, val dy: Float)

/** The maths of the effects (the render builds Media3 effects from them): pure so they can be tested without a device. */
object MomentMotion {
    const val ZOOM = 0.12f
    const val FADE_MS = 250L

    private fun ease(p: Float): Float { val t = p.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    /** The placement of a photo at [progress] (0..1 of its time on screen). The shift never goes beyond what the zoom covers: no black edge. */
    fun placement(m: Motion, progress: Float): Placement {
        val e = ease(progress)
        return when (m) {
            Motion.NONE -> Placement(1f, 0f, 0f)
            Motion.ZOOM_IN -> Placement(1f + ZOOM * e, 0f, 0f)
            Motion.ZOOM_OUT -> Placement(1f + ZOOM * (1 - e), 0f, 0f)
            Motion.PAN_LEFT -> Placement(1f + ZOOM * 0.8f, ZOOM * 0.7f * (1 - 2 * e), 0f)
            Motion.PAN_RIGHT -> Placement(1f + ZOOM * 0.8f, ZOOM * 0.7f * (2 * e - 1), 0f)
        }
    }

    /** Brightness 0..1 of a piece at [localMs]: it fades up from black at the start (unless [fadeIn] is false) and down at the end. */
    fun brightness(localMs: Long, durationMs: Long, fadeIn: Boolean = true, fadeOut: Boolean = true, fadeMs: Long = FADE_MS): Float {
        var b = 1f
        if (fadeIn && localMs < fadeMs) b = min(b, (localMs.coerceAtLeast(0).toFloat() / fadeMs))
        if (fadeOut && durationMs - localMs < fadeMs) b = min(b, ((durationMs - localMs).coerceAtLeast(0).toFloat() / fadeMs))
        return b
    }

    /**
     * The time inside a piece from the timestamp an effect receives: the effect may be given the time since the piece started, or
     * since the film started ([startMs] is where the piece starts in the film). Both are understood.
     */
    fun localMs(stampMs: Long, startMs: Long): Long = if (startMs > 0 && stampMs >= startMs) stampMs - startMs else stampMs

    /** Music gain 0..1 at [ms] of a film of [totalMs]: a short fade in, a long fade out. */
    fun musicGain(ms: Long, totalMs: Long, inMs: Long = 800, outMs: Long = 2_000): Float {
        var g = 1f
        if (ms < inMs) g = min(g, ms.coerceAtLeast(0).toFloat() / inMs)
        if (totalMs - ms < outMs) g = min(g, (totalMs - ms).coerceAtLeast(0).toFloat() / outMs)
        return g
    }
}

/** What the render job needs, as a few lines of text (WorkManager's data is limited to 10 KB). Pure, unit-tested. */
data class RenderPlan(
    val momentId: String,
    val title: String,
    val timeline: Timeline,
    val music: MusicSource,
    val width: Int = 1080,
    val height: Int = 1920,
) {
    val square: Boolean get() = width == height
}

object RenderPlanCodec {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")

    fun encode(p: RenderPlan): String = buildString {
        appendLine("v1")
        appendLine("id|" + enc(p.momentId))
        appendLine("title|" + enc(p.title))
        appendLine("size|${p.width}|${p.height}")
        appendLine("end|${p.timeline.endCardMs}")
        appendLine("music|" + when (val m = p.music) { MusicSource.Calm -> "calm"; is MusicSource.Track -> "track|" + enc(m.location) + "|" + enc(m.title) + "|" + enc(m.artist.orEmpty()) } + "|${p.timeline.musicStartMs}")
        for (s in p.timeline.segments) {
            val i = s.item
            appendLine("seg|" + listOf(enc(i.location), enc(i.name), if (i.video) "V" else "P", i.takenAt, i.shortSide, i.sizeBytes, i.durationMs, i.origin.name, enc(i.folder), s.sourceStartMs, s.durationMs, s.motion.name).joinToString("|"))
        }
    }

    fun decode(text: String): RenderPlan? = runCatching {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.firstOrNull() != "v1") return null
        var id = ""; var title = ""; var w = 1080; var h = 1920; var end = TimelinePlanner.END_CARD_MS
        var music: MusicSource = MusicSource.Calm; var musicStart = 0L
        val segs = ArrayList<Segment>()
        for (l in lines.drop(1)) {
            val f = l.split('|')
            when (f[0]) {
                "id" -> id = dec(f[1])
                "title" -> title = dec(f[1])
                "size" -> { w = f[1].toInt(); h = f[2].toInt() }
                "end" -> end = f[1].toLong()
                "music" -> if (f[1] == "calm") { music = MusicSource.Calm; musicStart = f[2].toLong() } else { music = MusicSource.Track(dec(f[2]), dec(f[3]), dec(f[4]).ifEmpty { null }); musicStart = f[5].toLong() }
                "seg" -> segs += Segment(
                    MomentItem(dec(f[1]), dec(f[2]), f[3] == "V", f[4].toLong(), f[5].toInt(), f[6].toLong(), f[7].toLong(), app.grappin.phone.Origin.valueOf(f[8]), dec(f[9])),
                    f[10].toLong(), f[11].toLong(), Motion.valueOf(f[12]),
                )
            }
        }
        if (id.isEmpty() || segs.isEmpty()) return null
        RenderPlan(id, title, Timeline(segs, end, musicStart), music, w, h)
    }.getOrNull()
}

/** The signature of the film and the line that goes with a share: the same everywhere, in the language of the app. */
object EndCard {
    const val URL = "github.com/Nic69Han/Grappin"
    const val LINK = "https://github.com/Nic69Han/Grappin"

    /** The text of the end card: the signature and the address, nothing else. */
    fun lines(madeWith: String): List<String> = listOf(madeWith.trim(), URL)

    /** The line that goes with a shared film. */
    fun shareText(madeWith: String): String = madeWith.trim() + "\n" + LINK

    /** The file name of a film: the title cleaned for a file system, with the id of the days so that two films never clash. */
    fun fileName(title: String, momentId: String): String {
        val t = app.grappin.engine.DownloadLayout.segment(title) ?: "Moment"
        val day = momentId.substringBefore("..")
        return "$t ($day).mp4"
    }
}

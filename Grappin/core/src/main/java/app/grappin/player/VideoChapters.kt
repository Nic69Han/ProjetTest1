package app.grappin.player

import org.json.JSONArray
import java.io.File
import java.io.RandomAccessFile

/** One chapter of a video or an episode. [endMs] is where the next one starts (or the end of the media). */
data class Chapter(val startMs: Long, val endMs: Long, val title: String)

/** Pure rules on a chapter list. */
object Chapters {
    /**
     * Sorted, with the ends filled from the next start, empty or duplicated starts dropped. A media with fewer than two chapters has none worth showing
     * (a single "chapter" is the whole media): the list is then empty and the player shows the plain bar. Chapters that start after the end are dropped.
     */
    fun normalize(raw: List<Chapter>, durationMs: Long): List<Chapter> {
        val sorted = raw.asSequence().filter { it.startMs >= 0 && (durationMs <= 0 || it.startMs < durationMs) }.sortedBy { it.startMs }.distinctBy { it.startMs }.take(MAX).toList()
        if (sorted.size < 2) return emptyList()
        return sorted.mapIndexed { i, c ->
            val end = sorted.getOrNull(i + 1)?.startMs ?: if (durationMs > 0) durationMs else maxOf(c.endMs, c.startMs)
            Chapter(c.startMs, end, cleanTitle(c.title))
        }
    }

    /** At most this many chapters are kept (a list of thousands is not chapters, and the bar could not draw them). */
    const val MAX = 300

    /** A title as shown: tags and control characters out (the direction marks of a right-to-left title stay), spaces folded, at most 200 characters. */
    fun cleanTitle(t: String): String =
        t.replace(Regex("<[^>]{0,200}>"), " ").replace(Regex("\\p{Cc}"), " ").replace(Regex("\\s+"), " ").trim().take(200)

    /** Index of the chapter holding [positionMs]; -1 for none (an empty list). A position past the last end is in the last chapter. */
    fun indexAt(chapters: List<Chapter>, positionMs: Long): Int {
        if (chapters.isEmpty()) return -1
        val i = chapters.indexOfLast { it.startMs <= positionMs }
        return if (i < 0) 0 else i
    }

    /** The segments of the bar as fractions (start, end) of [durationMs]; empty without chapters or a duration. */
    fun fractions(chapters: List<Chapter>, durationMs: Long): List<Pair<Float, Float>> {
        if (chapters.isEmpty() || durationMs <= 0) return emptyList()
        return chapters.map { (it.startMs.toFloat() / durationMs).coerceIn(0f, 1f) to (it.endMs.toFloat() / durationMs).coerceIn(0f, 1f) }
    }

    /** The chapter whose title goes above the bar while a thumb is at [fraction] (0..1); null without chapters. */
    fun atFraction(chapters: List<Chapter>, durationMs: Long, fraction: Float): Chapter? {
        if (chapters.isEmpty() || durationMs <= 0) return null
        return chapters.getOrNull(indexAt(chapters, (fraction.coerceIn(0f, 1f) * durationMs).toLong()))
    }

    /** The start of the chapter after [positionMs], null in the last one. */
    fun nextStart(chapters: List<Chapter>, positionMs: Long): Long? = chapters.firstOrNull { it.startMs > positionMs + 500 }?.startMs
}

/** Where chapter lists come from, as pure parsers. */
object ChapterParsers {
    /** yt-dlp's info JSON `chapters`: `[{"start_time": 0.0, "end_time": 95.0, "title": "Intro"}, ...]`. */
    fun fromYtDlp(array: JSONArray?, durationMs: Long): List<Chapter> {
        if (array == null) return emptyList()
        val raw = (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            if (!o.has("start_time")) return@mapNotNull null
            val start = (o.optDouble("start_time", -1.0) * 1000).toLong()
            val end = if (o.has("end_time")) (o.optDouble("end_time", 0.0) * 1000).toLong() else start
            Chapter(start, end, o.optString("title", "").trim())
        }
        return Chapters.normalize(raw, durationMs)
    }

    /** NewPipe's stream segments: a title and a start in seconds (its end is the next one's start). */
    fun fromSegments(segments: List<Pair<String, Int>>, durationMs: Long): List<Chapter> =
        Chapters.normalize(segments.map { (title, startSec) -> Chapter(startSec * 1000L, startSec * 1000L, title) }, durationMs)
}

/** Chapters written in an MP4 / M4V file by the "chpl" atom (what ffmpeg writes when yt-dlp embeds chapters). Pure on bytes. */
object Mp4Chapters {
    /** The "udta" box (the user data: the chapters, a title...) is small; a larger one is not read. */
    private const val MAX_UDTA = 1024 * 1024

    /** At most this many boxes are walked at one level (a fragmented file has thousands of fragments; the "moov" is near the start or the end). */
    private const val MAX_BOXES = 4096

    /**
     * Reads the chapters of the file at [path]; empty when it has none, is not an MP4 or is malformed (never throws). Only the box headers and the
     * small "udta" box are read, wherever the "moov" box is (at the start or at the end of the file). Blocking: not for the main thread.
     */
    fun read(path: String, durationMs: Long): List<Chapter> = Chapters.normalize(readRaw(path), durationMs)

    /** The chapters as written (not normalized: the duration may not be known yet). */
    fun readRaw(path: String): List<Chapter> =
        try { readOrThrow(path) } catch (e: java.io.IOException) { emptyList() } catch (e: RuntimeException) { emptyList() }

    private fun readOrThrow(path: String): List<Chapter> {
        val f = File(path)
        if (!f.isFile) return emptyList()
        return RandomAccessFile(f, "r").use { raf ->
            val moov = findBox(raf, 0L, raf.length(), "moov") ?: return@use emptyList()
            val udta = findBox(raf, moov.first, moov.second, "udta") ?: return@use emptyList()
            val udtaLen = udta.second - udta.first
            if (udtaLen <= 0 || udtaLen > MAX_UDTA) return@use emptyList()
            val body = ByteArray(udtaLen.toInt()).also { raf.seek(udta.first); raf.readFully(it) }
            val chpl = find(body, 0, body.size, "chpl") ?: return@use emptyList()
            parseChplRaw(body, chpl.first, chpl.second)
        }
    }

    /** The body (start, end) in the file of the first box named [name] between [from] and [to]; null when absent or the boxes are malformed. */
    private fun findBox(raf: RandomAccessFile, from: Long, to: Long, name: String): Pair<Long, Long>? {
        var pos = from
        var n = 0
        while (pos >= 0 && pos + 8 <= to && n++ < MAX_BOXES) {
            raf.seek(pos)
            val size32 = raf.readInt().toLong() and 0xFFFFFFFFL
            val type = ByteArray(4).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1)
            var header = 8L
            var size = size32
            if (size32 == 1L) {
                if (pos + 16 > to) return null
                size = raf.readLong(); header = 16
            }
            if (size32 == 0L) size = to - pos
            // A size smaller than its own header, negative (a 64-bit size with the top bit) or past the end: not a box.
            if (size < header || size > to - pos) return null
            if (type == name) return (pos + header) to (pos + size)
            pos += size
        }
        return null
    }

    /** The chapters in the body of a "moov" box (moov > udta > chpl). */
    fun parseMoov(moovBody: ByteArray, durationMs: Long): List<Chapter> {
        val udta = find(moovBody, 0, moovBody.size, "udta") ?: return emptyList()
        val chpl = find(moovBody, udta.first, udta.second, "chpl") ?: return emptyList()
        return parseChpl(moovBody, chpl.first, chpl.second, durationMs)
    }

    /** The body (start, end) of the first child box named [name] between [from] and [to]. */
    private fun find(b: ByteArray, from: Int, to: Int, name: String): Pair<Int, Int>? {
        var p = from
        var n = 0
        while (p + 8 <= to && n++ < MAX_BOXES) {
            val size = u32(b, p)
            val type = String(b, p + 4, 4, Charsets.ISO_8859_1)
            if (size < 8 || p + size > to) return null
            if (type == name) return (p + 8) to (p + size.toInt())
            p += size.toInt()
        }
        return null
    }

    private fun parseChpl(b: ByteArray, from: Int, to: Int, durationMs: Long): List<Chapter> = Chapters.normalize(parseChplRaw(b, from, to), durationMs)

    private fun parseChplRaw(b: ByteArray, from: Int, to: Int): List<Chapter> {
        if (to - from < 5) return emptyList()
        val version = b[from].toInt() and 0xFF
        var p = from + 4 + if (version == 1) 4 else 0
        if (p >= to) return emptyList()
        val count = b[p].toInt() and 0xFF
        p++
        val out = ArrayList<Chapter>(count)
        repeat(count) {
            if (p + 9 > to) return@repeat
            val start100ns = u64(b, p)
            p += 8
            val n = b[p].toInt() and 0xFF
            p++
            if (p + n > to) return@repeat
            val title = String(b, p, n, Charsets.UTF_8)
            p += n
            val ms = start100ns / 10_000
            out += Chapter(ms, ms, title)
        }
        return out
    }

    private fun u32(b: ByteArray, p: Int): Long =
        ((b[p].toLong() and 0xFF) shl 24) or ((b[p + 1].toLong() and 0xFF) shl 16) or ((b[p + 2].toLong() and 0xFF) shl 8) or (b[p + 3].toLong() and 0xFF)

    private fun u64(b: ByteArray, p: Int): Long = (u32(b, p) shl 32) or u32(b, p + 4)
}

/** What the sources found about the chapters of a page, kept until the player asks (the address of the page is the key). */
object ChapterStore {
    private val map = object : LinkedHashMap<String, List<Chapter>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Chapter>>?) = size > 64
    }

    private val _version = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Grows each time a page's chapters arrive: the player looks again (a stream's address is often found after the player opened). */
    val version: kotlinx.coroutines.flow.StateFlow<Int> = _version

    fun put(url: String, chapters: List<Chapter>) {
        if (url.isBlank()) return
        val changed = synchronized(map) { if (chapters.isEmpty()) map.remove(url) != null else map.put(url, chapters) != chapters }
        if (changed) _version.value++
    }
    fun get(url: String): List<Chapter> = if (url.isBlank()) emptyList() else synchronized(map) { map[url].orEmpty() }
}

/** Finds the chapters of what plays: what the source told (a streamed page), else what the file holds (read once, off the main thread). */
object VideoChapterLoader {
    private val files = object : LinkedHashMap<String, List<Chapter>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Chapter>>?) = size > 32
    }

    fun load(sourceUrl: String, location: String, durationMs: Long): List<Chapter> {
        val streamed = ChapterStore.get(sourceUrl).ifEmpty { ChapterStore.get(location) }
        if (streamed.isNotEmpty()) return Chapters.normalize(streamed, durationMs)
        if (location.isBlank() || location.startsWith("content://") || location.contains("://")) return emptyList()
        // The file's chapters as written are kept (read once); they are fitted to the duration on each call (it may be unknown the first time).
        val key = location
        val raw = synchronized(files) { files[key] } ?: Mp4Chapters.readRaw(location).also { synchronized(files) { files[key] = it } }
        return Chapters.normalize(raw, durationMs)
    }
}

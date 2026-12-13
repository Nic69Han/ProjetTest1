package app.grappin.player

import app.grappin.data.DownloadKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What it takes to give a queue entry back after the app was closed (a file on the phone, or a streamed address with what "keep" needs). */
data class SavedItem(
    val id: Long,
    val location: String,
    val title: String,
    val subtitle: String,
    val video: Boolean,
    val thumbnail: String?,
    /** Set for an item played from the network: its address and how it plays. Null for a file. */
    val stream: SavedStream? = null,
) {
    val isStream: Boolean get() = stream != null
}

data class SavedStream(val url: String, val direct: Boolean, val live: Boolean, val keep: SavedKeep?)

data class SavedKeep(
    val kind: String, val packageName: String, val fileName: String, val ytdlpOptions: String?, val mimeType: String?, val thumbnail: String?,
    val podcastKey: String?, val publishedAt: Long?, val publishedPrecision: Int,
)

/** The playback session: the queue around the current item, where it stopped and how it plays. */
data class SavedSession(
    val items: List<SavedItem>,
    val index: Int,
    val positionMs: Long,
    val durationMs: Long,
    val from: String,
    val listBound: Boolean,
    val shuffle: Boolean,
    val repeat: String,
    val speed: Float,
    val savedAt: Long,
) {
    val current: SavedItem? get() = items.getOrNull(index)
}

/**
 * The saved session as a small versioned JSON text. The reader never throws: a text it does not understand (damaged, from a newer version, too big)
 * gives null and the app starts with nothing to restore. Pure, unit-tested.
 */
object SessionCodec {
    /** The format written now. A later version adds a step to [upgrade]; an older file is read through it. */
    const val VERSION = 1
    const val MAX_ITEMS = 200
    const val MAX_TEXT = 200
    const val MAX_ADDRESS = 2048
    const val MAX_BYTES = 1_500_000

    private fun String.cut() = if (length > MAX_TEXT) take(MAX_TEXT) else this

    fun encode(s: SavedSession): String {
        val items = JSONArray()
        for (i in s.items.take(MAX_ITEMS)) items.put(itemJson(i))
        return JSONObject()
            .put("v", VERSION).put("savedAt", s.savedAt).put("index", s.index).put("pos", s.positionMs).put("dur", s.durationMs)
            .put("from", s.from.cut()).put("listBound", s.listBound).put("shuffle", s.shuffle).put("repeat", s.repeat).put("speed", s.speed.toDouble())
            .put("items", items).toString()
    }

    private fun itemJson(i: SavedItem): JSONObject {
        val o = JSONObject().put("id", i.id).put("loc", i.location).put("t", i.title.cut()).put("s", i.subtitle.cut()).put("video", i.video)
        i.thumbnail?.let { o.put("img", it) }
        i.stream?.let { st ->
            val so = JSONObject().put("url", st.url).put("direct", st.direct).put("live", st.live)
            st.keep?.let { k ->
                so.put("keep", JSONObject().put("kind", k.kind).put("pkg", k.packageName.cut()).put("file", k.fileName.cut()).put("pub", k.publishedAt ?: JSONObject.NULL).put("prec", k.publishedPrecision).apply {
                    k.ytdlpOptions?.let { put("opts", it) }; k.mimeType?.let { put("mime", it) }; k.thumbnail?.let { put("img", it) }; k.podcastKey?.let { put("pod", it) }
                })
            }
            o.put("stream", so)
        }
        return o
    }

    /** Null when [text] is not a session this version can read. Never throws. */
    fun decode(text: String): SavedSession? = try {
        if (text.length > MAX_BYTES) null else JSONObject(text).let(::upgrade)?.let(::read)
    } catch (e: Exception) {
        null
    }

    /**
     * Brings a file to [VERSION]; null for a version that is unknown (newer, or none). When the format changes, bump [VERSION] and add a branch that
     * rewrites the previous version's object into the new one (oldest first), so that a session saved before an update is still read after it.
     */
    private fun upgrade(o: JSONObject): JSONObject? = when (o.optInt("v", -1)) {
        VERSION -> o
        else -> null
    }

    private fun read(o: JSONObject): SavedSession? {
        val arr = o.optJSONArray("items") ?: return null
        val items = ArrayList<SavedItem>()
        for (k in 0 until minOf(arr.length(), MAX_ITEMS)) items.add(readItem(arr.optJSONObject(k) ?: return null) ?: return null)
        if (items.isEmpty()) return null
        val index = o.optInt("index", 0)
        if (index !in items.indices) return null
        return SavedSession(
            items, index, o.optLong("pos", 0).coerceAtLeast(0), o.optLong("dur", 0).coerceAtLeast(0), o.optString("from", "").cut(), o.optBoolean("listBound", false),
            o.optBoolean("shuffle", false), o.optString("repeat", "OFF"), o.optDouble("speed", 1.0).toFloat().takeIf { it in 0.25f..4f } ?: 1f, o.optLong("savedAt", 0),
        )
    }

    private fun readItem(o: JSONObject): SavedItem? {
        val loc = o.optString("loc", "").takeIf { it.isNotEmpty() && it.length <= MAX_ADDRESS } ?: return null
        val stream = o.optJSONObject("stream")?.let { so ->
            val url = so.optString("url", "").takeIf { it.isNotEmpty() && it.length <= MAX_ADDRESS } ?: return null
            val keep = so.optJSONObject("keep")?.let { k ->
                val kind = k.optString("kind", "").takeIf { n -> DownloadKind.entries.any { it.name == n } } ?: return null
                SavedKeep(
                    kind, k.optString("pkg", ""), k.optString("file", ""), k.optString("opts", "").ifEmpty { null }, k.optString("mime", "").ifEmpty { null },
                    k.optString("img", "").ifEmpty { null }, k.optString("pod", "").ifEmpty { null }, if (k.isNull("pub")) null else k.optLong("pub"), k.optInt("prec", 0),
                )
            }
            SavedStream(url, so.optBoolean("direct", false), so.optBoolean("live", false), keep)
        }
        return SavedItem(o.optLong("id", 0), loc, o.optString("t", ""), o.optString("s", ""), o.optBoolean("video", false), o.optString("img", "").ifEmpty { null }, stream)
    }
}

/** When to write the session and what to keep of it. Pure, unit-tested. */
object SessionRules {
    /** The position is written at most this often while playing (the same pace as the saved position of a file). */
    const val WRITE_INTERVAL_MS = ResumeRules.SAVE_INTERVAL_MS

    /** [force]: a pause, a new track, the app leaving the screen. Otherwise the last write must be old enough. */
    fun shouldWrite(lastWriteMs: Long?, nowMs: Long, force: Boolean): Boolean = force || lastWriteMs == null || nowMs - lastWriteMs >= WRITE_INTERVAL_MS || nowMs < lastWriteMs

    /**
     * The saved window of a queue: [items] with the ones that cannot be saved (null) left out, cut to [max] entries around the current one.
     * Null when the current item itself cannot be saved (the session is then not written at all).
     */
    fun window(items: List<SavedItem?>, index: Int, max: Int = SessionCodec.MAX_ITEMS): Pair<List<SavedItem>, Int>? {
        if (items.getOrNull(index) == null) return null
        val kept = ArrayList<SavedItem>()
        var at = 0
        for ((i, it) in items.withIndex()) {
            if (it == null) continue
            if (i == index) at = kept.size
            kept.add(it)
        }
        if (kept.size <= max) return kept to at
        // Keep about a third behind the current item and the rest ahead.
        val behind = (max / 3).coerceAtMost(at)
        val from = (at - behind).coerceAtLeast(0).coerceAtMost((kept.size - max).coerceAtLeast(0))
        return kept.subList(from, from + max).toList() to (at - from)
    }

    /**
     * A queue given back (shown but not loaded, see PlayerController.giveBack) as the session to write: the entries that cannot be saved are left out.
     * Null when its current entry cannot be saved (the file then keeps what it had).
     */
    fun ofQueue(
        items: List<QueueItem>, index: Int, positionMs: Long, durationMs: Long, from: String, listBound: Boolean, shuffle: Boolean, repeat: String, speed: Float, now: Long,
    ): SavedSession? {
        val (saved, at) = window(items.map(SessionItems::of), index) ?: return null
        return SavedSession(saved, at, positionMs.coerceAtLeast(0), durationMs.coerceAtLeast(0), from, listBound, shuffle, repeat, speed, now)
    }

    /**
     * [item] added to a queue that is shown but not loaded ([items], current at [index]): after the current entry ([next]) or at the end. An entry
     * already in the queue moves there (the current one stays where it is). Returns the index of the current entry afterwards.
     */
    fun addToShown(items: MutableList<QueueItem>, index: Int, item: QueueItem, next: Boolean): Int {
        var cur = index
        val at = items.indexOfFirst { it.id == item.id }
        when {
            at == cur -> Unit
            at >= 0 -> { val q = items.removeAt(at); if (at < cur) cur--; items.add(if (next) cur + 1 else items.size, q) }
            else -> items.add(if (next) (cur + 1).coerceAtMost(items.size) else items.size, item)
        }
        return cur
    }

    /**
     * Where the current entry is once the entries at [removed] are taken out of a queue of [size] (deleted files): its new index and true when it is
     * still the same entry; when it went, the next one that is left takes its place (else the one before), at its start.
     */
    fun afterRemoval(index: Int, removed: Collection<Int>, size: Int): Pair<Int, Boolean> {
        val gone = removed.filter { it in 0 until size }.toSet()
        if (size - gone.size <= 0) return 0 to false
        fun shifted(i: Int) = i - gone.count { it < i }
        if (index !in gone) return shifted(index) to true
        val pick = (index + 1 until size).firstOrNull { it !in gone } ?: (index - 1 downTo 0).first { it !in gone }
        return shifted(pick) to false
    }

    /** What comes back of a saved session. [positionMs] is 0 when the current item had to change. */
    data class Restored(val session: SavedSession, val positionMs: Long)

    /**
     * A saved session as it can be played now: the entries whose file is gone ([exists] false for a file; a streamed entry always stays) are dropped.
     * When the current entry is gone, the next one that is left takes its place (else the previous one), at its start. Null when nothing is left.
     */
    fun restore(saved: SavedSession, exists: (String) -> Boolean): Restored? {
        val ok = saved.items.map { it.isStream || exists(it.location) }
        if (ok.none { it }) return null
        val kept = saved.items.filterIndexed { i, _ -> ok[i] }
        if (ok[saved.index]) {
            val at = ok.take(saved.index).count { it }
            return Restored(saved.copy(items = kept, index = at), saved.positionMs)
        }
        val next = (saved.index + 1 until ok.size).firstOrNull { ok[it] }
        val pick = next ?: (saved.index - 1 downTo 0).first { ok[it] }
        val at = ok.take(pick).count { it }
        return Restored(saved.copy(items = kept, index = at), 0L)
    }
}

/**
 * The file that holds the session: written whole to a temporary file then renamed over the old one (a crash or a kill never leaves half of it),
 * read tolerantly. Lives in the app's private folder; never given a backup, never read by anything else. Not for the private section: nothing of it
 * plays through the player that writes here.
 */
class SessionStore(private val dir: File, name: String = "session.json") {
    private val file = File(dir, name)
    private val tmp = File(dir, "$name.tmp")

    /** Writes [s]; false when the disk refused. Blocking: call off the main thread. */
    @Synchronized
    fun write(s: SavedSession): Boolean = try {
        dir.mkdirs()
        tmp.writeText(SessionCodec.encode(s))
        // Some file systems refuse to rename over an existing file.
        tmp.renameTo(file) || run { file.delete(); tmp.renameTo(file) }
    } catch (e: Exception) {
        false
    }

    /** The saved session, or null when there is none or it cannot be read. Blocking. */
    @Synchronized
    fun read(): SavedSession? = try {
        if (!file.isFile || file.length() > SessionCodec.MAX_BYTES) null else SessionCodec.decode(file.readText())
    } catch (e: Exception) {
        null
    }

    /** Forgets the saved session. */
    @Synchronized
    fun clear() {
        runCatching { file.delete() }
        runCatching { tmp.delete() }
    }

    val exists: Boolean get() = file.isFile
}

/** The conversion between a queue entry and what is saved of it. Pure, unit-tested. */
object SessionItems {
    /** Null for what is never saved: a chapter of a book (it has its own place), an address that carries private headers, or an oversized address. */
    fun of(q: QueueItem): SavedItem? {
        if (q.audiobook != null || q.location.length > SessionCodec.MAX_ADDRESS) return null
        val kind = q.kind == MediaKind.VIDEO
        val st = q.stream ?: return SavedItem(q.id, q.location, q.title, q.subtitle, kind, q.thumbnailUrl?.takeIf { it.length <= SessionCodec.MAX_ADDRESS })
        // Headers (cookies, tokens) are never written to disk: such an entry is simply not kept.
        if (st.headers.isNotEmpty() || st.keep?.headers?.isNotBlank() == true || st.url.length > SessionCodec.MAX_ADDRESS) return null
        val keep = st.keep?.let { k ->
            SavedKeep(k.dlKind.name, k.packageName, k.fileName, k.ytdlpOptions, k.mimeType, k.thumbnailUrl, k.podcastKey, k.publishedAt, k.publishedPrecision)
        }
        return SavedItem(q.id, q.location, q.title, q.subtitle, kind, q.thumbnailUrl?.takeIf { it.length <= SessionCodec.MAX_ADDRESS }, SavedStream(st.url, st.direct, st.live, keep))
    }

    fun toQueueItem(i: SavedItem): QueueItem {
        val kind = if (i.video) MediaKind.VIDEO else MediaKind.AUDIO
        val st = i.stream ?: return QueueItem(i.id, i.location, i.title, i.subtitle, kind, i.thumbnail)
        // A podcast episode is read through the guarded client only when its address is known as an enclosure: that set lives in memory, so it is filled again here.
        if (st.keep?.podcastKey != null) app.grappin.explorer.PodcastEnclosures.register(st.url)
        val keep = st.keep?.let { k ->
            KeepTemplate(
                DownloadKind.entries.firstOrNull { it.name == k.kind } ?: DownloadKind.FILE, k.packageName, k.fileName, k.ytdlpOptions, null, k.mimeType, k.thumbnail,
                k.podcastKey, k.publishedAt, k.publishedPrecision,
            )
        }
        return QueueItem.streamed(StreamSpec(st.url, st.direct, keep = keep, live = st.live), i.title, i.subtitle, kind, i.thumbnail)
    }
}

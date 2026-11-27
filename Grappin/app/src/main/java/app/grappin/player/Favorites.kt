package app.grappin.player

import app.grappin.data.FavoriteEntity
import app.grappin.dupes.UrlNormalizer

/**
 * What a heart needs to favourite a title that is not a file of the phone (a streamed title, shown with a cloud): where it plays from
 * ([url], the canonical address) and what the Favourites list shows for it.
 */
data class FavoriteRef(val url: String, val title: String, val subtitle: String = "", val thumbnailUrl: String? = null, val video: Boolean = false, val durationMs: Long = 0) {
    /** The key of the favourite: the same one whichever screen the title is seen from. */
    val key: String get() = Favorites.streamKey(url)
}

/**
 * The one favourites logic: keys, optimistic state, re-keying when a streamed title is kept, and the list. Pure and unit-tested.
 *
 * A favourite is identified by a key: the file location for a file of the phone, "stream:<canonical address>" for a streamed title
 * ([Favorites.streamKey]). When the title is kept (downloaded), its reference is re-keyed to the file ([rekeyPairs]); until that is written, both keys
 * are seen as favourites ([visibleKeys]) so no screen shows a stale heart.
 */
object Favorites {
    /** "stream:<address>", the address in its canonical form (www / youtu.be / tracking parameters do not make another title). */
    fun streamKey(url: String): String = StreamLocations.locationOf(UrlNormalizer.normalize(url))

    /** [location] as a key: a stream address is canonicalised, a file location is kept as it is. */
    fun keyOf(location: String): String = if (StreamLocations.isStream(location)) streamKey(StreamLocations.urlOf(location)) else location

    /** Address (canonical) -> file location of the finished downloads, the first one wins. */
    fun fileByUrl(downloads: List<Pair<String, String?>>): Map<String, String> {
        val m = HashMap<String, String>()
        for ((url, saved) in downloads) if (!saved.isNullOrEmpty()) m.putIfAbsent(UrlNormalizer.normalize(url), saved)
        return m
    }

    /** The key a toggle works on: the file when the streamed title is already kept (one favourite, not two), else the key itself. */
    fun canonicalKey(location: String, fileByUrl: Map<String, String>): String {
        val key = keyOf(location)
        return if (StreamLocations.isStream(key)) fileByUrl[UrlNormalizer.normalize(StreamLocations.urlOf(key))] ?: key else key
    }

    /**
     * The keys that read as favourites: the stored ones, plus the other face of each kept title (the file of a favourited reference, the reference
     * of a favourited file), so the heart of a row is right whichever way the title is shown. [urlByFile] is the reverse of [fileByUrl].
     */
    fun visibleKeys(stored: Set<String>, fileByUrl: Map<String, String>): Set<String> {
        if (fileByUrl.isEmpty()) return stored
        val urlByFile = HashMap<String, String>().also { m -> for ((u, f) in fileByUrl) m.putIfAbsent(f, u) }
        val out = LinkedHashSet(stored)
        for (k in stored) {
            if (StreamLocations.isStream(k)) fileByUrl[UrlNormalizer.normalize(StreamLocations.urlOf(k))]?.let(out::add)
            else urlByFile[k]?.let { out.add(StreamLocations.locationOf(it)) }
        }
        return out
    }

    private val DIRECT_AUDIO = Regex("""\.(mp3|m4a|aac|ogg|oga|opus|wav|flac)(\?|#|$)""", RegexOption.IGNORE_CASE)

    /** True when [url] is an audio file itself (a podcast episode): it plays directly, the engine does not have to find its sound. */
    fun isDirectAudio(url: String): Boolean = DIRECT_AUDIO.containsMatchIn(url)

    /** True when the heart of [location] is on. */
    fun isFavorite(keys: Set<String>, location: String): Boolean = location.isNotEmpty() && keyOf(location) in keys

    /** What a tap on a heart does: [key] is added ([on]) or removed with every other face of the title ([removeKeys]). */
    data class Toggle(val key: String, val on: Boolean, val removeKeys: Set<String>)

    /**
     * The tap on the heart of [location] ([hasRef]: the caller can describe a streamed title) when [visible] is what the screens show now.
     * Null: nothing to do (no location, or a streamed title that cannot be described). A title that is shown as a favourite is removed, whichever
     * of its faces (file, reference) is stored; otherwise it is added under its canonical key.
     */
    fun toggle(location: String, hasRef: Boolean, visible: Set<String>, fileByUrl: Map<String, String>): Toggle? {
        if (location.isEmpty()) return null
        val key = canonicalKey(location, fileByUrl)
        if (StreamLocations.isStream(key) && !hasRef) return null
        val own = keyOf(location)
        val on = key in visible || own in visible
        return Toggle(key, !on, if (on) visibleKeys(setOf(key, own), fileByUrl) else emptySet())
    }

    /** The stored favourites with the taps that the database has not confirmed yet (true: added, false: removed): the heart flips at once. */
    fun withPending(stored: Set<String>, pending: Map<String, Boolean>): Set<String> {
        if (pending.isEmpty()) return stored
        val out = LinkedHashSet(stored)
        for ((k, on) in pending) if (on) out.add(k) else out.remove(k)
        return out
    }

    /** What is still waiting for the database after [stored] came in: a tap the stored state already shows is confirmed. */
    fun settle(pending: Map<String, Boolean>, stored: Set<String>): Map<String, Boolean> = pending.filter { (k, on) -> (k in stored) != on }

    /** The references whose title was kept: (key of the reference, location of the file) to re-key. */
    fun rekeyPairs(rows: List<FavoriteEntity>, fileByUrl: Map<String, String>): List<Pair<String, String>> {
        if (fileByUrl.isEmpty()) return emptyList()
        return rows.filter { StreamLocations.isStream(it.location) }.mapNotNull { r ->
            fileByUrl[UrlNormalizer.normalize(StreamLocations.urlOf(r.location))]?.let { r.location to it }
        }
    }

    /** The stored row of a streamed title. */
    fun rowOf(ref: FavoriteRef, now: Long): FavoriteEntity =
        FavoriteEntity(ref.key, now, ref.title, ref.subtitle.ifBlank { null }, ref.thumbnailUrl, if (ref.video) "VIDEO" else "AUDIO", ref.durationMs)

    /** The item the list draws for a streamed favourite: a cloud item (see [StreamingPlaylists.cloudItem]). */
    fun cloudItem(row: FavoriteEntity): LibraryItem = StreamingPlaylists.cloudItem(
        StreamEntryMeta(row.location, row.title.orEmpty(), row.subtitle.orEmpty(), row.thumbnailUrl, row.durationMs),
    ).let { if (row.kind == "VIDEO") it.copy(kind = MediaKind.VIDEO) else it }

    /**
     * Every favourite in stored order (newest first): a file as it is in the library (null when it is gone); a streamed reference as the file once it
     * is kept and still there, else as its cloud item.
     */
    fun entries(all: List<LibraryItem>, rows: List<FavoriteEntity>, fileByUrl: Map<String, String> = emptyMap()): List<FavoriteEntry> {
        val byLoc = all.filter { it.available }.associateBy { it.location }
        val seen = HashSet<String>()
        return rows.mapNotNull { r ->
            if (!StreamLocations.isStream(r.location)) return@mapNotNull if (seen.add(r.location)) FavoriteEntry(r.location, byLoc[r.location]) else null
            val file = fileByUrl[UrlNormalizer.normalize(StreamLocations.urlOf(r.location))]?.let { byLoc[it] }
            val loc = file?.location ?: r.location
            if (!seen.add(loc)) null else FavoriteEntry(loc, file ?: cloudItem(r))
        }
    }
}

package app.grappin.player

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import app.grappin.data.MediaTagsEntity
import app.grappin.data.PlayerDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Artist / album tags of a media file; every field is null when the file has nothing usable. */
data class MediaTags(val artist: String? = null, val album: String? = null, val albumArtist: String? = null) {
    val isEmpty: Boolean get() = artist == null && album == null && albumArtist == null

    companion object {
        private val PLACEHOLDERS = setOf("unknown", "<unknown>", "unknown artist", "unknown album", "<unknown artist>", "<unknown album>", "n/a", "null", "none", "-", "?")

        /** Trimmed text, or null for blank values and the placeholders players and MediaStore write when a tag is missing. */
        fun clean(raw: String?): String? {
            val t = raw?.trim().orEmpty()
            if (t.isEmpty() || t.lowercase() in PLACEHOLDERS) return null
            return t
        }

        fun of(artist: String?, album: String?, albumArtist: String?) = MediaTags(clean(artist), clean(album), clean(albumArtist))
    }
}

/** When a cached tag row can be trusted: the file still has the size and modification time it had when it was read. */
object TagCache {
    fun stamp(sizeBytes: Long, modifiedMs: Long) = "$sizeBytes:$modifiedMs"
    fun isFresh(cachedStamp: String?, stamp: String) = cachedStamp != null && cachedStamp == stamp
    /** A file without a usable stamp (unknown size and date) is never cached: it would never be seen as changed. */
    fun cacheable(stamp: String) = stamp != "0:0" && stamp != "-1:0" && stamp != "0:-1"
}

/**
 * Finds the tags of the scanned files. Order: what MediaStore already knows (free), then the Room cache (valid while the
 * file is unchanged), then the file itself through [MediaMetadataRetriever]. What was read is cached as it goes (every
 * [BATCH] files), so a file is opened once, not at every launch, and an interrupted pass loses little.
 * Cancellable: the caller cancels an outdated pass; [onProgress] receives the tags found so far (a growing map).
 */
class TagResolver(private val ctx: Context, private val dao: PlayerDao) {
    // Opening a media file is slow and memory hungry: two at a time.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val readers = Dispatchers.IO.limitedParallelism(2)

    suspend fun resolve(media: List<DiskMedia>, onProgress: suspend (Map<String, MediaTags>) -> Unit = {}): Map<String, MediaTags> {
        if (media.isEmpty()) return emptyMap()
        val cached = try { dao.mediaTags().associateBy { it.location } } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyMap() }
        val out = HashMap<String, MediaTags>(media.size)
        val todo = ArrayList<DiskMedia>()
        for (m in media) {
            val store = MediaTags.of(m.artist, m.album, m.albumArtist)
            if (!store.isEmpty) { out[m.location] = store; continue }
            val row = cached[m.location]
            if (row != null && TagCache.isFresh(row.stamp, m.stamp)) {
                MediaTags.of(row.artist, row.album, row.albumArtist).takeIf { !it.isEmpty }?.let { out[m.location] = it }
            } else todo += m
        }
        // What the cache and MediaStore already know is shown at once; the files are read after.
        onProgress(HashMap(out))
        for (batch in todo.chunked(BATCH)) {
            val reads = coroutineScope { batch.map { m -> async(readers) { m to readFile(m.location) } }.awaitAll() }
            val rows = ArrayList<MediaTagsEntity>()
            for ((m, read) in reads) {
                if (!read.isEmpty) out[m.location] = read
                if (TagCache.cacheable(m.stamp)) rows += MediaTagsEntity(m.location, m.stamp, read.artist, read.album, read.albumArtist)
            }
            try { if (rows.isNotEmpty()) dao.saveMediaTags(rows) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* the cache is an optimisation */ }
            onProgress(HashMap(out))
        }
        // Forget the files that are gone (a pass that was cancelled never gets here, so a partial pass never prunes).
        try {
            val here = media.mapTo(HashSet()) { it.location }
            cached.keys.filter { it !in here }.chunked(500).forEach { dao.deleteMediaTags(it) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { /* ignore */ }
        return out
    }

    /** Blocking. A file that cannot be read has no tags; a failing release never loses what was read. */
    private fun readFile(location: String): MediaTags = MediaTagReader.read(ctx, location)

    private companion object { const val BATCH = 100 }
}

/** Reads the artist / album tags of one file with [MediaMetadataRetriever] (a content:// URI or a path). Blocking; never throws. */
object MediaTagReader {
    fun read(ctx: Context, location: String): MediaTags {
        val r = try { MediaMetadataRetriever() } catch (e: Exception) { return MediaTags() }
        var tags = MediaTags()
        try {
            if (location.startsWith("content://")) r.setDataSource(ctx, Uri.parse(location)) else r.setDataSource(location.removePrefix("file://"))
            tags = MediaTags.of(
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
            )
        } catch (e: Exception) { /* unreadable: no tags */ }
        finally { try { r.release() } catch (e: Exception) { /* the tags are already read */ } }
        return tags
    }
}

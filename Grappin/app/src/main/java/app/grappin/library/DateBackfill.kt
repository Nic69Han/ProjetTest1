package app.grappin.library

import app.grappin.player.DiskMedia
import app.grappin.player.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

/** What the background pass found for one file; [stamp] is "size:modified" of the file when it was read (see TagCache). [precision] 0: read, nothing usable. */
data class StoredDate(val publishedAt: Long, val precision: Int, val stamp: String)

/** A file whose publication date is not known yet: [video] says which tag to read. */
data class DateCandidate(val location: String, val stamp: String, val video: Boolean)

/** Where the dates read from the files are kept (Room's media_dates table; a fake in the tests). */
interface DateStore {
    suspend fun load(): Map<String, StoredDate>
    suspend fun save(rows: Map<String, StoredDate>)
    suspend fun forget(locations: List<String>)
}

/**
 * The dates of the files that came to the library without one (a download made before the dates were kept, a file of the phone): read once from
 * the file, cached by file stamp, in small batches saved as they go, so a pass that is cut (the app closes, the library rescans) loses little and
 * the next one carries on. Never on the main thread; on a modest phone one file at a time with a pause between batches.
 */
class DateBackfillRunner(
    private val store: DateStore,
    /** Blocking: the date a file tells (a tag, a creation time), or null. Never throws. */
    private val read: (location: String, video: Boolean) -> PublishedDate?,
    private val readers: CoroutineDispatcher,
    private val batch: Int = 50,
    private val pauseMs: Long = 0,
    /** How many files are read at once. */
    parallel: Int = 2,
    /**
     * The longest one file may take (0: no limit). A damaged file can block the native reader for good: past this the pass leaves it running, notes the
     * file as "nothing usable" (not read again until it changes) and carries on, so one such file never stalls the dates of the whole library.
     */
    private val timeoutMs: Long = 0,
) {
    private val gate = Semaphore(parallel.coerceAtLeast(1))
    /** The reads that may outlive their wait (see [timeoutMs]) run here, outside the pass. */
    private val detached = CoroutineScope(SupervisorJob())

    /**
     * Resolves [candidates]; [alive] is every file the library still has (the rows of the others are forgotten once the pass is whole).
     * [onProgress] receives everything known so far (a growing map): what the cache knows at once, then after every batch.
     */
    suspend fun resolve(candidates: List<DateCandidate>, alive: Set<String>, onProgress: suspend (Map<String, StoredDate>) -> Unit = {}): Map<String, StoredDate> {
        val stored = try { store.load() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyMap() }
        val out = HashMap<String, StoredDate>(candidates.size)
        val todo = ArrayList<DateCandidate>()
        for (c in candidates) {
            val row = stored[c.location]
            if (row != null && row.stamp == c.stamp) out[c.location] = row else todo += c
        }
        onProgress(HashMap(out))
        for (part in todo.chunked(batch.coerceAtLeast(1))) {
            val reads = coroutineScope { part.map { c -> async { c to gate.withPermit { timedRead(c) } } }.awaitAll() }
            val rows = HashMap<String, StoredDate>(part.size)
            for ((c, date) in reads) rows[c.location] = StoredDate(date?.epochMs ?: 0, date?.precision ?: DatePrecision.NONE, c.stamp)
            try { store.save(rows) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* the cache is an optimisation */ }
            out.putAll(rows)
            onProgress(HashMap(out))
            yield()
            if (pauseMs > 0) delay(pauseMs)
        }
        // Only a whole pass forgets (a cancelled one never gets here): the files that left the library.
        try {
            val gone = stored.keys.filter { it !in alive }
            if (gone.isNotEmpty()) gone.chunked(500).forEach { store.forget(it) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { /* ignore */ }
        return out
    }

    private fun safeRead(c: DateCandidate): PublishedDate? = try { read(c.location, c.video) } catch (e: Exception) { null }

    private suspend fun timedRead(c: DateCandidate): PublishedDate? {
        if (timeoutMs <= 0) return withContext(readers) { safeRead(c) }
        val job = detached.async(readers) { safeRead(c) }
        return try {
            withTimeoutOrNull(timeoutMs) { job.await() }
        } catch (e: CancellationException) { job.cancel(); throw e }
    }
}

/** What the library already knows of a date without opening a file. */
object DateBackfill {
    /** The year MediaStore gives an audio file, or the date a video of the phone was taken. */
    fun free(f: DiskMedia, kind: MediaKind): PublishedDate? = when {
        kind == MediaKind.AUDIO && f.year > 0 -> ReleaseDates.parseCalendar(f.year.toString())
        kind == MediaKind.VIDEO && f.takenMs > 0 -> ReleaseDates.instant(f.takenMs)
        else -> null
    }

    /**
     * The files to read: music and videos with no date from the download and none from the scan ([hasDate] says so), that are there ([stampOf] knows
     * their stamp: a file the scan did not list cannot be read). A video of the phone is dated by when it was taken (or added): nothing to read.
     */
    fun candidates(items: List<app.grappin.player.LibraryItem>, stampOf: (String) -> String?): List<DateCandidate> = items.mapNotNull { i ->
        if (i.publishedPrecision != DatePrecision.NONE || !i.available || i.audiobook) return@mapNotNull null
        if (app.grappin.player.StreamLocations.isStream(i.location)) return@mapNotNull null
        if (i.kind == MediaKind.VIDEO && i.origin == app.grappin.phone.Origin.PHONE) return@mapNotNull null
        val stamp = stampOf(i.location)?.takeIf { app.grappin.player.TagCache.cacheable(it) } ?: return@mapNotNull null
        DateCandidate(i.location, stamp, i.kind == MediaKind.VIDEO)
    }
}

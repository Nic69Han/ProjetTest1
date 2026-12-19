@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package app.grappin.reader

import android.graphics.Bitmap
import app.grappin.data.BookDao
import app.grappin.data.BookStateEntity
import app.grappin.data.BookmarkEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.services.cover
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/** Everything the app remembers about the EPUBs it opened: the position, the bookmarks and the cover shown in the lists. */
class BookRepository(cacheDir: File, private val dao: BookDao, private val openerProvider: () -> BookOpener, private val scope: CoroutineScope) {
    private val coversDir = File(cacheDir, "book_covers")
    private val coverLock = Mutex()

    /** Percent read (1..100) of every book that was started, by file location: what the lists show as "34 %". */
    val percents: StateFlow<Map<String, Int>> = dao.observeStates()
        .map { rows -> rows.mapNotNull { r -> ReadingEstimate.percent(r.progress).takeIf { it > 0 }?.let { r.location to it } }.toMap() }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    suspend fun savedLocator(location: String): Locator? = BookLocators.decode(dao.stateOf(location)?.locator)

    /** The shelf of the file: the user's choice, else the default of its type (EPUB = Books). [fileName] / [mime] describe the file when the location has no usable name. */
    suspend fun shelfOf(location: String, fileName: String? = null, mime: String? = null): Shelf {
        val row = dao.stateOf(location)
        return Shelf.effective(row?.shelf, row?.userOverride == true, Shelf.defaultFor(fileName ?: location.substringBefore('?').substringAfterLast('/'), mime))
    }

    /** Moves the file to [shelf] (kept until [resetShelf]). */
    suspend fun setShelf(location: String, shelf: Shelf, now: Long = System.currentTimeMillis()) = dao.setShelf(location, shelf.name, now)

    /** Back to the default shelf of the file type. */
    suspend fun resetShelf(location: String, fileName: String? = null, mime: String? = null) =
        dao.clearShelf(location, Shelf.defaultFor(fileName ?: location.substringBefore('?').substringAfterLast('/'), mime).name)

    suspend fun save(location: String, locator: Locator, title: String?, now: Long = System.currentTimeMillis()) {
        dao.saveState(location, BookLocators.encode(locator), BookLocators.progressOf(locator), title, now)
    }

    /** Runs [block] on the repository's own scope: it outlives the reader screen (a keep that is under way is not cut when the reader closes). */
    fun scopeLaunch(block: suspend () -> Unit) { scope.launch { runCatching { block() } } }

    /** Saves without waiting, on the repository's own scope: it outlives the reader screen, so the last position is not lost when it closes. */
    fun saveAsync(location: String, locator: Locator, title: String?) {
        scope.launch(Dispatchers.IO) { runCatching { save(location, locator, title) } }
    }

    fun bookmarks(location: String) = dao.observeBookmarks(location)

    suspend fun addBookmark(location: String, locator: Locator, label: String, now: Long = System.currentTimeMillis()) {
        dao.addBookmark(location, BookLocators.encode(locator), label, BookLocators.progressOf(locator), now)
    }

    suspend fun deleteBookmark(id: Long) = dao.deleteBookmark(id)

    /** Forgets a book (position and bookmarks), for example when its file was removed. */
    suspend fun forget(location: String) { dao.deleteState(location); dao.deleteBookmarks(location) }

    /**
     * The cover of the EPUB at [location] as a small JPEG in the cache, extracted from the publication the first time (a book without a
     * cover, or one that cannot be opened (protected, damaged), leaves an empty marker so it is not opened again for nothing). Null when
     * there is none. [stamp] (the file's size) is part of the key: a file that changed is looked at again, and only a known [stamp] makes a failure
     * to open final (a download still in progress has no stable size).
     */
    suspend fun coverFile(location: String, stamp: Long = 0): File? = withContext(Dispatchers.IO) {
        val key = sha1(if (stamp > 0) "$location|$stamp" else location)
        val jpg = File(coversDir, "$key.jpg")
        val none = File(coversDir, "$key.none")
        if (jpg.isFile && jpg.length() > 0) return@withContext jpg
        if (none.isFile) return@withContext null
        coverLock.withLock {
            if (jpg.isFile && jpg.length() > 0) return@withLock jpg
            runCatching {
                coversDir.mkdirs()
                val pub = (openerProvider().open(location) as? BookOpenResult.Ready)?.publication
                    ?: return@runCatching null.also { if (stamp > 0) none.createNewFile() }
                try {
                    val bmp = pub.cover()
                    if (bmp == null) { none.createNewFile(); null }
                    else {
                        val small = scaled(bmp)
                        FileOutputStream(jpg).use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                        jpg
                    }
                } finally { pub.close() }
            }.onFailure { if (stamp > 0) runCatching { none.createNewFile() } }.getOrNull()
        }
    }

    private fun scaled(b: Bitmap): Bitmap {
        if (b.height <= MAX_COVER_HEIGHT) return b
        val w = (b.width.toFloat() * MAX_COVER_HEIGHT / b.height).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(b, w, MAX_COVER_HEIGHT, true)
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object { const val MAX_COVER_HEIGHT = 320 }
}

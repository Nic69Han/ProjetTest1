package app.grappin.tempspace

import java.io.File

/** What the keep flow needs from the library (the real one is the file store and the downloads table; the tests use a fake). */
interface TempLibraryPort {
    /** Copies [src] into the library folder [relDir] under [name]; returns the new location (content:// URI or path). */
    suspend fun saveFile(src: File, relDir: String, name: String, mime: String): String

    /** The location of the book already kept from [sourceUrl] (a finished download of that address), else null: a book is never kept twice. */
    suspend fun keptLocation(sourceUrl: String): String?

    /** Records the kept book as a finished download of [sourceUrl], so that the library, the favourites and the lists know it. */
    suspend fun recordKept(sourceUrl: String, fileName: String, location: String, coverUrl: String?, sizeBytes: Long)

    /** The place in the book and its bookmarks follow the file to its new location. */
    suspend fun moveReadingState(from: String, to: String)
}

sealed interface KeepResult {
    data class Kept(val location: String, val title: String) : KeepResult
    /** The book was already in the library: nothing is copied, the reading state follows. */
    data class Already(val location: String, val title: String) : KeepResult
    data object Missing : KeepResult
    data class Failed(val reason: String) : KeepResult
}

/**
 * "↓ Keep": the temporary copy becomes a book of the library (Books), through the same folder rules and the same download rows as a downloaded book.
 * Never automatic (no reading percentage keeps a book). The favourites re-key by themselves: they follow the address of the finished download.
 */
class TempBookKeeper(private val store: TempBookStore, private val library: TempLibraryPort, private val open: () -> Set<String> = { emptySet() }) {
    suspend fun keep(key: String): KeepResult {
        val book = store.get(key) ?: return KeepResult.Missing
        val src = store.fileOf(key)
        if (!src.isFile) return KeepResult.Missing
        val already = library.keptLocation(book.sourceUrl)
        val oldLocation = src.absolutePath
        return try {
            val location = already ?: library.saveFile(src, "Books", book.fileName, "application/epub+zip")
            if (already == null) library.recordKept(book.sourceUrl, book.fileName, location, book.coverUrl, src.length())
            library.moveReadingState(oldLocation, location)
            store.markKept(key, open = key in open())
            if (already != null) KeepResult.Already(location, book.title) else KeepResult.Kept(location, book.title)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KeepResult.Failed(e.javaClass.simpleName)
        }
    }
}

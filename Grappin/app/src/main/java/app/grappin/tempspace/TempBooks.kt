package app.grappin.tempspace

import android.content.Context
import app.grappin.BuildConfig
import app.grappin.R
import app.grappin.data.BookDao
import app.grappin.data.DownloadDao
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.engine.FailureReason
import app.grappin.engine.FileStore
import app.grappin.engine.SourceAlternates
import app.grappin.explorer.ArchiveFiles
import app.grappin.explorer.BookHosts
import app.grappin.explorer.BookRedirectGuard
import app.grappin.journal.JournalEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What "☁ Read" ends with. */
sealed interface TempFetch {
    /** The copy is there; [evicted] older copies were removed to make room (the "Temporary space full" line). */
    data class Ready(val book: TempBook, val file: File, val evicted: Int) : TempFetch
    /** The book does not fit in the temporary space (even empty) or the phone is too full: nothing was downloaded. */
    data object NoRoom : TempFetch
    data class Failed(val code: String) : TempFetch
}

/**
 * The temporary copies of the books, with the network and the library: "☁ Read" fetches the EPUB (the same addresses and the same failover as a
 * download, but the light text-only edition of Project Gutenberg's hosts first: see [SourceAlternates.forReading]), makes room under the app's limit (oldest first), and hands the file to the reader. "↓ Keep" copies it into
 * Books through the normal file store and download rows, as it is: the kept file is the very edition that was read (a light edition is a valid EPUB,
 * the file name is the same), no second download. Nothing is sent but the book's own address; no account, no cookie.
 */
class TempBooks(
    private val app: Context,
    client: OkHttpClient,
    private val downloads: DownloadDao,
    private val books: BookDao,
    private val fileStore: FileStore,
    /** The limit of the temporary data, in MB (the stream cache choice of the settings). */
    private val limitMb: () -> Int,
    private val keepFreeBytes: () -> Long,
    private val freeBytes: () -> Long,
    private val kick: () -> Unit,
    val store: TempBookStore = TempBookStore(File(app.cacheDir, "temp_books")),
) {
    private val http = client.newBuilder().addNetworkInterceptor(BookRedirectGuard()).followRedirects(true).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()

    private val open: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** The copy being written now (its ".part" file): never removed by a sweep or a clear while it is written. */
    private val fetching: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** One copy is written at a time: two taps on "Read" never write the same file, and the room made for one is not taken by another. */
    private val fetchLock = kotlinx.coroutines.sync.Mutex()

    /** The copies open in the reader right now, and the one being written: never removed. */
    fun openKeys(): Set<String> = open.toSet() + fetching
    fun opened(key: String) { open += key; store.touch(key) }
    fun closed(key: String) { open -= key }

    val limitBytes: Long get() = TempCachePolicy.limitBytes(limitMb())

    val keeper = TempBookKeeper(store, Port(), ::openKeys)

    /**
     * The temporary copy of a book, fetched when it is not there yet. [urls] are the addresses the file can come from (tried in order); [ref] identifies the
     * book (the key of its copy); only addresses of the book hosts are ever fetched.
     */
    suspend fun fetch(ref: String, title: String, authors: List<String>, coverUrl: String?, urls: List<String>, fileName: String): TempFetch = withContext(Dispatchers.IO) {
        val key = store.keyOf(ref)
        fetchLock.withLock {
            fetching += key
            try { fetchLocked(key, ref, title, authors, coverUrl, urls, fileName) } finally { fetching -= key }
        }
    }

    private fun fetchLocked(key: String, ref: String, title: String, authors: List<String>, coverUrl: String?, urls: List<String>, fileName: String): TempFetch = run {
        store.get(key)?.let { b -> store.touch(key); return@run TempFetch.Ready(b, store.fileOf(key), 0) }
        // Reading starts at once: the lighter (text-only) edition of each host comes before the full one, the images are not needed to read.
        val candidates = urls.flatMap { SourceAlternates.forReading(it) }.distinct().filter(BookHosts::isEpubUrl)
        if (candidates.isEmpty()) return@run TempFetch.Failed("NO_SOURCE")
        var last: Throwable? = null
        for (u in candidates) {
            try {
                return@run download(key, ref, title, authors, coverUrl, u, fileName)
            } catch (e: NoRoom) {
                return@run TempFetch.NoRoom
            } catch (e: Exception) {
                last = e
                store.partOf(key).delete()
            }
        }
        val code = last?.let { FailureReason.code(it) } ?: "ERROR"
        runCatching { JournalEvents.tempCopyFailed(candidates.first(), code) }
        TempFetch.Failed(code)
    }

    private class NoRoom : IOException("no room")

    private fun download(key: String, ref: String, title: String, authors: List<String>, cover: String?, url: String, fileName: String): TempFetch {
        val req = Request.Builder().url(url).header("User-Agent", "Grappin/" + BuildConfig.VERSION_NAME).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("empty")
            val len = body.contentLength()
            if (len > ArchiveFiles.MAX_BYTES) throw IOException("too big")
            val need = if (len > 0) len else UNKNOWN_SIZE
            val plan = store.makeRoom(need, limitBytes, open.toSet(), freeBytes(), keepFreeBytes())
            if (!plan.fits) throw NoRoom()
            val part = store.partOf(key)
            part.parentFile?.mkdirs()
            var written = 0L
            body.byteStream().use { input -> part.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    written += n
                    if (written > ArchiveFiles.MAX_BYTES) throw IOException("too big")
                    out.write(buf, 0, n)
                }
            } }
            // An EPUB is a zip: anything else (an error page) is not a book.
            val magic = part.inputStream().use { s -> ByteArray(2).also { s.read(it) } }
            if (written < 100 || magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) throw IOException("not an EPUB")
            val dest = store.fileOf(key)
            dest.delete()
            if (!part.renameTo(dest)) throw IOException("rename")
            val book = TempBook(key, fileName, title, authors, cover, url, ref, written, System.currentTimeMillis())
            store.put(book)
            return TempFetch.Ready(book, dest, plan.evict.size)
        }
    }

    /** The library side of "Keep": the same stores a downloaded book goes through. */
    private inner class Port : TempLibraryPort {
        override suspend fun saveFile(src: File, relDir: String, name: String, mime: String): String =
            withContext(Dispatchers.IO) { fileStore.save(src, relDir, name, mime) }

        override suspend fun keptLocation(sourceUrl: String): String? = withContext(Dispatchers.IO) {
            // The same book downloaded earlier from its other address (the official mirror or the catalogue's own) is the same book.
            // Any edition counts: a full edition kept earlier is the same book as the light one read now (and the other way round).
            val urls = SourceAlternates.editions(sourceUrl).toSet()
            downloads.getAll().firstOrNull { it.url in urls && it.status == DownloadStatus.COMPLETED && it.removedAt == null && !it.savedUri.isNullOrBlank() && fileStore.exists(it.savedUri!!) }?.savedUri
        }

        override suspend fun recordKept(sourceUrl: String, fileName: String, location: String, coverUrl: String?, sizeBytes: Long) {
            withContext(Dispatchers.IO) {
                val pkg = app.getString(R.string.disc_books)
                downloads.insertPackages(listOf(PackageEntity(pkg, position = downloads.maxPackagePosition() + 1)))
                downloads.insertAll(
                    listOf(
                        DownloadEntity(
                            packageName = pkg, url = sourceUrl, fileName = fileName, mimeType = "application/epub+zip", kind = DownloadKind.FILE, thumbnailUrl = coverUrl,
                            status = DownloadStatus.COMPLETED, savedUri = location, totalBytes = sizeBytes, downloadedBytes = sizeBytes, completedAt = System.currentTimeMillis(),
                            position = downloads.maxPosition() + 1,
                        ),
                    ),
                )
                kick()
            }
        }

        override suspend fun moveReadingState(from: String, to: String) {
            withContext(Dispatchers.IO) {
                val s = books.stateOf(from)
                if (s?.locator != null) books.saveState(to, s.locator, s.progress, s.title, System.currentTimeMillis())
                val marks = books.observeBookmarks(from).first()
                for (m in marks) books.addBookmark(to, m.locator, m.label, m.progress, m.createdAt)
                books.deleteState(from); books.deleteBookmarks(from)
            }
        }
    }

    companion object {
        /** A book whose size the server does not say: room for this much is made first. */
        const val UNKNOWN_SIZE = 40L * 1024 * 1024
    }
}

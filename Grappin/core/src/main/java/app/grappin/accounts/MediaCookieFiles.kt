package app.grappin.accounts

import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Temporary Netscape cookies files for the media engine: one per run, in a private folder that is not backed up, readable by the owner
 * only (set before anything is written), deleted right after the run and swept later (startup, lock). The file knows nothing of where the
 * cookies come from: [MediaCookieFiles] feeds it from the accounts' store, other callers from cookies of their own.
 */
class CookieTempFiles(private val dir: File) {
    private val counter = AtomicLong()

    /** A new file holding [cookies], or null when there are none. The caller deletes it ([delete]) after the run. */
    fun write(cookies: List<StoredCookie>): File? {
        if (cookies.isEmpty()) return null
        dir.mkdirs()
        val f = File(dir, "c${System.nanoTime()}-${counter.incrementAndGet()}.txt")
        // Owner only, before any cookie is in it (the folder is already private to the app).
        f.createNewFile()
        f.setReadable(false, false); f.setReadable(true, true)
        f.setWritable(false, false); f.setWritable(true, true)
        f.setExecutable(false, false)
        try {
            f.writeText(NetscapeCookies.serialize(cookies))
        } catch (e: Exception) {
            f.delete()
            throw e
        }
        return f
    }

    fun delete(f: File?) { if (f != null) runCatching { f.delete() } }

    /** Deletes the leftover files older than [olderThanMs] (0 = all of them: at startup no run is in progress). Returns the number deleted. */
    fun sweep(olderThanMs: Long, now: Long = System.currentTimeMillis()): Int =
        dir.listFiles().orEmpty().count { it.isFile && now - it.lastModified() >= olderThanMs && it.delete() }
}

/** The accounts' cookies for one run of the media engine: only the cookies of the site of the URL. */
class MediaCookieFiles(dir: File, private val store: CookieStore) {
    private val files = CookieTempFiles(dir)

    /** A cookies file for [url], or null when no account is stored for its site. The caller deletes it ([delete]) after the run. */
    fun create(url: String): File? {
        val host = Sites.hostOf(url) ?: return null
        return files.write(store.cookiesForSite(host))
    }

    fun delete(f: File?) = files.delete(f)

    fun sweep(olderThanMs: Long, now: Long = System.currentTimeMillis()): Int = files.sweep(olderThanMs, now)
}

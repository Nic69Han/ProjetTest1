package app.grappin.accounts

import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Temporary Netscape cookies files for the media engine: one per run, only the cookies of the site of the URL, in a
 * private folder that is not backed up, deleted right after the run (and swept at startup, see the housekeeper).
 */
class MediaCookieFiles(private val dir: File, private val store: CookieStore) {
    private val counter = AtomicLong()

    /** A cookies file for [url], or null when no account is stored for its site. The caller deletes it ([delete]) after the run. */
    fun create(url: String): File? {
        val host = Sites.hostOf(url) ?: return null
        val cookies = store.cookiesForSite(host)
        if (cookies.isEmpty()) return null
        dir.mkdirs()
        val f = File(dir, "c${System.nanoTime()}-${counter.incrementAndGet()}.txt")
        f.writeText(NetscapeCookies.serialize(cookies))
        // Owner only (the folder is already private to the app).
        f.setReadable(false, false); f.setReadable(true, true)
        f.setWritable(false, false); f.setWritable(true, true)
        return f
    }

    fun delete(f: File?) { if (f != null) runCatching { f.delete() } }

    /** Deletes the leftover files older than [olderThanMs] (0 = all of them: at startup no run is in progress). Returns the number deleted. */
    fun sweep(olderThanMs: Long, now: Long = System.currentTimeMillis()): Int =
        dir.listFiles().orEmpty().count { it.isFile && now - it.lastModified() >= olderThanMs && it.delete() }
}

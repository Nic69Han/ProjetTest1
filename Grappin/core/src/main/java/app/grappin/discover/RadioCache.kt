package app.grappin.discover

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Small answers of the directory kept on the disk (the list of mirrors, countries, languages, tags, covers): one file each, written whole. Off the main thread. */
class RadioCache(private val dir: File) {
    suspend fun read(name: String, clock: () -> Long = System::currentTimeMillis): CachedText? = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(dir, name)
            if (f.isFile && f.length() in 1..MAX_BYTES) CachedText(f.readText(), (clock() - f.lastModified()).coerceAtLeast(0)) else null
        }.getOrNull()
    }

    suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) {
        runCatching {
            if (text.length > MAX_BYTES) return@runCatching
            dir.mkdirs()
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(text)
            val f = File(dir, name)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
        Unit
    }

    companion object {
        const val DAY_MS = RadioCacheTimes.DAY_MS
        const val WEEK_MS = RadioCacheTimes.WEEK_MS
        const val MAX_BYTES = 2L * 1024 * 1024
    }
}

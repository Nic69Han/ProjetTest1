package app.grappin.tempspace

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * The temporary copies of the books on disk: the files and a small index (what each one is, how big, when it was last opened). Lives in the app's
 * private cache area, so that Android itself may also clear it; a file that is gone is simply dropped from the index. One lock, no network, no
 * main thread (the callers use it from IO).
 */
class TempBookStore(private val dir: File, private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private val indexFile get() = File(dir, INDEX)

    fun keyOf(ref: String): String = MessageDigest.getInstance("SHA-1").digest(ref.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

    fun fileOf(key: String): File = File(dir, "$key.epub")

    /** A file path of this store (the reader gets paths): the key it belongs to, else null. */
    fun keyOfPath(path: String): String? {
        val f = File(path)
        if (f.parentFile?.let { it.canonicalPath == dir.canonicalPath } != true || !f.name.endsWith(".epub")) return null
        return f.name.removeSuffix(".epub")
    }

    /** The partial file a copy is written to before it is renamed. */
    fun partOf(key: String): File = File(dir, "$key.part")

    fun list(): List<TempBook> = synchronized(lock) { read().filter { fileOf(it.key).isFile } }

    fun get(key: String): TempBook? = list().firstOrNull { it.key == key }

    fun usedBytes(): Long = TempCachePolicy.used(list())

    /** Adds a finished copy (its file is in place) or replaces the one of the same key. */
    fun put(book: TempBook) = synchronized(lock) {
        write(read().filter { it.key != book.key } + book)
    }

    /** The copy was opened now: it becomes the newest. */
    fun touch(key: String) = synchronized(lock) {
        write(read().map { if (it.key == key) it.copy(lastUsedMs = now()) else it })
    }

    /** The copy was kept in the library: it no longer counts as temporary; it is deleted when it is not open (else at the next [sweep]). */
    fun markKept(key: String, open: Boolean) = synchronized(lock) {
        if (open) write(read().map { if (it.key == key) it.copy(kept = true) else it })
        else { write(read().filter { it.key != key }); fileOf(key).delete() }
    }

    /** Removes a copy (the "Delete" of the temporary space). Returns whether a file was removed. */
    fun remove(key: String): Boolean = synchronized(lock) {
        write(read().filter { it.key != key })
        fileOf(key).let { it.isFile && it.delete() }
    }

    /**
     * Makes room for a copy of [incoming] bytes: removes the oldest copies the policy says (never one in [open]) and answers the plan. When the copy
     * cannot fit even then, nothing more is removed than what was needed to try.
     */
    fun makeRoom(incoming: Long, limit: Long, open: Set<String>, free: Long = Long.MAX_VALUE, keepFree: Long = 0): RoomPlan = synchronized(lock) {
        val entries = read().filter { fileOf(it.key).isFile }
        val plan = TempCachePolicy.plan(entries, limit, incoming, open, free, keepFree)
        if (plan.fits) {
            for (k in plan.evict) fileOf(k).delete()
            write(entries.filter { it.key !in plan.evict })
        }
        plan
    }

    /**
     * Housekeeping: the files nobody knows (a download that was cut) and the kept copies that are no longer open go, never one in [open]. Returns how
     * many files were removed.
     */
    fun sweep(open: Set<String>): Int = synchronized(lock) {
        var n = 0
        val entries = read()
        val keep = entries.filter { !(it.kept && it.key !in open) && fileOf(it.key).isFile }
        for (e in entries) if (e !in keep && fileOf(e.key).delete()) n++
        write(keep)
        val known = keep.map { it.key }.toSet()
        dir.listFiles()?.forEach { f ->
            val k = f.name.substringBeforeLast('.')
            if (f.name == INDEX) return@forEach
            if (k !in known && k !in open && f.delete()) n++
        }
        n
    }

    /** Everything temporary goes, except what is open ("Clear temporary copies"). Returns the bytes freed. */
    fun clear(open: Set<String>): Long = synchronized(lock) {
        val entries = read()
        var freed = 0L
        for (e in entries) if (e.key !in open && !e.kept) { freed += fileOf(e.key).length(); fileOf(e.key).delete() }
        write(entries.filter { it.key in open || it.kept })
        dir.listFiles()?.forEach { f -> val k = f.name.substringBeforeLast('.'); if (f.name != INDEX && k !in open && !entries.any { it.key == k }) f.delete() }
        freed
    }

    private fun read(): List<TempBook> = try {
        val a = JSONArray(indexFile.takeIf { it.isFile }?.readText() ?: "[]")
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val key = o.optString("key").takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' } } ?: return@mapNotNull null
            TempBook(
                key, o.optString("fileName"), o.optString("title"), o.optJSONArray("authors")?.let { au -> (0 until au.length()).map { au.optString(it) } }.orEmpty(),
                o.optString("coverUrl").ifEmpty { null }, o.optString("sourceUrl"), o.optString("ref"), o.optLong("size"), o.optLong("lastUsed"), o.optBoolean("kept"),
            )
        }
    } catch (e: Exception) { emptyList() }

    private fun write(list: List<TempBook>) {
        dir.mkdirs()
        val a = JSONArray()
        for (b in list) a.put(
            JSONObject().put("key", b.key).put("fileName", b.fileName).put("title", b.title).put("authors", JSONArray(b.authors)).put("coverUrl", b.coverUrl ?: "")
                .put("sourceUrl", b.sourceUrl).put("ref", b.ref).put("size", b.sizeBytes).put("lastUsed", b.lastUsedMs).put("kept", b.kept),
        )
        val tmp = File(dir, "$INDEX.tmp")
        tmp.writeText(a.toString())
        if (!tmp.renameTo(indexFile)) { indexFile.delete(); tmp.renameTo(indexFile) }
    }

    private companion object { const val INDEX = "index.json" }
}

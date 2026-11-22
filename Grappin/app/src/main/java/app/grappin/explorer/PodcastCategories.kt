package app.grappin.explorer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Where the directory's category tree (one copy per language of the names) and the covers found for the tiles are kept on the phone. */
interface PodcastTreeStore {
    fun load(key: String): PodcastTreeSnapshot?
    fun save(key: String, s: PodcastTreeSnapshot)
}

/** [tree]: the categories as read; [fetchedAt]: epoch millis. */
data class PodcastTreeSnapshot(val tree: PodcastTree, val fetchedAt: Long)

object PodcastTreeCodec {
    fun toJson(s: PodcastTreeSnapshot): String = JSONObject().put("at", s.fetchedAt).put(
        "nodes", JSONArray().apply { s.tree.nodes.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("parent", it.parentId ?: JSONObject.NULL)) } },
    ).toString()

    fun fromJson(text: String): PodcastTreeSnapshot? = try {
        val o = JSONObject(text)
        val a = o.optJSONArray("nodes") ?: JSONArray()
        val nodes = (0 until a.length()).mapNotNull { i ->
            val n = a.optJSONObject(i) ?: return@mapNotNull null
            val id = n.optInt("id", -1).takeIf { it >= 0 } ?: return@mapNotNull null
            PodcastCategory(id, n.optString("name").ifEmpty { return@mapNotNull null }, if (n.isNull("parent")) null else n.optInt("parent"))
        }
        PodcastTreeSnapshot(PodcastTree(nodes), o.optLong("at"))
    } catch (e: Exception) { null }
}

/** One JSON file per key, written to a temporary file and renamed (a crash never leaves half a file). */
class FilePodcastTreeStore(private val dir: File) : PodcastTreeStore {
    private fun file(key: String) = File(dir, "podcast_genres_${key.filter { it.isLetterOrDigit() }.ifEmpty { "en" }}.json")

    override fun load(key: String): PodcastTreeSnapshot? = runCatching { file(key).takeIf { it.isFile }?.readText()?.let(PodcastTreeCodec::fromJson) }.getOrNull()

    override fun save(key: String, s: PodcastTreeSnapshot) {
        runCatching { writeAtomic(file(key), PodcastTreeCodec.toJson(s)) }
    }
}

internal fun writeAtomic(file: File, text: String) {
    file.parentFile?.mkdirs()
    val tmp = File(file.path + ".tmp")
    tmp.writeText(text)
    if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
}

/**
 * The directory's categories. The tree is kept on the phone for a week, one copy per language of the names; a copy of the ids and the English names
 * is bundled in the app, so that the grid is there offline and at the first launch. Names the directory gives in the person's language replace the
 * English ones; a category it does not name keeps its English name.
 */
class PodcastCategoryRepository(
    private val http: ExplorerHttp,
    private val store: PodcastTreeStore,
    private val bundled: suspend () -> PodcastTree,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private fun keyOf(cc: String?) = cc?.lowercase() ?: "en"

    /** The tree from what is on the phone (instant): the bundled one with the saved names of the language laid over it. */
    suspend fun cached(cc: String?): PodcastTree = withContext(Dispatchers.IO) {
        val base = bundled()
        val saved = store.load(keyOf(cc))?.tree
        if (saved == null || saved.nodes.isEmpty()) base else base.renamed(saved.nodes.associate { it.id to it.name })
    }

    /** The tree after reading what is missing: a fresh copy is used as is, else the directory is asked once. Never throws a network error: the cached tree comes back. */
    suspend fun refresh(cc: String?, force: Boolean = false): PodcastTree {
        val saved = withContext(Dispatchers.IO) { store.load(keyOf(cc)) }
        if (!force && saved != null && now() - saved.fetchedAt in 0 until MAX_AGE_MS) return cached(cc)
        val fetched = try {
            withContext(Dispatchers.Default) { ApplePodcastParser.categories(http.getText(PodcastUrls.genres(cc))) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { PodcastTree.EMPTY }
        // Nothing learnt (offline): the old copy stays as it is, so that its age keeps counting.
        if (fetched.nodes.isNotEmpty()) withContext(Dispatchers.IO) { store.save(keyOf(cc), PodcastTreeSnapshot(fetched, now())) }
        return cached(cc)
    }

    companion object { const val MAX_AGE_MS = 7L * 24 * 3600 * 1000 }
}

/** The cover found for each category tile, by "<storefront>:<id>"; [fetchedAt] is when they were last refreshed. */
data class PodcastCoverSnapshot(val covers: Map<String, String>, val fetchedAt: Long)

interface PodcastCoverStore {
    fun load(): PodcastCoverSnapshot?
    fun save(s: PodcastCoverSnapshot)
}

class FilePodcastCoverStore(private val file: File) : PodcastCoverStore {
    override fun load(): PodcastCoverSnapshot? = runCatching {
        file.takeIf { it.isFile }?.readText()?.let { t ->
            val o = JSONObject(t)
            val c = o.optJSONObject("covers")
            PodcastCoverSnapshot(c?.keys()?.asSequence()?.mapNotNull { k -> c.optString(k).takeIf { it.isNotEmpty() }?.let { k to it } }?.toMap().orEmpty(), o.optLong("at"))
        }
    }.getOrNull()

    override fun save(s: PodcastCoverSnapshot) {
        runCatching { writeAtomic(file, JSONObject().put("at", s.fetchedAt).put("covers", JSONObject().apply { s.covers.forEach { (k, v) -> put(k, v) } }).toString()) }
    }
}

/**
 * The cover of each category tile: the cover of the top show of the category in a country, looked up lazily (one request per tile, a few at a time),
 * kept on the phone for a week. A tile whose cover is not known (offline, an empty category) stays a colour tile with its name.
 */
class PodcastCategoryCovers(
    private val http: ExplorerHttp,
    private val apple: RequestThrottle,
    private val store: PodcastCoverStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private fun key(country: String, id: Int) = "${country.uppercase()}:$id"

    /** The covers on the phone for [country], by category id (stale ones too: a stale cover is better than a colour while the new one is found). */
    suspend fun cached(country: String): Map<Int, String> = withContext(Dispatchers.IO) {
        val prefix = country.uppercase() + ":"
        store.load()?.covers.orEmpty().mapNotNull { (k, v) -> if (k.startsWith(prefix)) k.removePrefix(prefix).toIntOrNull()?.let { it to v } else null }.toMap()
    }

    /**
     * Finds the covers of [ids] that are missing (or all of them when the saved copy is older than a week), [concurrency] at a time; [onCover] gets each
     * one as it is found. A request that fails leaves its tile as it is; the next visit asks again. Saved when done.
     */
    suspend fun refresh(country: String, ids: List<Int>, concurrency: Int, onCover: (Int, String) -> Unit) {
        val saved = withContext(Dispatchers.IO) { store.load() }
        val stale = saved == null || now() - saved.fetchedAt !in 0 until MAX_AGE_MS
        val covers = HashMap(saved?.covers.orEmpty())
        val wanted = ids.filter { stale || key(country, it) !in covers }
        if (wanted.isEmpty()) return
        val gate = Semaphore(concurrency.coerceAtLeast(1))
        val found = java.util.concurrent.ConcurrentHashMap<String, String>()
        coroutineScope {
            wanted.map { id ->
                async {
                    gate.withPermit {
                        try {
                            val url = apple.run { withContext(Dispatchers.Default) { ApplePodcastParser.firstCover(http.getText(PodcastUrls.top(country, id, 1))) } }
                            if (url != null) { found[key(country, id)] = url; onCover(id, url) }
                        } catch (e: CancellationException) { throw e } catch (e: IOException) { /* the tile stays a colour tile */ }
                    }
                }
            }.forEach { it.await() }
        }
        if (found.isNotEmpty()) {
            covers.putAll(found)
            // A saved copy older than a week is replaced as a whole only when something was found, so that its age keeps counting while offline.
            withContext(Dispatchers.IO) { store.save(PodcastCoverSnapshot(covers, now())) }
        }
    }

    companion object { const val MAX_AGE_MS = 7L * 24 * 3600 * 1000 }
}

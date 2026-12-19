package app.grappin.explorer

import app.grappin.discover.RadioStation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Where the genre list and the covers found for the sub-genres are kept on the phone. */
interface GenreStore {
    fun load(): GenreSnapshot?
    fun save(s: GenreSnapshot)
}

/** [deezer]: Deezer's list as read; [subCovers]: the cover of each sub-genre (key -> address); [fetchedAt]: epoch millis. */
data class GenreSnapshot(val deezer: List<DeezerGenre>, val subCovers: Map<String, String>, val fetchedAt: Long)

object GenreSnapshotCodec {
    fun toJson(s: GenreSnapshot): String = JSONObject()
        .put("at", s.fetchedAt)
        .put("deezer", JSONArray().apply { s.deezer.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("pic", it.pictureMedium)) } })
        .put("subs", JSONObject().apply { s.subCovers.forEach { (k, v) -> put(k, v) } })
        .toString()

    fun fromJson(text: String): GenreSnapshot? = try {
        val o = JSONObject(text)
        val a = o.optJSONArray("deezer") ?: JSONArray()
        val deezer = (0 until a.length()).mapNotNull { i ->
            val g = a.optJSONObject(i) ?: return@mapNotNull null
            DeezerGenre(g.optLong("id", -1).takeIf { it >= 0 } ?: return@mapNotNull null, g.optString("name").ifEmpty { return@mapNotNull null }, g.optString("pic").ifEmpty { null })
        }
        val subs = o.optJSONObject("subs")?.let { j -> j.keys().asSequence().mapNotNull { k -> j.optString(k).takeIf { it.isNotEmpty() }?.let { k to it } }.toMap() }.orEmpty()
        GenreSnapshot(deezer, subs, o.optLong("at"))
    } catch (e: Exception) { null }
}

class FileGenreStore(private val file: File) : GenreStore {
    override fun load(): GenreSnapshot? = runCatching { file.takeIf { it.isFile }?.readText()?.let(GenreSnapshotCodec::fromJson) }.getOrNull()

    override fun save(s: GenreSnapshot) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(GenreSnapshotCodec.toJson(s))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }
}

/**
 * The tiles of "Tous les genres". The list and the covers are kept on the phone for a week; the grid is never empty: before the first
 * answer (or offline, first launch) the sub-genres show as colour tiles, and a cover that is missing stays a colour tile with the name.
 */
class GenreRepository(
    private val deezer: DeezerExplorerSource,
    private val store: GenreStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The grid from what is on the phone (instant), or just the colour tiles when nothing is. */
    suspend fun cached(): List<Genre> = withContext(Dispatchers.IO) {
        val s = store.load()
        GenreCatalog.build(s?.deezer.orEmpty(), s?.subCovers.orEmpty())
    }

    /**
     * The grid after reading what is missing: a fresh copy is used as is; else Deezer's list and the covers of the sub-genres still without one
     * are asked (each request on its own: one failing leaves that tile a colour tile). Never throws a network error: the cached grid comes back.
     */
    suspend fun refresh(force: Boolean = false): List<Genre> {
        val saved = withContext(Dispatchers.IO) { store.load() }
        val fresh = saved != null && now() - saved.fetchedAt in 0 until MAX_AGE_MS
        val complete = saved != null && GenreCatalog.SUB_GENRES.all { (k, _, _) -> saved.subCovers.containsKey(k) }
        // A cover still missing is looked for again after a day, not at each launch.
        val recent = saved != null && now() - saved.fetchedAt in 0 until RETRY_MS
        if (fresh && (complete || recent) && !force) return GenreCatalog.build(saved!!.deezer, saved.subCovers)
        var learnt = false
        val list = try { deezer.genres().also { learnt = true } } catch (e: IOException) { saved?.deezer.orEmpty() }
        val covers = HashMap(saved?.subCovers.orEmpty())
        coroutineScope {
            GenreCatalog.SUB_GENRES.filter { (k, _, _) -> k !in covers }.map { (k, name, _) ->
                k to async { try { deezer.firstPlaylistCover(name) } catch (e: IOException) { null } }
            }.forEach { (k, job) -> job.await()?.let { covers[k] = it; learnt = true } }
        }
        // Nothing learnt (offline): the old copy stays as it is, so that its age keeps counting.
        if (learnt) withContext(Dispatchers.IO) { store.save(GenreSnapshot(list, covers, now())) }
        return GenreCatalog.build(list, covers)
    }

    companion object {
        const val MAX_AGE_MS = 7L * 24 * 3600 * 1000
        const val RETRY_MS = 24L * 3600 * 1000
    }
}

/** What a genre page shows; each part loads on its own and may be missing. */
data class GenrePage(
    val playlists: List<ExplorerResult> = emptyList(),
    val sets: List<ExplorerResult> = emptyList(),
    val tracks: List<ExplorerResult> = emptyList(),
    val radios: List<RadioStation> = emptyList(),
)

/** The filter chips of a genre page. */
enum class GenreFilter { ALL, PLAYLISTS, SETS, TRACKS, RADIOS }

object GenrePages {
    /** The searches of a genre page: Deezer playlists by name, sets and mixes by words, tracks by the name alone. */
    fun setQueries(g: Genre): List<String> = listOf("${g.englishName} mix", "${g.englishName} set")

    /**
     * The sets and mixes: what YouTube and SoundCloud find for the two queries, long ones only (a set is not a 3-minute title), mixed turn by turn.
     * A result without a length (a SoundCloud set) is kept.
     */
    fun sets(perSource: Map<ExplorerSource, List<ExplorerResult>>): List<ExplorerResult> =
        ExplorerMixer.mix(perSource.mapValues { (_, l) -> l.filter { (it.durationSec ?: LONG_SEC) >= MIN_SET_SEC } })

    const val MIN_SET_SEC = 20L * 60
    private const val LONG_SEC = 3600L
}

/**
 * Fills a genre page. Every part (playlists, sets and mixes, titles, radios) loads on its own: a part that fails stays empty and the others
 * show. [onPart] gets the page after each part arrives.
 */
class GenreLoader(
    private val deezer: DeezerExplorerSource,
    private val extractors: List<ExplorerSourceClient>,
    private val radios: suspend (tag: String) -> List<RadioStation>,
) {
    suspend fun load(g: Genre, onPart: (GenrePage) -> Unit) {
        val lock = Any()
        var page = GenrePage()
        fun update(f: (GenrePage) -> GenrePage) { val p = synchronized(lock) { page = f(page); page }; onPart(p) }
        coroutineScope {
            val jobs = listOf(
                // Distinct by address: the page's lists are keyed by it (two equal keys would crash the list).
                async { attempt { deezer.playlists(g.englishName, 12) }?.let { l -> update { it.copy(playlists = l.distinctBy { r -> r.url }) } } },
                async {
                    val per = HashMap<ExplorerSource, List<ExplorerResult>>()
                    for (q in GenrePages.setQueries(g)) for (s in extractors) {
                        val r = attempt { s.search(q, setOf(ResultType.VIDEO, ResultType.TRACK)) } ?: continue
                        per[s.source] = per[s.source].orEmpty() + r
                    }
                    if (per.isNotEmpty()) update { it.copy(sets = GenrePages.sets(per)) }
                },
                async {
                    val per = HashMap<ExplorerSource, List<ExplorerResult>>()
                    attempt { deezer.search(g.englishName, setOf(ResultType.TRACK)) }?.let { per[ExplorerSource.DEEZER] = it }
                    for (s in extractors.filter { it.source == ExplorerSource.SOUNDCLOUD }) attempt { s.search(g.englishName, setOf(ResultType.TRACK)) }?.let { per[s.source] = it }
                    if (per.isNotEmpty()) update { it.copy(tracks = ExplorerMixer.mix(per.mapValues { (_, l) -> l.filter { r -> (r.durationSec ?: 0) < GenrePages.MIN_SET_SEC } })) }
                },
                async { attempt { radios(g.tag) }?.let { l -> update { it.copy(radios = l.distinctBy { s -> s.id }.take(RADIO_LIMIT)) } } },
            )
            jobs.forEach { it.await() }
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    companion object { const val RADIO_LIMIT = 8 }
}

package app.grappin.adult

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A video kept inside the section: where it came from, what the row shows, and its file in the private folder. */
data class KeptVideo(val video: AdultVideo, val fileName: String, val bytes: Long, val keptAt: Long)

/**
 * Everything the section keeps on the phone, in one private folder of the app ([root]/gate, a neutral name, under the app's internal storage: no other
 * app, no gallery, no file manager and no media scan reaches it, and it goes with the uninstall). It holds the videos, a small index
 * (kept videos and favourites) and a `.nomedia`. Nothing of it is in the downloads table, the library, the favourites, the history or
 * any other store of the app: that is what keeps it out of every list. Written only by this class.
 */
class AdultStore(root: File) {
    val dir: File = File(root, DIR)
    private val index = File(dir, "idx.json")
    private val _kept = MutableStateFlow<List<KeptVideo>>(emptyList())
    private val _favorites = MutableStateFlow<List<AdultVideo>>(emptyList())
    val kept: StateFlow<List<KeptVideo>> = _kept.asStateFlow()
    val favorites: StateFlow<List<AdultVideo>> = _favorites.asStateFlow()
    private var loaded = false

    /** Working folder of a run in progress (inside the private folder, so a half-written file is never public either). */
    fun tmpDir(): File = File(dir, "tmp").apply { mkdirs() }

    fun fileOf(k: KeptVideo): File = File(dir, k.fileName)

    @Synchronized fun load() {
        if (loaded) return
        loaded = true
        dir.mkdirs()
        File(dir, ".nomedia").let { if (!it.exists()) runCatching { it.createNewFile() } }
        // A run that was cut off by the end of the process leaves its working folder: it goes now.
        File(dir, "tmp").deleteRecursively()
        val read = if (!index.exists()) true else runCatching {
            val o = JSONObject(index.readText())
            _kept.value = o.optJSONArray("kept").objects().mapNotNull { j ->
                val v = videoOf(j.optJSONObject("v") ?: return@mapNotNull null) ?: return@mapNotNull null
                val name = j.optString("file").takeIf { it.isNotEmpty() && '/' !in it } ?: return@mapNotNull null
                if (!File(dir, name).isFile) null else KeptVideo(v, name, j.optLong("bytes"), j.optLong("at"))
            }
            _favorites.value = o.optJSONArray("fav").objects().mapNotNull { videoOf(it) }
        }.isSuccess
        // A video whose run was cut off between its move into the folder and its entry in the index: no list can ever show it, so it goes
        // (only when the index was read: an unreadable one never costs the kept files).
        if (read) {
            val listed = _kept.value.mapTo(HashSet()) { it.fileName }
            dir.listFiles()?.filter { it.isFile && it.name !in listed && it.name !in OWN_FILES }?.forEach { it.delete() }
        }
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun videoOf(j: JSONObject): AdultVideo? {
        val page = j.optString("u").ifEmpty { return null }
        return AdultVideo(
            AdultSite.ofCode(j.optString("s").ifEmpty { null }), j.optString("i").ifEmpty { return null }, j.optString("t"), j.optString("c"),
            j.optInt("d"), j.optString("m").ifEmpty { null }, page,
        )
    }

    private fun jsonOf(v: AdultVideo) = JSONObject().put("s", v.site?.code ?: "").put("i", v.id).put("t", v.title).put("c", v.channel)
        .put("d", v.durationSec).put("m", v.thumbnailUrl ?: "").put("u", v.pageUrl)

    @Synchronized private fun save() {
        dir.mkdirs()
        val o = JSONObject()
            .put("kept", JSONArray(_kept.value.map { JSONObject().put("v", jsonOf(it.video)).put("file", it.fileName).put("bytes", it.bytes).put("at", it.keptAt) }))
            .put("fav", JSONArray(_favorites.value.map(::jsonOf)))
        val tmp = File(dir, "idx.tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(index)) { index.delete(); tmp.renameTo(index) }
    }

    fun isKept(key: String): Boolean = _kept.value.any { it.video.key == key }
    fun keptOf(key: String): KeptVideo? = _kept.value.firstOrNull { it.video.key == key }
    fun isFavorite(key: String): Boolean = _favorites.value.any { it.key == key }

    @Synchronized fun add(v: AdultVideo, fileName: String, bytes: Long, now: Long = System.currentTimeMillis()) {
        _kept.value = _kept.value.filter { it.video.key != v.key } + KeptVideo(v, fileName, bytes, now)
        save()
    }

    @Synchronized fun remove(key: String) {
        val k = keptOf(key) ?: return
        File(dir, k.fileName).delete()
        _kept.value = _kept.value.filter { it.video.key != key }
        save()
    }

    @Synchronized fun toggleFavorite(v: AdultVideo) {
        _favorites.value = if (isFavorite(v.key)) _favorites.value.filter { it.key != v.key } else listOf(v) + _favorites.value
        save()
    }

    companion object {
        const val DIR = "gate"
        private val OWN_FILES = setOf("idx.json", "idx.tmp", ".nomedia")
    }

    /** A file name for a new kept video: neutral, never made from the title. */
    fun newFileName(ext: String, now: Long = System.currentTimeMillis()): String {
        val e = ext.lowercase().filter { it.isLetterOrDigit() }.take(5).ifEmpty { "mp4" }
        var n = now
        while (File(dir, "v$n.$e").exists()) n++
        return "v$n.$e"
    }
}

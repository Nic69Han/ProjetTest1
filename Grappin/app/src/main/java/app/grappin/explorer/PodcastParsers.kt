package app.grappin.explorer

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What one request of a podcast directory answered: the shows, and where the next page starts (null: it was the last). [total] is the count the service says it has. */
data class PodcastBatch(val shows: List<PodcastShow>, val nextIndex: Int? = null, val total: Int? = null)

/** Reads the answers of the public podcast directory (the iTunes Search API, its lookup and its top-podcasts feed). Pure: no network, no Android. */
object ApplePodcastParser {
    /** The artwork at a size the lists need (the directory serves any square size of a picture). */
    internal fun cover(o: JSONObject): String? {
        val raw = o.optString("artworkUrl600").ifEmpty { o.optString("artworkUrl100") }.ifEmpty { return null }
        return ExplorerUrls.safeCover(raw.replace("600x600bb", "300x300bb"))
    }

    /** The shows of a search or lookup answer: the podcasts with a name; a show with no feed is kept (its feed is looked up when it is opened). */
    fun shows(json: String): List<PodcastShow> {
        val arr = try { JSONObject(json).optJSONArray("results") } catch (e: JSONException) { null } ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::show) }
    }

    private fun show(o: JSONObject): PodcastShow? {
        val kind = o.optString("kind")
        if (kind.isNotEmpty() && kind != "podcast") return null
        val id = o.optLong("collectionId", 0).takeIf { it > 0 } ?: return null
        val name = o.optString("collectionName").trim().ifEmpty { o.optString("trackName").trim() }.ifEmpty { return null }
        return PodcastShow(
            id = "a$id", title = name, producer = o.optString("artistName").trim().ifEmpty { null },
            episodes = o.optInt("trackCount", 0).takeIf { it > 0 }, coverUrl = cover(o),
            feedUrl = PodcastHosts.feedUrl(o.optString("feedUrl").ifEmpty { null }), genre = o.optString("primaryGenreName").trim().ifEmpty { null }, appleId = id,
        )
    }

    /** The shows of a top-podcasts feed (RSS as JSON), in their rank: name, producer, cover and directory id only (the lookup adds the feed). */
    fun top(json: String): List<PodcastShow> {
        val entry = try { JSONObject(json).optJSONObject("feed")?.opt("entry") } catch (e: JSONException) { null } ?: return emptyList()
        val list: List<JSONObject> = when (entry) {
            is JSONArray -> (0 until entry.length()).mapNotNull { entry.optJSONObject(it) }
            is JSONObject -> listOf(entry)
            else -> emptyList()
        }
        return list.mapNotNull { e ->
            val id = e.optJSONObject("id")?.optJSONObject("attributes")?.optString("im:id")?.toLongOrNull() ?: return@mapNotNull null
            val name = e.optJSONObject("im:name")?.optString("label")?.trim().orEmpty().ifEmpty { return@mapNotNull null }
            val images = e.optJSONArray("im:image")
            val image = images?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("label") }.lastOrNull { it.isNotEmpty() } }
            PodcastShow(
                id = "a$id", title = name, producer = e.optJSONObject("im:artist")?.optString("label")?.trim()?.ifEmpty { null },
                coverUrl = ExplorerUrls.safeCover(image?.replace(Regex("/\\d+x\\d+bb\\.(png|jpg)$"), "/300x300bb.jpg")),
                genre = e.optJSONObject("category")?.optJSONObject("attributes")?.optString("label")?.trim()?.ifEmpty { null }, appleId = id,
            )
        }
    }

    /** The directory's category tree (the answer of its genres service for the podcasts root, id 26), flat in the directory's order; empty when it is not that. */
    fun categories(json: String): PodcastTree {
        val root = try { JSONObject(json).optJSONObject("26") } catch (e: JSONException) { null } ?: return PodcastTree.EMPTY
        val out = ArrayList<PodcastCategory>()
        fun walk(node: JSONObject, parent: Int?) {
            val subs = node.optJSONObject("subgenres") ?: return
            // A JSON object has no order: the categories are taken by id (the screen sorts them by the name it shows).
            val kids = subs.keys().asSequence().mapNotNull { subs.optJSONObject(it) }.sortedBy { it.optString("id").toIntOrNull() ?: Int.MAX_VALUE }.toList()
            for (k in kids) {
                val id = k.optString("id").toIntOrNull()
                val name = k.optString("name").trim()
                if (id == null || name.isEmpty()) continue
                out += PodcastCategory(id, name, parent)
                walk(k, id)
            }
        }
        walk(root, null)
        return PodcastTree(out)
    }

    /** The cover of the first show of a top feed (the tile of a category); null when the feed has none. */
    fun firstCover(json: String): String? = top(json).firstOrNull { it.coverUrl != null }?.coverUrl
}

/** Reads Deezer's public podcast search (metadata only: it gives neither a feed nor any audio). */
object DeezerPodcastParser {
    fun page(json: String): PodcastBatch {
        val o = try { JSONObject(json) } catch (e: JSONException) { return PodcastBatch(emptyList()) }
        o.optJSONObject("error")?.let { e -> throw if (e.optInt("code") == DeezerExplorerParser.QUOTA_CODE) DeezerExplorerParser.QuotaException() else java.io.IOException("service error") }
        val arr = o.optJSONArray("data") ?: return PodcastBatch(emptyList())
        val shows = (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = s.optLong("id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            if (s.has("available") && !s.optBoolean("available", true)) return@mapNotNull null
            val title = s.optString("title").trim().ifEmpty { return@mapNotNull null }
            PodcastShow(id = "d$id", title = title, coverUrl = ExplorerUrls.safeCover(s.optString("picture_medium").ifEmpty { s.optString("picture") }), deezerId = id)
        }
        val next = o.optString("next").takeIf { it.isNotEmpty() }?.let { Regex("[?&]index=(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        return PodcastBatch(shows, next, o.optInt("total", -1).takeIf { it >= 0 })
    }
}

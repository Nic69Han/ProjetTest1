package app.grappin.player

import app.grappin.streaming.StreamSession

/** What a streaming playlist remembers about one of its streamed titles (its place in the list is the order of the playlist items). */
data class StreamEntryMeta(val location: String, val title: String, val artist: String, val coverUrl: String?, val durationMs: Long)

/** A playlist made from a Spotify / Deezer / Shazam / Boomplay list: where it comes from and its cover. */
data class StreamingInfo(val sourceUrl: String, val service: String?, val coverUrl: String?)

/** Where a row of a playlist plays from. */
enum class RowState { LOCAL, CLOUD, GONE }

/** One title to put in a streaming playlist, with what it takes to keep it later. */
data class PlanTrack(
    val url: String, val title: String, val artist: String, val coverUrl: String?, val durationMs: Long,
    val dlKind: String, val packageName: String, val fileName: String, val ytdlpOptions: String?,
)

data class PlaylistPlan(val sourceUrl: String, val title: String, val coverUrl: String?, val service: String?, val tracks: List<PlanTrack>)

/**
 * Streaming playlists: the titles of a list that is played or downloaded from a streaming link, saved as a playlist whose entries
 * are "stream:<address>" (shown ☁) until the file is on the phone (shown ✓). Ordinary playlists and favourites never hold such entries.
 * Pure and unit-tested.
 */
object StreamingPlaylists {
    /** The playlist rows of a streamed title that has no file yet: an item that plays from its stream. */
    fun cloudItem(m: StreamEntryMeta): LibraryItem = LibraryItem(
        id = StreamLocations.idOf(StreamLocations.urlOf(m.location)), location = m.location, title = m.title, fileName = m.title, packageName = m.artist,
        kind = MediaKind.AUDIO, thumbnailUrl = m.coverUrl, addedAt = 0, durationMs = m.durationMs, artist = m.artist.ifBlank { null },
    )

    /**
     * The item of every stored [locations] entry: a file as it is in the library; a stream entry as its downloaded file once
     * [localLocationOf] (address -> location of the finished download) knows one that is still there, else as a cloud item. Null: the file is gone.
     */
    fun resolve(
        locations: List<String>, byLocation: Map<String, LibraryItem>, meta: Map<String, StreamEntryMeta>, localLocationOf: (String) -> String?,
    ): List<LibraryItem?> = locations.map { loc ->
        if (!StreamLocations.isStream(loc)) byLocation[loc]
        else localLocationOf(StreamLocations.urlOf(loc))?.let { byLocation[it] }?.takeIf { it.available } ?: meta[loc]?.let(::cloudItem)
    }

    fun stateOf(item: LibraryItem?): RowState = when {
        item == null || !item.available -> RowState.GONE
        StreamLocations.isStream(item.location) -> RowState.CLOUD
        else -> RowState.LOCAL
    }

    /** (on the phone, streamed) among the usable rows. */
    fun split(items: List<LibraryItem?>): Pair<Int, Int> {
        val states = items.map(::stateOf)
        return states.count { it == RowState.LOCAL } to states.count { it == RowState.CLOUD }
    }

    /** Stream entries only go into a streaming playlist: for any other target they are dropped. */
    fun acceptable(locations: List<String>, intoStreaming: Boolean): List<String> =
        if (intoStreaming) locations else locations.filter { !StreamLocations.isStream(it) }

    /** The saved list when a source is saved again: its planned titles in order, then what was already there and is not planned. */
    fun merge(existing: List<String>, planned: List<String>): List<String> {
        val seen = planned.toHashSet()
        return planned + existing.filter { seen.add(it) }
    }

    /** The urls of the cloud entries of a playlist, in order (what "Keep all" downloads). */
    fun cloudUrls(items: List<LibraryItem?>): List<String> =
        items.filterNotNull().filter { stateOf(it) == RowState.CLOUD }.map { StreamLocations.urlOf(it.location) }.distinct()

    /** The plan for a session: its matched titles that can be downloaded, in the order of the source list. Null for a podcast or an empty list. */
    fun planOf(s: StreamSession, rows: List<app.grappin.streaming.StreamRow> = s.rows): PlaylistPlan? {
        val c = s.collection ?: return null
        if (s.isPodcast) return null
        val tracks = rows.filter { it.downloadable }.sortedBy { it.index }.mapNotNull { r ->
            val ent = s.downloadFor(r, null) ?: return@mapNotNull null
            val v = r.version?.candidate ?: return@mapNotNull null
            PlanTrack(
                url = v.url, title = r.track.title, artist = r.track.artist, coverUrl = ent.thumbnailUrl, durationMs = r.track.durationMs,
                dlKind = (ent.kind ?: app.grappin.data.DownloadKind.MEDIA).name, packageName = ent.packageName, fileName = ent.fileName, ytdlpOptions = ent.ytdlpOptions,
            )
        }
        if (tracks.isEmpty()) return null
        return PlaylistPlan(s.sourceUrl, PlaylistOps.cleanName(c.title).orEmpty(), c.coverUrl, s.service?.name, tracks)
    }
}

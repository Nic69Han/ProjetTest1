package app.grappin.explorer

import app.grappin.discover.Chart
import app.grappin.discover.ChartKey
import app.grappin.discover.ChartRegion
import app.grappin.discover.ChartSource
import app.grappin.engine.media.MediaEntry
import app.grappin.player.KeepTemplate
import app.grappin.player.MediaKind
import app.grappin.player.QueueItem
import app.grappin.player.StreamSpec
import app.grappin.streaming.StreamCollection
import app.grappin.streaming.StreamTrack

/**
 * What the round play button of an Explorer result does. Nothing here touches the network: it only decides the path and builds what the
 * existing play code is fed with. The sound of a Deezer title never comes from Deezer (public metadata only): it is matched on a source that
 * is already supported, exactly like a title of a chart in "Découvrir".
 */
object ExplorerPlay {
    enum class Path {
        /** A Deezer title: matched to a YouTube / SoundCloud source as a one-title chart, then played. */
        DEEZER_TRACK,
        /** A Deezer album or playlist: its public tracks are read, then played from the first like a chart. */
        DEEZER_LIST,
        /** A YouTube video or a SoundCloud track: played straight from its own address. */
        STREAM_SINGLE,
        /** A YouTube or SoundCloud playlist: its entries are listed, then played from the first. */
        STREAM_LIST,
        /** An artist has nothing to play: its name opens the titles found for it. */
        ARTIST,
    }

    /** Null when the result has no address on an official host of its source (nothing is played). */
    fun pathOf(r: ExplorerResult): Path? {
        if (ExplorerUrls.pasteUrl(r) == null) return null
        val list = r.type == ResultType.ALBUM || r.type == ResultType.PLAYLIST
        return when {
            r.type == ResultType.ARTIST -> Path.ARTIST
            r.source == ExplorerSource.DEEZER -> if (list) Path.DEEZER_LIST else Path.DEEZER_TRACK
            else -> if (list) Path.STREAM_LIST else Path.STREAM_SINGLE
        }
    }

    /** True when the play button plays the whole result (an album or a playlist), not one title. */
    fun isList(r: ExplorerResult): Boolean = r.type == ResultType.ALBUM || r.type == ResultType.PLAYLIST

    /** The addresses of the lists made here: never an address that a real chart has. */
    const val CHART_PREFIX = "grappin-chart://explorer/"

    /** True for the address of a list made by this object. */
    fun isExplorerChart(url: String): Boolean = url.startsWith(CHART_PREFIX)

    /** The address of the list made for [r] (what the player's chart marker carries while it plays). */
    fun chartUrlOf(r: ExplorerResult): String = key(r).sourceUrl

    private fun key(r: ExplorerResult) = ChartKey(ChartSource.DEEZER, ChartRegion.WORLD, CHART_PREFIX + r.type.name.lowercase() + "/" + r.url.trim())

    /** A Deezer title as a chart of one title (title, artist, length and cover are what the matching works from). */
    fun oneTrackChart(r: ExplorerResult, now: Long = 0): Chart = Chart(
        key(r), r.title,
        listOf(StreamTrack(title = r.title, artists = listOfNotNull(r.subtitle?.trim()?.ifEmpty { null }), durationMs = (r.durationSec ?: 0) * 1000, coverUrl = r.coverUrl, position = 1)),
        now, r.coverUrl, kind = app.grappin.streaming.StreamKind.TRACK,
    )

    /** The popular titles of an artist as a chart that plays from the first ("Écouter" on the page of an artist); the same matching as a one-title chart. */
    fun artistTopChart(artist: ExplorerResult, tracks: List<ExplorerResult>, now: Long = 0): Chart = Chart(
        key(artist), artist.title,
        tracks.mapIndexed { i, r ->
            StreamTrack(title = r.title, artists = listOfNotNull(r.subtitle?.trim()?.ifEmpty { null }), durationMs = (r.durationSec ?: 0) * 1000, coverUrl = r.coverUrl, position = i + 1)
        },
        now, artist.coverUrl, kind = app.grappin.streaming.StreamKind.PLAYLIST, owner = artist.title,
    )

    /**
     * A title of a chart as the seed of "related titles": a Deezer title known by its text only (no address; [DeezerExplorerSource.relatedTo] looks it
     * up in the public catalogue). Its identity is the one a row of the same title and artist has, so it is never proposed again after the list.
     */
    fun relatedSeed(t: StreamTrack): ExplorerResult =
        ExplorerResult(ResultType.TRACK, t.title, "", ExplorerSource.DEEZER, t.artists.firstOrNull()?.trim()?.ifEmpty { null }, ((t.durationMs + 500) / 1000).takeIf { it > 0 })

    /** The tracks read from a Deezer album / playlist as a chart that plays like "Tout lire". */
    fun listChart(r: ExplorerResult, col: StreamCollection, now: Long = 0): Chart =
        Chart(key(r), col.title.ifBlank { r.title }, col.tracks, now, col.coverUrl ?: r.coverUrl, kind = col.kind, owner = col.owner)

    /** A YouTube / SoundCloud address as a streamed item (the engine finds the sound when it plays); "Keep" downloads it with [keepOptions]. */
    fun streamItem(url: String, title: String, uploader: String?, cover: String?, keepOptions: String?, video: Boolean = false, live: Boolean = false, published: app.grappin.library.PublishedDate? = null): QueueItem {
        // A broadcast has no end: it is marked live (the player shows its badge, never counts, caches or keeps it); the engine still finds its address.
        val spec = StreamSpec(url, direct = false, keep = KeepTemplate(app.grappin.data.DownloadKind.MEDIA, uploader?.ifBlank { null } ?: title, title, keepOptions, null, null, cover, publishedAt = published?.epochMs, publishedPrecision = published?.precision ?: 0), live = live)
        return QueueItem.streamed(spec, title, uploader.orEmpty(), if (video) MediaKind.VIDEO else MediaKind.AUDIO, cover)
    }

    /**
     * True when the result plays as a video: a YouTube video, unless the default format of the settings is audio only (the same rule as the
     * Review page's play button and as "Garder", which keep a video in the default format and the rest as music).
     */
    fun playsAsVideo(r: ExplorerResult, defaultAudioOnly: Boolean): Boolean = r.type == ResultType.VIDEO && !defaultAudioOnly

    fun singleItem(r: ExplorerResult, keepOptions: String?, video: Boolean = false): QueueItem = streamItem(
        r.url.trim(), r.title, r.subtitle, r.coverUrl, keepOptions, video, r.live,
        // An exact date only: "3 weeks ago" worked out into a moment would date the kept file wrong (the file's own tag dates it then).
        r.publishedMs?.takeIf { !r.publishedApprox && !r.live }?.let { app.grappin.library.ReleaseDates.instant(it) },
    )

    /** The playable entries of a YouTube / SoundCloud list: protected ones left out, an address used once, official hosts only. */
    fun listItems(r: ExplorerResult, entries: List<MediaEntry>, keepOptions: String?): List<QueueItem> =
        entries.asSequence().filter { !it.protectedMedia && ExplorerUrls.isOfficial(r.source, it.url) }.distinctBy { it.url }
            .map { streamItem(it.url, it.title, it.uploader ?: r.subtitle, it.thumbnail?.let(ExplorerUrls::safeCover) ?: r.coverUrl, keepOptions, published = it.publishedAt) }.toList()
}

package app.grappin.streaming

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.engine.media.MediaOptions
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.engine.media.MediaPreset
import app.grappin.engine.media.PlaylistSlot
import app.grappin.engine.media.TrackTags

/** Audio format offered for the titles found from a streaming link. */
enum class StreamFormat(val preset: MediaPreset, val kbps: Int) {
    MP3(MediaPreset.AUDIO_MP3, 245),
    M4A(MediaPreset.AUDIO_M4A, 130),
    OPUS(MediaPreset.AUDIO_OPUS, 140);

    /** Rough size of [durationMs] of audio in this format (the real size depends on the source). */
    fun estimateBytes(durationMs: Long): Long = durationMs / 1000 * kbps * 1000 / 8
}

enum class StreamPhase {
    /** The public metadata of the link is being read. */
    READING,
    /** The link is read: the card with the format and options waits for "Find the N tracks". */
    READY,
    SEARCHING,
    RESULTS,
    /** A podcast: its public feed is being looked for. */
    FEED_LOOKUP,
    PODCAST,
    FAILED,
}

/** [ALBUM_TRACKS]: the album is known (title, cover) but its tracks could not be read anywhere: shown with a "Search this album" action. */
enum class StreamFailure { NETWORK, NOT_FOUND, UNREADABLE, EMPTY, UNSUPPORTED, NO_FEED, SEARCH, ALBUM_TRACKS }

enum class StreamFilter { ALL, CHECK, NOT_FOUND }

/** One wanted title with what was found for it. [match] is null while it has not been searched. */
data class StreamRow(
    val index: Int,
    val track: StreamTrack,
    val match: TrackMatch? = null,
    /** The version the user chose in the sheet (its address); null = the proposed one. */
    val chosenUrl: String? = null,
    val included: Boolean = false,
) {
    val searched: Boolean get() = match != null

    /** The version that would be downloaded. */
    val version: ScoredCandidate?
        get() = chosenUrl?.let { u -> match?.candidates?.firstOrNull { it.candidate.url == u } } ?: match?.best

    /** What the row shows: a version the user chose counts as matching. */
    val state: MatchState?
        get() = when {
            version?.candidate?.isProtected == true -> MatchState.PROTECTED
            chosenUrl != null && version != null -> MatchState.MATCH
            else -> match?.state
        }

    /** True when the version that would be downloaded is protected: shown, never downloaded. */
    val protectedVersion: Boolean get() = version?.candidate?.isProtected == true

    val downloadable: Boolean get() = version != null && !protectedVersion

    /**
     * The picture of this track: its own cover from the service, else the thumbnail of the version found for it, and only as the last
     * resort the cover of the whole list ([listCover]), so that a playlist does not show its own picture on every row.
     */
    fun coverFor(listCover: String?): String? = track.coverUrl ?: version?.candidate?.thumbnail ?: listCover
}

/** A podcast episode with its box. */
data class EpisodeRow(val episode: PodcastEpisode, val checked: Boolean)

/**
 * Everything the screen shows about one pasted streaming link. Immutable: the controller replaces it as the work goes on. The functions
 * below are the rules of the screen (counts, filters, what gets downloaded) and are unit-tested.
 */
data class StreamSession(
    val id: Long,
    val sourceUrl: String,
    val service: StreamService?,
    val phase: StreamPhase = StreamPhase.READING,
    val failure: StreamFailure? = null,
    val collection: StreamCollection? = null,
    val format: StreamFormat = StreamFormat.MP3,
    val writeTags: Boolean = true,
    val createList: Boolean = true,
    val rows: List<StreamRow> = emptyList(),
    val searched: Int = 0,
    val filter: StreamFilter = StreamFilter.ALL,
    /** Index of the row whose versions are shown in the sheet. */
    val pickingIndex: Int? = null,
    val feed: PodcastFeed? = null,
    val episodes: List<EpisodeRow> = emptyList(),
    /** Where "Open in <service>" goes. */
    val openUrl: String = sourceUrl,
    /** The whole text the link was pasted with (kept in memory only): the title and artist are read from it when the service's page cannot be read. */
    val shareText: String? = null,
) {
    /** True when the title, artist... of the track were taken from the shared text (or the address) instead of the service's page. */
    val detailsFromShare: Boolean get() = collection?.tracks?.any { it.fromShare } == true

    val isPodcast: Boolean get() = collection?.kind?.isPodcast == true

    /** True when the track list comes from another catalogue than the link's own (the card says so). */
    val tracksFromOtherCatalogue: Boolean get() = collection?.otherCatalogue == true

    /** The state after the fallback for an album whose page could not be read: its tracks to check, or the honest "tracks not readable". */
    fun withAlbumFallback(r: AlbumFallback.Result): StreamSession = when (r) {
        is AlbumFallback.Result.Found -> copy(phase = StreamPhase.READY, collection = r.collection, failure = null)
        is AlbumFallback.Result.TitleOnly -> copy(phase = StreamPhase.FAILED, collection = r.collection, failure = StreamFailure.ALBUM_TRACKS)
    }

    fun count(state: MatchState): Int = rows.count { it.state == state }

    val checkCount: Int get() = count(MatchState.CHECK)
    val missingCount: Int get() = count(MatchState.NOT_FOUND)
    val protectedCount: Int get() = count(MatchState.PROTECTED)
    val foundCount: Int get() = rows.count { it.downloadable }

    fun visibleRows(): List<StreamRow> = when (filter) {
        StreamFilter.ALL -> rows
        StreamFilter.CHECK -> rows.filter { it.state == MatchState.CHECK }
        StreamFilter.NOT_FOUND -> rows.filter { it.state == MatchState.NOT_FOUND }
    }

    /** Rows that will be downloaded: ticked and with a version. */
    val selectedRows: List<StreamRow> get() = rows.filter { it.included && it.downloadable }

    val selectedEpisodes: List<PodcastEpisode> get() = episodes.filter { it.checked }.map { it.episode }

    /** Number of items "Download N" would start. */
    val downloadCount: Int get() = if (isPodcast) selectedEpisodes.size else selectedRows.size

    /** Approximate size of what would be downloaded. */
    val estimatedBytes: Long
        get() = if (isPodcast) selectedEpisodes.sumOf { it.sizeBytes.coerceAtLeast(0) }
        // A title read from the shared text has no duration of its own: the version found for it gives one (0 when it has none either).
        else selectedRows.sumOf { r -> format.estimateBytes(r.track.durationMs.takeIf { it > 0 } ?: ((r.version?.candidate?.durationSec ?: 0L).coerceAtLeast(0L) * 1000)) }

    /** A row to check, one whose version was chosen, or one with a protected version to show opens the sheet of versions. */
    fun canPick(r: StreamRow): Boolean =
        r.state == MatchState.CHECK || r.chosenUrl != null || r.state == MatchState.PROTECTED || r.match?.candidates?.any { it.candidate.isProtected } == true

    // ---------------------------------------------------------------- edits (pure)

    private fun mapRow(index: Int, f: (StreamRow) -> StreamRow) = copy(rows = rows.map { if (it.index == index) f(it) else it })

    fun withMatch(index: Int, m: TrackMatch): StreamSession = mapRow(index) { it.copy(match = m, included = m.state == MatchState.MATCH || m.state == MatchState.CHECK) }.let {
        it.copy(searched = it.rows.count { r -> r.searched })
    }

    fun toggleRow(index: Int): StreamSession = mapRow(index) { if (it.downloadable) it.copy(included = !it.included) else it }

    /** "Use this version": the chosen one is downloaded and the row ticked. A protected version cannot be chosen. */
    fun choose(index: Int, url: String): StreamSession = mapRow(index) { r ->
        if (r.match?.candidates?.any { it.candidate.url == url && !it.candidate.isProtected } == true) r.copy(chosenUrl = url, included = true) else r
    }.copy(pickingIndex = null)

    /** "Don't download this track". */
    fun skip(index: Int): StreamSession = mapRow(index) { it.copy(included = false) }.copy(pickingIndex = null)

    fun toggleEpisode(position: Int): StreamSession =
        copy(episodes = episodes.mapIndexed { i, e -> if (i == position) e.copy(checked = !e.checked) else e })

    fun setAllEpisodes(checked: Boolean): StreamSession = copy(episodes = episodes.map { it.copy(checked = checked) })

    // ---------------------------------------------------------------- what to download

    /**
     * The downloads for the ticked titles, in source order: each one a media download of the chosen version, in the chosen format, with the
     * tags (and file name) of the title and, when [playlistId] is set, its place in the Player playlist. The package is the list's name.
     */
    fun trackDownloads(playlistId: Long?): List<DownloadEntity> {
        return selectedRows.sortedBy { it.index }.mapNotNull { r -> downloadFor(r, playlistId) }
    }

    /** The download of one row's chosen version (null when the row has none): what "Download" queues and what "Keep" queues for a streamed row. */
    fun downloadFor(r: StreamRow, playlistId: Long?): DownloadEntity? {
        val c = collection ?: return null
        val v = r.version?.candidate ?: return null
        val t = r.track
        val opts = MediaOptions(
            preset = format.preset,
            tags = if (writeTags) TrackTags(
                title = t.title, artist = t.artist.ifEmpty { null }, album = t.album,
                albumArtist = if (c.kind == StreamKind.ALBUM) c.owner else null,
                number = if (c.kind == StreamKind.TRACK) 0 else t.position,
            ) else null,
            playlist = playlistId?.let { PlaylistSlot(it, r.index) },
            alternates = DrmFallback.alternatesFor(r),
            // Where the file goes: Music/<Playlist> for a playlist, else Music/<Artist>/<Album> (see DownloadLayout).
            layout = app.grappin.engine.media.LayoutHint(
                list = if (c.kind == StreamKind.PLAYLIST) c.title.ifBlank { null } else null,
                artist = t.artist.ifEmpty { null }, album = t.album,
                albumArtist = if (c.kind == StreamKind.ALBUM) c.owner else null,
            ),
        )
        return DownloadEntity(
            packageName = c.title, url = v.url, fileName = t.title, kind = DownloadKind.MEDIA,
            ytdlpOptions = MediaOptionsCodec.toJson(opts), thumbnailUrl = r.coverFor(c.coverUrl),
            // The release date the catalogue gave (a track's own, else its album's): the library files it under that month.
            publishedAt = app.grappin.library.ReleaseDates.parseCalendar(t.releaseDate)?.epochMs,
            publishedPrecision = app.grappin.library.ReleaseDates.parseCalendar(t.releaseDate)?.precision ?: 0,
        )
    }

    /** The checked episodes as plain file downloads of their audio files, newest first as listed. */
    fun episodeDownloads(): List<DownloadEntity> {
        val pkg = feed?.title?.ifBlank { null } ?: collection?.title ?: return emptyList()
        return Podcasts.downloadsOf(pkg, feed?.imageUrl, selectedEpisodes)
    }
}

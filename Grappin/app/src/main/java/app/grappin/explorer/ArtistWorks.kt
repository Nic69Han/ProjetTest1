package app.grappin.explorer

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import java.io.IOException

/** The tabs of the page of an artist: the popular titles (with a row of albums), the albums, the singles, all the titles. */
enum class ArtistTab { TOP, ALBUMS, SINGLES, ALL }

/**
 * The works of one artist, as the page of the artist shows them: every album, the best-known titles, and (on demand) the tracks of all the
 * albums. Compact: rows only, no pictures.
 */
@Immutable
data class ArtistWorks(
    val artist: ExplorerResult,
    val tab: ArtistTab = ArtistTab.TOP,
    /** The fans Deezer counts (null: not known, nothing is said). */
    val fans: Long? = null,
    /** The popular titles are all shown (not only the first five). */
    val topExpanded: Boolean = false,
    val albums: List<ExplorerResult> = emptyList(),
    /** The number of albums Deezer says the artist has (null until the first page came). */
    val albumsTotal: Int? = null,
    val albumsDone: Boolean = false,
    val top: List<ExplorerResult> = emptyList(),
    val topDone: Boolean = false,
    val tracks: List<ExplorerResult> = emptyList(),
    /** The albums whose tracks are in [tracks]: the next one to open is the one at this position. */
    val albumsOpened: Int = 0,
    val tracksLoading: Boolean = false,
    /** The first page of the albums could not be read: the page offers a retry. */
    val failed: Boolean = false,
) {
    /** Deezer's count until every page came, then the albums really listed (the same release seen twice is listed once). */
    val albumCount: Int get() = if (albumsDone && albums.isNotEmpty()) albums.size else albumsTotal ?: albums.size
    val fullAlbums: List<ExplorerResult> get() = albums.filter { !it.single }
    val singles: List<ExplorerResult> get() = albums.filter { it.single }
    /** Every album was opened: "all the titles" is complete. */
    val tracksDone: Boolean get() = albumsDone && albumsOpened >= albums.size
}

/** What the page of an artist asks of a catalogue (Deezer's public API, metadata only); an interface so that the logic is tested without a network. */
interface ArtistApi {
    suspend fun albums(artistId: Long, artist: String, index: Int): DeezerExplorerParser.Paged
    suspend fun top(artistId: Long): List<ExplorerResult>
    suspend fun fans(artistId: Long): Long?
    suspend fun albumTracks(albumId: Long, cover: String?, artist: String?): List<ExplorerResult>
}

/**
 * The loading of the works of one artist: all the albums at once (a request of 100 each, shown as they come), the top titles once, and the tracks
 * album after album only when the person asks for them ([moreTracks], called as the list is scrolled). A failing later page of albums, or a failing
 * album, is skipped silently. Not thread-safe: the controller runs one call at a time.
 */
class ArtistWorksSession(
    artist: ExplorerResult,
    private val api: ArtistApi,
    private val window: Int = Int.MAX_VALUE,
    indexMax: Int = Int.MAX_VALUE,
) {
    val artistId: Long? = ExplorerUrls.deezerId(ResultType.ARTIST, artist.url)
    var state = ArtistWorks(artist)
        private set
    // An album is the same one again only by its address, or by the same title, kind and year (the clean and explicit versions): a single and the album
    // of the same name, or a "(Deluxe Edition)", are other releases and are all listed.
    private val albumKeys = HashSet<String>()
    private fun newAlbum(a: ExplorerResult): Boolean {
        val same = "${app.grappin.player.Library.normalize(a.title)}|${a.single}|${a.year}"
        return albumKeys.add(a.key) and albumKeys.add(same)
    }
    private val trackIndex = RowIndex(indexMax)

    fun selectTab(t: ArtistTab) { state = state.copy(tab = t) }

    /** The number of fans; a failure leaves it unknown. */
    suspend fun loadInfo(publish: (ArtistWorks) -> Unit) {
        val id = artistId ?: return
        val fans = try { api.fans(id) } catch (e: CancellationException) { throw e } catch (e: IOException) { null }
        state = state.copy(fans = fans)
        publish(state)
    }

    fun expandTop() { state = state.copy(topExpanded = true) }

    /** Every page of albums, [publish]ing the state after each one. */
    suspend fun loadAlbums(publish: (ArtistWorks) -> Unit) {
        val id = artistId ?: run { state = state.copy(albumsDone = true, failed = true); publish(state); return }
        var index = 0
        // Asked again after a failure: the page shows its spinner, not the error, while it waits.
        val retrying = state.failed
        state = state.copy(failed = false, albumsDone = false)
        if (retrying) publish(state)
        while (true) {
            val page = try {
                api.albums(id, state.artist.title, index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                state = if (state.albums.isEmpty()) state.copy(failed = true, albumsDone = true) else state.copy(albumsDone = true)
                publish(state); return
            }
            val fresh = page.results.filter(::newAlbum)
            val next = page.nextIndex?.takeIf { it > index }
            state = state.copy(albums = state.albums + fresh, albumsTotal = page.total ?: state.albumsTotal, albumsDone = next == null)
            publish(state)
            index = next ?: return
        }
    }

    /** The best-known titles (up to 100); a failure leaves the list empty. */
    suspend fun loadTop(publish: (ArtistWorks) -> Unit) {
        val id = artistId ?: return
        val top = try { api.top(id) } catch (e: CancellationException) { throw e } catch (e: IOException) { emptyList() }
        state = state.copy(top = top.filter { it.type == ResultType.TRACK }.let { l -> val idx = RowIndex(); l.filter { idx.addIfNew(it) } }, topDone = true)
        publish(state)
    }

    /**
     * The tracks of the next albums, until at least [MIN_ROWS] new rows came or every album was opened; [publish]es after each album. The albums must
     * be all loaded first (the order of the list is then the order of the albums, and "complete" means something).
     */
    suspend fun moreTracks(publish: (ArtistWorks) -> Unit) {
        if (!state.albumsDone || state.tracksDone || state.tracksLoading) return
        state = state.copy(tracksLoading = true)
        publish(state)
        var added = 0
        try {
            while (added < MIN_ROWS && state.albumsOpened < state.albums.size) {
                val album = state.albums[state.albumsOpened]
                val tracks = try {
                    ExplorerUrls.deezerId(ResultType.ALBUM, album.url)?.let { api.albumTracks(it, album.coverUrl, album.subtitle ?: state.artist.title) }.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    emptyList()
                }
                val fresh = tracks.filter { trackIndex.addIfNew(it) }
                added += fresh.size
                state = state.copy(tracks = RowWindow.trimmed(state.tracks + fresh, window), albumsOpened = state.albumsOpened + 1)
                publish(state)
            }
        } finally {
            state = state.copy(tracksLoading = false)
            publish(state)
        }
    }

    /** Memory is short: only the last [keep] rows of the tracks are kept. */
    fun trim(keep: Int) { if (state.tracks.size > keep) state = state.copy(tracks = state.tracks.takeLast(keep)) }

    companion object { const val MIN_ROWS = 30 }
}

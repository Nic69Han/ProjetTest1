package app.grappin.explorer

import androidx.compose.runtime.Immutable
import app.grappin.discover.Chart
import app.grappin.discover.ChartPlaying
import app.grappin.discover.ChartRows
import app.grappin.player.QueueItem
import app.grappin.streaming.StreamCollection
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamService
import app.grappin.streaming.StreamTrack
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * How the titles of a list of the Explorer are played.
 * [CHART]: a list whose public metadata is read (title, artist, length) and whose sound is found on the supported sources, exactly like the play
 * button of the list and the charts of "Découvrir". [STREAM]: a list whose entries already are addresses of the supported sources, played from them.
 */
enum class ListKind { CHART, STREAM }

/** What the page of a list says when it could not show titles. */
enum class ListFailure {
    /** No connection: the page offers to try again. */
    OFFLINE,
    /** The list could not be read (removed, private, the source did not answer): the page offers to try again. */
    UNREADABLE,
    /** The list has nothing to show (empty, or only titles that cannot be played). */
    EMPTY,
}

enum class ListPhase { LOADING, LOADED, FAILED }

/** One title of the page of a list: what the row shows, plus its own address when the entry has one (a list of [ListKind.STREAM]). */
@Immutable
/** [protectedMedia]: a protected (paid, members only) title: shown with its badge, never played nor kept. */
data class ListRow(val track: StreamTrack, val url: String? = null, val protectedMedia: Boolean = false) {
    val title: String get() = track.title
    val artist: String get() = track.artist
    val durationSec: Long get() = track.durationMs / 1000
    val coverUrl: String? get() = track.coverUrl
}

/** What a source gives of a list in one go: the header's data when it knows it, the rows, and the handle of the next chunk (null: it was the last one). */
class ListChunk(
    val title: String? = null,
    val owner: String? = null,
    val coverUrl: String? = null,
    val rows: List<ListRow> = emptyList(),
    val next: Any? = null,
    /** The number of titles the list has, when the source says so. */
    val total: Int? = null,
)

/** Why a source could not give a list; any other [IOException] is read as "offline". */
class ListLoadException(val failure: ListFailure, cause: Throwable? = null) : Exception(failure.name, cause)

/** What the page of a list asks of a catalogue (an interface so that the logic is tested without a network). */
interface ListSource {
    val kind: ListKind
    suspend fun first(): ListChunk
    suspend fun next(cursor: Any): ListChunk
}

/**
 * The page of a list (an album or a playlist) as the Explorer shows it. [rows] are all the titles read so far, in order; [shown] of them are on
 * screen (the others wait to be revealed by [ExplorerListSession.more], so that a long list opens at once). Playing always uses [rows].
 */
@Immutable
data class ExplorerListPage(
    /** The result that was tapped (its title, cover and owner head the page while the titles load). */
    val result: ExplorerResult,
    val kind: ListKind,
    val phase: ListPhase = ListPhase.LOADING,
    val failure: ListFailure? = null,
    val title: String = result.title,
    val owner: String? = result.subtitle?.takeIf { it.isNotBlank() },
    val coverUrl: String? = result.coverUrl,
    val rows: List<ListRow> = emptyList(),
    val shown: Int = 0,
    /** The number of titles the source says the list has (null: not known). */
    val total: Int? = null,
    /** The source has more chunks to give. */
    val hasNext: Boolean = false,
    val loadingMore: Boolean = false,
    /** The last "more" could not be read: the end of the list is a retry. */
    val moreFailed: Boolean = false,
    /** The cap of titles was reached while the source has more: the header says how many were really read, not the source's total. */
    val capped: Boolean = false,
) {
    val loaded: Boolean get() = phase == ListPhase.LOADED
    /** Something is still to come: rows read but not shown yet, or chunks not read yet. */
    val more: Boolean get() = rows.size > shown || hasNext
    val isAlbum: Boolean get() = result.type == ResultType.ALBUM
    /** The count the header says: what the source declares, else what was read. */
    val count: Int get() = if (capped) rows.size else (total ?: rows.size).coerceAtLeast(rows.size)
}

/**
 * The loading of the titles of one list: the first chunk, then ([more]) the next titles. A long list opens on its first [pageSize] titles; the rest
 * is revealed [pageSize] at a time as the list is scrolled, and further chunks (the extractor's next page) are read only when what was read is
 * shown. A title is listed once by its address; at most [maxRows] titles are kept. Not thread-safe: the controller runs one call at a time.
 */
class ExplorerListSession(
    result: ExplorerResult,
    private val source: ListSource,
    private val pageSize: Int = PAGE,
    private val maxRows: Int = MAX_ROWS,
) {
    var state = ExplorerListPage(result, source.kind)
        private set
    private var cursor: Any? = null
    private val urls = HashSet<String>()

    private fun fresh(rows: List<ListRow>): List<ListRow> = rows.filter { r -> r.url == null || urls.add(r.url) }

    private fun failureOf(e: Exception): ListFailure = when (e) {
        is ListLoadException -> e.failure
        is IOException -> ListFailure.OFFLINE
        else -> ListFailure.UNREADABLE
    }

    /** Reads the first titles ([publish]ing the state at each change). Asked again after a failure, the page shows its spinner, not the error. */
    suspend fun load(publish: (ExplorerListPage) -> Unit) {
        state = state.copy(phase = ListPhase.LOADING, failure = null, rows = emptyList(), shown = 0, hasNext = false, moreFailed = false, loadingMore = false)
        cursor = null
        urls.clear()
        publish(state)
        var chunk = try { source.first() } catch (e: CancellationException) { throw e } catch (e: Exception) { return fail(e, publish) }
        // A chunk of nothing playable (every title protected, say) is not the end while the source has another one: a few more are asked.
        var rows = fresh(chunk.rows)
        var tries = 0
        while (rows.isEmpty() && chunk.next != null && tries++ < EMPTY_CHUNKS) {
            chunk = try { source.next(chunk.next!!) } catch (e: CancellationException) { throw e } catch (e: Exception) { return fail(e, publish) }
            rows = fresh(chunk.rows)
        }
        if (rows.isEmpty()) { state = state.copy(phase = ListPhase.FAILED, failure = ListFailure.EMPTY); publish(state); return }
        rows = rows.take(maxRows)
        cursor = chunk.next.takeIf { rows.size < maxRows }
        state = state.copy(
            phase = ListPhase.LOADED, failure = null, title = chunk.title?.ifBlank { null } ?: state.title, owner = chunk.owner?.ifBlank { null } ?: state.owner,
            coverUrl = chunk.coverUrl ?: state.coverUrl, rows = rows, shown = rows.size.coerceAtMost(pageSize), total = chunk.total, hasNext = cursor != null,
            capped = isCapped(rows.size, chunk.next != null, chunk.total),
        )
        publish(state)
    }

    /** The cap is reached and the source still has titles (a next chunk, or a total above what was kept). */
    private fun isCapped(read: Int, sourceHasMore: Boolean, total: Int?): Boolean = read >= maxRows && (sourceHasMore || (total ?: 0) > read)

    private fun fail(e: Exception, publish: (ExplorerListPage) -> Unit) {
        state = state.copy(phase = ListPhase.FAILED, failure = failureOf(e))
        publish(state)
    }

    /** The next titles: the ones already read are shown first, else the next chunk is read. A failure leaves the list as it is, with a retry at its end. */
    suspend fun more(publish: (ExplorerListPage) -> Unit) {
        if (!state.loaded || state.loadingMore || !state.more) return
        if (state.rows.size > state.shown) {
            state = state.copy(shown = (state.shown + pageSize).coerceAtMost(state.rows.size), moreFailed = false)
            publish(state)
            return
        }
        val at = cursor ?: return
        state = state.copy(loadingMore = true, moreFailed = false)
        publish(state)
        try {
            val chunk = source.next(at)
            val room = (maxRows - state.rows.size).coerceAtLeast(0)
            val add = fresh(chunk.rows).take(room)
            val all = state.rows + add
            cursor = chunk.next.takeIf { all.size < maxRows }
            state = state.copy(rows = all, shown = (state.shown + pageSize).coerceAtMost(all.size), total = chunk.total ?: state.total, hasNext = cursor != null, loadingMore = false,
                capped = isCapped(all.size, chunk.next != null, chunk.total ?: state.total))
        } catch (e: CancellationException) {
            state = state.copy(loadingMore = false)
            throw e
        } catch (e: Exception) {
            state = state.copy(loadingMore = false, moreFailed = true)
        }
        publish(state)
    }

    /** "Réessayer": the first read again after a failure, else the next titles again. */
    suspend fun retry(publish: (ExplorerListPage) -> Unit) { if (state.phase == ListPhase.FAILED) load(publish) else more(publish) }

    companion object {
        /** The titles shown at first, and revealed at each step. */
        const val PAGE = 100
        const val MAX_ROWS = 2000
        private const val EMPTY_CHUNKS = 5

        /** The step of the page on a phone of [tier]: a weak phone shows half as many rows at a time. */
        fun pageSizeFor(tier: DeviceTier): Int = if (tier == DeviceTier.LOW) PAGE / 2 else PAGE
        fun maxRowsFor(profile: ExplorerProfile): Int = profile.windowRows.coerceAtMost(MAX_ROWS)
    }
}

/** What a mark at the end of a row of the page says. */
enum class ListMark { PHONE, CLOUD, PLAYING, FINDING }

/**
 * The decisions of the page of a list that need no screen: what the header counts, what plays from a row, what "Tout garder" keeps, which row
 * carries which mark. Pure and unit-tested; the matching with the library is the charts' one ([app.grappin.discover.ChartMarks]), given as [onPhone].
 */
object ExplorerListLogic {
    /**
     * "Is this title on the phone" for the rows of [kind]. A list of addresses (YouTube, SoundCloud) often names its titles "Artiste - Titre" with
     * the channel as the artist: the title is also tried split at its first " - " (the artist before it), so a file tagged with the real artist and
     * title is found too. A list read as metadata already has a clean title and artist: [onPhone] alone.
     */
    fun onPhoneFor(kind: ListKind, onPhone: (StreamTrack) -> Boolean): (StreamTrack) -> Boolean =
        if (kind == ListKind.CHART) onPhone else { t -> onPhone(t) || splitTitle(t)?.let(onPhone) == true }

    /** "Artiste - Titre" as the title of artist "Artiste", or null when the title has no such shape. */
    fun splitTitle(t: StreamTrack): StreamTrack? {
        val at = t.title.indexOf(" - ")
        if (at <= 0) return null
        val artist = t.title.substring(0, at).trim()
        val title = t.title.substring(at + 3).trim()
        if (artist.isEmpty() || title.isEmpty()) return null
        return t.copy(title = title, artists = listOf(artist))
    }

    /** The number of titles read that are already files of the phone. */
    fun onPhoneCount(page: ExplorerListPage, onPhone: (StreamTrack) -> Boolean): Int = page.rows.count { onPhone(it.track) }

    /** The length of the whole list in seconds, only when it is all read and every title says its own (a partial sum would be a wrong number). */
    fun totalDurationSec(page: ExplorerListPage): Long? {
        if (!page.loaded || page.more || page.rows.isEmpty() || page.rows.any { it.durationSec <= 0 }) return null
        val sum = page.rows.sumOf { it.durationSec }
        return sum.takeIf { it > 0 }
    }

    /** The list as the chart that plays it (same address as the play button of its row, so the marks of both agree); the tracks are numbered in order. */
    fun chartOf(page: ExplorerListPage, now: Long = 0): Chart = ExplorerPlay.listChart(
        page.result,
        StreamCollection(
            if (page.isAlbum) StreamKind.ALBUM else StreamKind.PLAYLIST, StreamService.DEEZER, page.title, page.coverUrl,
            page.rows.mapIndexed { i, r -> r.track.copy(position = i + 1) }, page.owner,
        ),
        now,
    )

    /** The queue of a list played from its own addresses: every title in order (the player starts at [startIndex]); titles without an address are left out. */
    fun queueOf(page: ExplorerListPage, keepOptions: String?): List<QueueItem> =
        page.rows.filter { !it.protectedMedia }.mapNotNull { r -> r.url?.let { ExplorerPlay.streamItem(it, r.title, r.artist.ifBlank { null }, r.coverUrl, keepOptions) } }

    /** The index in [queueOf] of the row [row] (rows without an address do not count). */
    fun queueIndex(page: ExplorerListPage, row: Int): Int = page.rows.take(row.coerceIn(0, page.rows.size)).count { it.url != null && !it.protectedMedia }

    /** A title is the same one again by its address when it has one, else by its normalized title and first artist. */
    fun identity(r: ListRow): String = r.url?.let { app.grappin.dupes.UrlNormalizer.normalize(it) } ?: ChartRows.trackKey(r.track)

    /**
     * The rows "Tout garder" keeps: the titles not on the phone, not kept or being kept already, each one once (the same title twice in a list is
     * kept once). Returns the indexes of the rows, in order.
     */
    fun toKeep(page: ExplorerListPage, onPhone: (StreamTrack) -> Boolean, rows: ChartRows = ChartRows()): List<Int> {
        val seen = HashSet<String>()
        val out = ArrayList<Int>()
        page.rows.forEachIndexed { i, r ->
            if (r.protectedMedia || onPhone(r.track) || rows.isKept(r.track) || rows.isKeeping(r.track)) return@forEachIndexed
            if (seen.add(identity(r))) out += i
        }
        return out
    }

    /** The row that plays, for a list played as a chart: the chart of the page is the one the player carries. */
    fun playingOfChart(page: ExplorerListPage, playing: ChartPlaying?): Int? {
        if (page.kind != ListKind.CHART || playing == null || playing.chartUrl != ExplorerPlay.chartUrlOf(page.result)) return null
        return playing.index.takeIf { it in page.rows.indices }
    }

    /** The row that plays, for a list played from its own addresses: the title loaded by the player has the row's address. */
    fun playingOfStream(page: ExplorerListPage, pb: ExplorerPlayback): Int? {
        if (page.kind != ListKind.STREAM || !pb.loaded || pb.sourceUrl.isBlank()) return null
        val at = page.rows.indexOfFirst { r -> r.url != null && ExplorerNowPlaying.sameAddress(pb.sourceUrl, r.url) }
        return at.takeIf { it >= 0 }
    }

    /** The mark of row [i]: playing, being found, on the phone (also once kept) or only streamed. */
    fun markOf(i: Int, track: StreamTrack, onPhone: (StreamTrack) -> Boolean, rows: ChartRows, playing: Int?, pending: Int?): ListMark = when {
        i == pending -> ListMark.FINDING
        i == playing -> ListMark.PLAYING
        onPhone(track) || rows.isKept(track) -> ListMark.PHONE
        else -> ListMark.CLOUD
    }

    /**
     * The progress line of the page: only the work of this very list (another chart being played or kept elsewhere is not shown here, and the
     * "Arrêter" of the page never stops it). A list played from its own addresses has no such work.
     */
    fun workOf(page: ExplorerListPage, work: app.grappin.discover.ChartWork?): app.grappin.discover.ChartWork? =
        work?.takeIf { page.kind == ListKind.CHART && it.chartUrl == ExplorerPlay.chartUrlOf(page.result) }

    /** True when the page may offer "Tout lire" / "Tout garder": titles are shown. */
    fun canAct(page: ExplorerListPage): Boolean = page.loaded && page.rows.isNotEmpty()

    /** The key of a list row in the lazy list: the row's place (the list only grows at its end). */
    fun rowKey(i: Int): String = "r$i"
}

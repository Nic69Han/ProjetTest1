package app.grappin.explorer

import app.grappin.engine.media.MediaInfo
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NpPlaylistPage
import app.grappin.streaming.StreamCollection
import app.grappin.streaming.StreamReadException
import app.grappin.streaming.StreamTrack
import kotlinx.coroutines.CancellationException

/**
 * The titles of a Deezer album or playlist: its public metadata (title, artist, length, cover), read once by the reader the pasted links use.
 * The sound of none of them comes from Deezer: the page plays them like a chart, matched on the supported sources.
 */
class DeezerListSource(private val result: ExplorerResult, private val read: suspend (String) -> StreamCollection) : ListSource {
    override val kind: ListKind = ListKind.CHART

    override suspend fun first(): ListChunk {
        val col = try {
            read(result.url.trim())
        } catch (e: CancellationException) {
            throw e
        } catch (e: StreamReadException) {
            throw ListLoadException(if (e.reason == StreamReadException.Reason.NETWORK) ListFailure.OFFLINE else ListFailure.UNREADABLE, e)
        }
        if (col.kind.isPodcast) throw ListLoadException(ListFailure.UNREADABLE)
        if (col.tracks.isEmpty()) throw ListLoadException(ListFailure.EMPTY)
        return ListChunk(
            col.title, col.owner, col.coverUrl?.let(ExplorerUrls::safeCover) ?: result.coverUrl,
            col.tracks.mapIndexed { i, t -> ListRow(t.copy(position = i + 1)) }, null, col.declaredCount,
        )
    }

    override suspend fun next(cursor: Any): ListChunk = ListChunk()
}

/**
 * The entries of a YouTube playlist or a SoundCloud set. The extractor reads them page after page (the list opens on the first page); when it
 * cannot, the engine of the pasted links lists them at once (at most [app.grappin.engine.media.YtDlpManager.MAX_PLAYLIST_ENTRIES]). Protected entries
 * are left out, an address is on its source's official hosts only, and every title plays from its own address.
 */
class StreamListSource(
    private val result: ExplorerResult,
    private val newPipe: () -> NewPipeGateway?,
    private val info: suspend (String) -> MediaInfo,
    /** True when the phone has a connection (decides between "offline" and "could not be read" when everything failed). */
    private val online: () -> Boolean = { true },
    private val log: (String) -> Unit = {},
) : ListSource {
    override val kind: ListKind = ListKind.STREAM
    private val url = result.url.trim()

    override suspend fun first(): ListChunk {
        newPipe()?.let { np ->
            try {
                return chunkOf(np.playlistPage(url, null))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("list page: extractor failed (${e.javaClass.simpleName}), the engine of the pasted links reads it")
            }
        }
        val mi = try {
            info(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ListLoadException(if (online()) ListFailure.UNREADABLE else ListFailure.OFFLINE, e)
        }
        return ListChunk(
            mi.title.ifBlank { null }, mi.uploader, mi.thumbnail?.let(ExplorerUrls::safeCover),
            mi.entries.asSequence().mapNotNull { e -> rowOf(e.url, e.title, e.uploader, e.durationSec, e.thumbnail, e.protectedMedia) }.toList(), null, null,
        )
    }

    override suspend fun next(cursor: Any): ListChunk {
        val np = newPipe() ?: return ListChunk()
        return chunkOf(np.playlistPage(url, cursor))
    }

    private fun chunkOf(p: NpPlaylistPage): ListChunk = ListChunk(
        p.name, p.uploader, p.thumbnail?.let(ExplorerUrls::safeCover),
        p.entries.asSequence().mapNotNull { e -> rowOf(e.url, e.title, e.uploader, e.durationSec, e.thumbnail, e.protectedMedia) }.toList(),
        p.next, p.streamCount.takeIf { it > 0 }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt(),
    )

    private fun rowOf(address: String, title: String, uploader: String?, durationSec: Long?, thumbnail: String?, protectedMedia: Boolean = false): ListRow? {
        val u = address.trim()
        if (!ExplorerUrls.isOfficial(result.source, u) || title.isBlank()) return null
        return ListRow(
            StreamTrack(title = title.trim(), artists = listOfNotNull((uploader ?: result.subtitle)?.trim()?.ifEmpty { null }), durationMs = (durationSec ?: 0) * 1000, coverUrl = ExplorerUrls.safeCover(thumbnail) ?: result.coverUrl),
            u, protectedMedia,
        )
    }
}

/** The source of the page of [r]: a Deezer list is read as metadata, any other list from its own entries. Null when the result has no address on an official host. */
object ExplorerListSources {
    fun kindOf(r: ExplorerResult): ListKind? = when (ExplorerPlay.pathOf(r)) {
        ExplorerPlay.Path.DEEZER_LIST -> ListKind.CHART
        ExplorerPlay.Path.STREAM_LIST -> ListKind.STREAM
        else -> null
    }
}

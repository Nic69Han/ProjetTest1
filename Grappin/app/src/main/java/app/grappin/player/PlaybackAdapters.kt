package app.grappin.player

import app.grappin.analytics.Analytics
import app.grappin.data.DownloadEntity
import app.grappin.data.PlayerDao
import app.grappin.engine.LiveProgress
import app.grappin.engine.MediaProgress
import app.grappin.journal.Journal
import app.grappin.journal.JournalEvents
import app.grappin.journal.JournalLevel
import app.grappin.journal.JournalTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** The downloads of the app as the player sees them (the [DownloadLinkPort] adapter): the rows never leave this class. */
class DownloadLinks(
    private val rows: Flow<List<DownloadEntity>>,
    private val live: Flow<Map<Long, LiveProgress>>,
    private val speeds: Flow<Map<Long, Long>>,
    private val media: Flow<Map<Long, MediaProgress>>,
) : DownloadLinkPort {
    // What the player shows of the download of the item playing: recomputed at the progress rate, but only published when it changes.
    override fun activeDownload(url: Flow<String?>): Flow<StreamDownload?> =
        combine(url, rows, live, speeds, media) { u, r, l, sp, md -> u?.let { StreamLink.downloadFor(it, r, l, sp, md) } }
            .distinctUntilChanged().flowOn(Dispatchers.Default)

    // The queue scan for finished downloads follows the download list only, not the byte counters; it runs off the main thread, only the result comes back.
    override val finished: Flow<Map<String, FinishedDownload>> =
        rows.distinctUntilChanged().map { StreamLink.finishedLinks(it) }.flowOn(Dispatchers.Default)
}

/** The saved places of the files, in the database (the [PlaybackPositionStore] adapter). */
class RoomPlaybackPositions(private val dao: PlayerDao) : PlaybackPositionStore {
    override suspend fun save(location: String, positionMs: Long, durationMs: Long, atMs: Long) = dao.saveState(location, positionMs, durationMs, atMs)
}

/** The anonymous counters (when the person agreed) and the lines of the journal of the player (the [PlaybackTelemetry] adapter); no new value is sent. */
object AppPlaybackTelemetry : PlaybackTelemetry {
    override fun feature(f: PlaybackFeature) = Analytics.feature(PlaybackFeatures.prop(f))

    override fun preloaded(outcome: String, ms: Long) {
        Journal.log.log(JournalLevel.INFO, JournalTag.PLAY, "Preload · next item", Journal.detail(code = outcome, ms = ms))
    }

    override fun nextItemPlaying(warmed: Boolean, ms: Long) {
        Journal.log.log(JournalLevel.INFO, JournalTag.PLAY, "Next item playing", Journal.detail(code = if (warmed) "PRELOADED" else "COLD", ms = ms))
    }

    override fun playbackError(errorCode: Int, errorCodeName: String?, stream: Boolean) = JournalEvents.playbackError(errorCode, errorCodeName, stream)
}

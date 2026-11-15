package app.grappin.ui

import app.grappin.AppContainer
import app.grappin.data.PlaylistStreamEntity
import app.grappin.player.PlaylistPlan
import app.grappin.player.StreamLocations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Saves what is played or downloaded from a streaming link as a playlist (name and cover of the source list). Its entries are the streamed
 * titles ("stream:<address>", cloud) that become files (tick) as they are downloaded. What it takes to keep a title is saved with it.
 */
internal class StreamingPlaylistStore(private val c: AppContainer, private val now: () -> Long = System::currentTimeMillis) {
    /** Creates the playlist of [plan] or updates the one made from the same link. Off the main thread. Returns its id. */
    suspend fun save(plan: PlaylistPlan, fallbackName: String): Long = withContext(Dispatchers.IO) {
        val plays = c.db.streamDao()
        for (t in plan.tracks) {
            // The same record "keep" uses, so "Keep all" finds the engine options, tags and cover of each title.
            plays.upsert(t.url, t.title, t.artist, "AUDIO", t.coverUrl, now(), t.dlKind, t.packageName, t.fileName, t.ytdlpOptions, null, null)
        }
        val rows = plan.tracks.map { PlaylistStreamEntity(0, StreamLocations.locationOf(it.url), it.title, it.artist, it.coverUrl, it.durationMs) }
        c.db.playerDao().saveStreamingPlaylist(plan.sourceUrl, plan.title.ifBlank { fallbackName }, plan.service, plan.coverUrl, rows)
    }

    /** "Keep all": queues the download of every address (the ones already downloaded or queued are skipped). Returns how many were queued. */
    suspend fun keep(urls: List<String>): Int = withContext(Dispatchers.IO) { urls.count { runCatching { c.streamKeeper.keep(it) }.getOrDefault(false) } }
}

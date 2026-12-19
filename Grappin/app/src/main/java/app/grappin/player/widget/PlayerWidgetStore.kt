package app.grappin.player.widget

import android.content.Context
import app.grappin.data.AppDatabase
import app.grappin.player.MediaKind
import app.grappin.player.MediaKinds
import app.grappin.player.PlaybackFiles
import app.grappin.player.QueueBuilder
import app.grappin.player.QueueItem
import kotlin.math.absoluteValue

/** The last media the player had loaded, kept apart so the widget can name it (and the service restart it) when nothing is loaded. */
class PlayerWidgetStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("player_widget", Context.MODE_PRIVATE)

    data class Saved(val item: QueueItem, val positionMs: Long, val durationMs: Long)

    fun save(item: QueueItem, positionMs: Long, durationMs: Long) {
        prefs.edit()
            .putLong("id", item.id).putString("location", item.location).putString("title", item.title).putString("subtitle", item.subtitle)
            .putString("kind", item.kind.name).putString("thumb", item.thumbnailUrl)
            .putLong("pos", positionMs).putLong("dur", durationMs)
            .apply()
    }

    fun saved(): Saved? {
        val location = prefs.getString("location", null)?.takeIf { it.isNotBlank() } ?: return null
        val kind = MediaKind.entries.firstOrNull { it.name == prefs.getString("kind", null) } ?: MediaKind.AUDIO
        val item = QueueItem(
            id = prefs.getLong("id", 0), location = location, title = prefs.getString("title", "").orEmpty(),
            subtitle = prefs.getString("subtitle", "").orEmpty(), kind = kind, thumbnailUrl = prefs.getString("thumb", null),
        )
        return Saved(item, prefs.getLong("pos", 0), prefs.getLong("dur", 0))
    }
}

/** What "resume" plays: the item, where it starts, and the texts of the widget. */
data class ResumeTarget(val item: QueueItem, val startMs: Long) {
    val last: LastPlayed get() = LastPlayed(item.title, item.subtitle, startMs)
}

object PlayerWidgetResume {
    /**
     * The media the widget offers to resume: the last one the player had loaded, else the last one in the saved positions (an upgrade
     * from a version that did not record it). The position comes from the saved positions the rest of the app uses. Null when nothing
     * was ever played or the file is gone. Runs blocking I/O: call it off the main thread.
     */
    suspend fun resolve(context: Context, db: AppDatabase, store: PlayerWidgetStore, resumeEnabled: Boolean): ResumeTarget? {
        val saved = store.saved()
        val dao = db.playerDao()
        val item = saved?.item ?: run {
            val st = dao.lastPlayedState() ?: return null
            val d = db.downloadDao().bySavedUri(st.location)
            (d?.let { QueueBuilder.toItem(it) }) ?: fallbackItem(st.location)
        }
        if (!PlaybackFiles.exists(context, item.location)) return null
        val state = dao.stateOf(item.location)
        val pos = state?.positionMs ?: saved?.takeIf { it.item.location == item.location }?.positionMs ?: 0L
        val dur = state?.durationMs ?: saved?.takeIf { it.item.location == item.location }?.durationMs ?: 0L
        return ResumeTarget(item, PlayerWidgetLogic.resumeAt(pos, dur, resumeEnabled))
    }

    /** A file known only by its location (found on disk, no download row): the title is its file name. */
    private fun fallbackItem(location: String): QueueItem {
        val name = location.substringBefore('?').substringAfterLast('/').ifBlank { location }
        val kind = MediaKinds.of(name, null) ?: MediaKind.AUDIO
        return QueueItem(-(location.hashCode().toLong().absoluteValue + 1), location, MediaKinds.displayTitle(name), "", kind, null)
    }
}

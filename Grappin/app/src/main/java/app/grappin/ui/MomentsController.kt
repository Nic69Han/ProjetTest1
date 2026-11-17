package app.grappin.ui

import android.app.Application
import android.content.Intent
import app.grappin.R
import app.grappin.data.PlaybackStateEntity
import app.grappin.library.LibraryEntry
import app.grappin.moments.EndCard
import app.grappin.moments.MomentClusters
import app.grappin.moments.MomentJobs
import app.grappin.moments.MomentMusic
import app.grappin.moments.MomentPicker
import app.grappin.moments.MomentSources
import app.grappin.moments.MomentStore
import app.grappin.moments.MomentTitles
import app.grappin.moments.MomentsFolder
import app.grappin.moments.MusicSource
import app.grappin.moments.RenderPlan
import app.grappin.moments.RenderState
import app.grappin.moments.TimelinePlanner
import app.grappin.moments.TitleWords
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Moments: the suggestions (computed off the main thread from the library, so they follow the Sources settings), the films already made,
 * the render job and the share. Everything stays on the phone; the only thing that leaves it is a film the person shares.
 */
class MomentsController(
    private val app: Application,
    private val entries: StateFlow<List<LibraryEntry>>,
    private val favourites: StateFlow<Set<String>>,
    private val positions: StateFlow<Map<String, PlaybackStateEntity>>,
    private val store: MomentStore,
    private val scope: CoroutineScope,
    private val onFilmSaved: () -> Unit,
    private val onShared: () -> Unit,
) {
    private val version = MutableStateFlow(0)

    val data: StateFlow<MomentsData> = combine(entries, favourites, positions, version) { e, f, p, _ -> build(e, f, p) }
        .distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), MomentsData())

    val render: StateFlow<RenderState> = MomentJobs.state(app).stateIn(scope, SharingStarted.WhileSubscribed(5000), RenderState.Idle)

    init {
        // A film that is done: the library looks again, so that it is listed and can be played.
        scope.launch { render.map { (it as? RenderState.Done)?.location }.distinctUntilChanged().collect { if (it != null) { version.value++; onFilmSaved() } } }
    }

    private fun locale(): Locale = app.resources.configuration.locales[0] ?: Locale.getDefault()

    private fun words() = TitleWords(
        yearAgo = app.getString(R.string.moments_year_ago),
        weekend = { app.getString(R.string.moments_weekend, it) },
        trip = { app.getString(R.string.moments_trip, it) },
    )

    private fun build(all: List<LibraryEntry>, favourites: Set<String>, positions: Map<String, PlaybackStateEntity>): MomentsData {
        val now = System.currentTimeMillis()
        val byLocation = all.associateBy { it.location }
        val hidden = store.hidden()
        val played = positions.mapValues { it.value.playedAt }.filterValues { it > 0 }
        val choices = MomentMusic.rank(all, favourites, played)
        val cards = MomentClusters.suggest(MomentSources.items(all), now, hidden).map { m ->
            val picked = MomentPicker.pick(m)
            val source = musicFor(m.id, all, choices.map { it.entry }, favourites, played)
            val covers = picked.sortedByDescending { it.score }.mapNotNull { byLocation[it.item.location] }.take(3)
            val musicMs = (source as? MusicSource.Track)?.let { t -> byLocation[t.location]?.durationMs?.takeIf { it > 0 } }
            MomentCard(
                m.id, MomentTitles.title(m, locale(), words()), MomentTitles.subtitle(m, locale()), covers,
                (TimelinePlanner.plan(picked, musicMs).totalMs / 1000).toInt(), m.photoCount, m.videoCount, m.kind, source, m.items.size,
            )
        }
        val films = all.filter(MomentsFolder::isFilm).sortedByDescending { it.addedAt }
        return MomentsData(cards, films, choices)
    }

    private fun musicFor(id: String, all: List<LibraryEntry>, ranked: List<LibraryEntry>, favourites: Set<String>, played: Map<String, Long>): MusicSource {
        val chosen = store.music(id)
        if (chosen == "calm") return MusicSource.Calm
        if (chosen != null) all.firstOrNull { it.location == chosen && MomentMusic.eligible(it) }?.let { return MusicSource.Track(it.location, it.title, it.artist) }
        return MomentMusic.choose(all, favourites, played)
    }

    /** "Créer le film": plans the film of this moment and books the render job. */
    fun make(momentId: String) {
        val card = data.value.suggestions.firstOrNull { it.id == momentId } ?: return
        // One film at a time: a job that is waiting or running for another moment is never replaced.
        if (busyWithOther(render.value, momentId)) return
        scope.launch(Dispatchers.IO) {
            val all = entries.value
            val moment = MomentClusters.suggest(MomentSources.items(all), System.currentTimeMillis(), store.hidden()).firstOrNull { it.id == momentId } ?: return@launch
            val picked = MomentPicker.pick(moment)
            if (picked.isEmpty()) return@launch
            val musicMs = (card.music as? MusicSource.Track)?.let { t -> all.firstOrNull { it.location == t.location }?.durationMs?.takeIf { it > 0 } }
            val timeline = TimelinePlanner.plan(picked, musicMs)
            MomentJobs.start(app, RenderPlan(moment.id, card.title, timeline, card.music))
        }
    }

    fun cancel() = MomentJobs.cancel(app)

    companion object {
        /** True when a job is queued or running for a moment other than [momentId]. */
        fun busyWithOther(state: RenderState, momentId: String): Boolean = when (state) {
            is RenderState.Running -> state.momentId != momentId
            is RenderState.Queued -> state.momentId != momentId
            else -> false
        }
    }

    /** "Plus tard": the suggestion goes away. */
    fun dismiss(momentId: String) { scope.launch(Dispatchers.IO) { store.hide(momentId); version.value++ } }

    /** The music of a moment: a track of the library, or null for the calm default. */
    fun setMusic(momentId: String, location: String?) { scope.launch(Dispatchers.IO) { store.setMusic(momentId, location ?: "calm"); version.value++ } }

    /** The share sheet with the film, a short line and the link; Grappin's own invitation counter learns that something was shared. */
    fun share(ctx: android.content.Context, film: LibraryEntry) {
        val send = Intent(Intent.ACTION_SEND).setType(MomentsFolder.MIME)
            .putExtra(Intent.EXTRA_STREAM, runCatching { FileActions.toUri(ctx, film.location) }.getOrElse { return })
            .putExtra(Intent.EXTRA_TEXT, EndCard.shareText(ctx.getString(R.string.moments_made_with)))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(send, ctx.getString(R.string.moments_share_chooser)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (runCatching { ctx.startActivity(chooser) }.isSuccess) onShared()
    }
}

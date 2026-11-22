package app.grappin.ui

import android.app.Application
import app.grappin.data.PlaybackStateEntity
import app.grappin.library.DiscoverCovers
import app.grappin.library.DiscoverCoversLoader
import app.grappin.library.HomeLogic
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.player.PlayerState
import app.grappin.reader.ReaderSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the home page draws, computed off the main thread and published only when it really changed. */
class HomeController(
    app: Application,
    entries: StateFlow<List<LibraryEntry>>,
    counts: StateFlow<Map<LibraryType, Int>>,
    positions: StateFlow<Map<String, PlaybackStateEntity>>,
    poster: StateFlow<BookResume?>,
    readerSettings: StateFlow<ReaderSettings>,
    player: StateFlow<PlayerState>,
    moments: StateFlow<MomentsData>,
    render: StateFlow<app.grappin.moments.RenderState>,
    private val scope: CoroutineScope,
) {
    private val region = app.discoverRegion()

    /** The few fields of the player that the music card shows: a position tick must not rebuild the page. */
    private data class Now(val loaded: Boolean, val video: Boolean, val playing: Boolean, val title: String, val subtitle: String, val thumbnail: String?, val location: String)

    private val now = player.let { p -> kotlinx.coroutines.flow.flow { p.collect { emit(Now(it.loaded, it.isVideo, it.isPlaying, it.title, it.subtitle, it.thumbnailUrl, it.location)) } } }
        .distinctUntilChanged()

    private val library = combine(entries, counts, positions) { e, c, pos -> Triple(e, c, pos) }
    private val reading = combine(poster, readerSettings, now) { book, rs, n -> Triple(book, rs, n) }

    private val momentsPart = combine(moments, render) { m, r -> m to r }
    val data: StateFlow<HomeData> = combine(library, reading, momentsPart) { (e, c, pos), (book, rs, n), (m, r) -> build(e, c, pos, book, rs, n, m, r) }.distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), HomeData(chartsRegion = region))

    private val filesDir = app.filesDir
    private val language = (app.resources.configuration.locales[0] ?: java.util.Locale.getDefault()).language
    private val _covers = kotlinx.coroutines.flow.MutableStateFlow(DiscoverCovers())
    /** The pictures of the "Discover" cards, from what the Explorer already keeps on the phone. */
    val covers: StateFlow<DiscoverCovers> = _covers

    /** The home page opens: the pictures are read again (the Explorer may have found new ones since). Off the main thread. */
    fun refreshCovers() {
        scope.launch(Dispatchers.IO) {
            val c = runCatching { DiscoverCoversLoader.load(filesDir, language) }.getOrNull() ?: return@launch
            if (c != _covers.value) _covers.value = c
        }
    }

    private fun build(entries: List<LibraryEntry>, counts: Map<LibraryType, Int>, positions: Map<String, PlaybackStateEntity>, book: BookResume?, rs: ReaderSettings, n: Now, m: MomentsData, r: app.grappin.moments.RenderState): HomeData {
        val last = HomeLogic.lastMusic(entries, positions)
        val music = when {
            n.loaded && !n.video -> MusicCard(n.title, n.subtitle, n.thumbnail, n.playing, 0f, loaded = true, location = n.location)
            last != null -> {
                val s = positions[last.location]
                MusicCard(last.title, last.artist ?: last.folder, last.thumbnailUrl, false, if (s != null && s.durationMs > 0) (s.positionMs.toFloat() / s.durationMs).coerceIn(0f, 1f) else 0f, loaded = false, location = last.location)
            }
            else -> null
        }
        val t = System.currentTimeMillis()
        return HomeData(
            total = entries.size, counts = counts,
            resume = (app.grappin.library.ResumeBookLogic.slot(entries, positions, t) as? app.grappin.library.ResumeSlot.Media)?.pick,
            book = book, bookTheme = rs.theme, music = music,
            canFlow = (counts[LibraryType.MUSIC] ?: 0) > 0, souvenirs = HomeLogic.souvenirs(entries, t),
            recent = HomeLogic.recentlyAdded(entries), chartsRegion = region,
            moment = m.suggestions.firstOrNull(), momentRender = r, hasMoments = m.suggestions.isNotEmpty() || m.films.isNotEmpty(),
        )
    }
}

private fun Application.discoverRegion() =
    app.grappin.discover.ChartRegion.forCountry((resources.configuration.locales[0] ?: java.util.Locale.getDefault()).country)

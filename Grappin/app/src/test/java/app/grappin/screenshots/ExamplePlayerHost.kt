package app.grappin.screenshots

import androidx.media3.common.Player
import app.grappin.data.PlaybackStateEntity
import app.grappin.player.FavoriteEntry
import app.grappin.player.LibraryItem
import app.grappin.player.LibraryTabs
import app.grappin.player.LibraryView
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerProgress
import app.grappin.player.PlayerState
import app.grappin.player.QueueEntry
import app.grappin.player.Repeat
import app.grappin.player.ResumeInfo
import app.grappin.player.SleepTimer
import app.grappin.player.TrackChoices
import app.grappin.ui.PlayerHost
import app.grappin.ui.PlaylistView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A player that is "playing" the first example track; every action does nothing. The lists are built by the real library logic. */
class ExamplePlayerHost private constructor(
    state: PlayerState, prefs: PlayerPrefs, sleep: SleepTimer, search: String, pos: Map<String, PlaybackStateEntity>,
    override val playerQueue: StateFlow<List<QueueEntry>>,
    override val playerDownload: StateFlow<app.grappin.player.StreamDownload?> = MutableStateFlow(null),
    progress: PlayerProgress = PlayerProgress(positionMs = 1_450_000, durationMs = ExampleData.library[0].durationMs, bufferedMs = 0),
) : PlayerHost {
    override val playerState: StateFlow<PlayerState> = MutableStateFlow(state)
    override val playerProgress: StateFlow<PlayerProgress> = MutableStateFlow(progress)
    override val playerSleep: StateFlow<SleepTimer> = MutableStateFlow(sleep)
    override val playerTracks: StateFlow<TrackChoices> = MutableStateFlow(TrackChoices())
    override val playerPrefs: StateFlow<PlayerPrefs> = MutableStateFlow(prefs)
    override val playerSurface: StateFlow<Player?> = MutableStateFlow(null)
    override val libraryView: StateFlow<LibraryView> = MutableStateFlow(LibraryTabs.view(ExampleData.library, prefs, search, pos))
    override val librarySearch: StateFlow<String> = MutableStateFlow(search)
    override val continueVideo: StateFlow<ResumeInfo?> = MutableStateFlow(LibraryTabs.continueVideo(ExampleData.library, pos))
    override val resumeAudio: StateFlow<ResumeInfo?> = MutableStateFlow(LibraryTabs.resumeAudio(ExampleData.library, pos))
    override val recents: StateFlow<List<LibraryItem>> = MutableStateFlow(LibraryTabs.recents(ExampleData.library, pos))
    override val favoriteLocations: StateFlow<Set<String>> = MutableStateFlow(ExampleData.favorites.map { it.location }.toSet())
    override val favoriteItems: StateFlow<List<FavoriteEntry>> = MutableStateFlow(ExampleData.favorites.map { FavoriteEntry(it.location, it) })
    override val playlists: StateFlow<List<PlaylistView>> = MutableStateFlow(
        listOf(
            PlaylistView(1, "Focus Mix", ExampleData.playlist.map { it.location }, ExampleData.playlist),
            PlaylistView(2, "Road trip", listOf(ExampleData.library[2].location, ExampleData.library[4].location), listOf(ExampleData.library[2], ExampleData.library[4])),
        ),
    )
    override val positions: StateFlow<Map<String, PlaybackStateEntity>> = MutableStateFlow(pos)

    companion object {
        /** The example track streamed (cloud); with [download] it is also being downloaded (two-level bar), else "Keep" is offered. */
        fun streaming(download: app.grappin.player.StreamDownload?): ExamplePlayerHost {
            val base = nowPlaying()
            val st = base.playerState.value.copy(
                mediaId = -42, location = app.grappin.player.StreamLocations.locationOf("https://example.test/a"),
                source = app.grappin.player.PlaySource.STREAM, sourceUrl = "https://example.test/a",
            )
            val q = base.playerQueue.value.mapIndexed { i, e -> e.copy(stream = i % 2 == 1) }
            return ExamplePlayerHost(
                st, PlayerPrefs(), SleepTimer(), "", ExampleData.positions, MutableStateFlow(q), MutableStateFlow(download),
                PlayerProgress(positionMs = 62_000, durationMs = ExampleData.library[0].durationMs.coerceAtLeast(200_000)),
            )
        }

        val idleState = PlayerState()

        fun nowPlaying(playing: Boolean = true, prefs: PlayerPrefs = PlayerPrefs(), sleep: SleepTimer = SleepTimer(), search: String = "", loaded: Boolean = true, positions: Map<String, PlaybackStateEntity> = ExampleData.positions): ExamplePlayerHost {
            val t = ExampleData.library[0]
            val lib = ExampleData.library
            // The queue is the library rotated so that the example track is the third entry: "up next" is the entry after it.
            val order = listOf(lib[5], lib[6], lib[0], lib[2], lib[4], lib[3], lib[1])
            return ExamplePlayerHost(
                if (!loaded) PlayerState() else PlayerState(
                    loaded = true, mediaId = t.id, title = t.title, subtitle = t.subtitle, isVideo = false, thumbnailUrl = t.thumbnailUrl,
                    isPlaying = playing, hasPrevious = true, hasNext = true, repeat = Repeat.ALL, shuffle = true, index = 2, count = 7, location = t.location,
                ),
                prefs, sleep, search, positions,
                MutableStateFlow(order.mapIndexed { i, e -> QueueEntry(i, e.id, e.title, e.subtitle, e.kind == app.grappin.player.MediaKind.VIDEO, e.thumbnailUrl) }),
            )
        }
    }
}

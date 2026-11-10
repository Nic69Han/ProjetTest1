package app.grappin.screenshots

import androidx.media3.common.Player
import app.grappin.data.PlaybackStateEntity
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerProgress
import app.grappin.player.PlayerState
import app.grappin.player.Repeat
import app.grappin.player.SleepTimer
import app.grappin.player.TrackChoices
import app.grappin.ui.LibraryView
import app.grappin.ui.PlayerHost
import app.grappin.ui.PlaylistView
import app.grappin.ui.ResumeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A player that is "playing" the first example track; every action does nothing. */
class ExamplePlayerHost private constructor(state: PlayerState) : PlayerHost {
    override val playerState: StateFlow<PlayerState> = MutableStateFlow(state)
    override val playerProgress: StateFlow<PlayerProgress> = MutableStateFlow(PlayerProgress(positionMs = 1_450_000, durationMs = ExampleData.library[0].durationMs, bufferedMs = 0))
    override val playerSleep: StateFlow<SleepTimer> = MutableStateFlow(SleepTimer())
    override val playerTracks: StateFlow<TrackChoices> = MutableStateFlow(TrackChoices())
    override val playerPrefs: StateFlow<PlayerPrefs> = MutableStateFlow(PlayerPrefs())
    override val playerSurface: StateFlow<Player?> = MutableStateFlow(null)
    override val libraryView: StateFlow<LibraryView> = MutableStateFlow(LibraryView(ExampleData.library, emptyList(), ExampleData.library.size))
    override val librarySearch: StateFlow<String> = MutableStateFlow("")
    override val resumeCard: StateFlow<ResumeInfo?> = MutableStateFlow(null)
    override val playlists: StateFlow<List<PlaylistView>> = MutableStateFlow(
        listOf(PlaylistView(1, "Focus Mix", ExampleData.playlist.map { it.location }, ExampleData.playlist)),
    )
    override val positions: StateFlow<Map<String, PlaybackStateEntity>> = MutableStateFlow(ExampleData.positions)

    companion object {
        val idleState = PlayerState()

        fun nowPlaying(playing: Boolean = true): ExamplePlayerHost {
            val t = ExampleData.library[0]
            return ExamplePlayerHost(
                PlayerState(
                    loaded = true, mediaId = t.id, title = t.title, subtitle = t.packageName, isVideo = false, thumbnailUrl = t.thumbnailUrl,
                    isPlaying = playing, hasPrevious = true, hasNext = true, repeat = Repeat.ALL, shuffle = true, index = 2, count = 7, location = t.location,
                ),
            )
        }
    }
}

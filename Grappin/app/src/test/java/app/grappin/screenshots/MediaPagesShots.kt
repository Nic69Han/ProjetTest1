package app.grappin.screenshots

import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.data.PlaybackStateEntity
import app.grappin.player.LibraryItem
import app.grappin.player.LibraryTab
import app.grappin.player.LibraryTabs
import app.grappin.player.LibraryView
import app.grappin.player.MediaKind
import app.grappin.player.MediaPages
import app.grappin.player.MusicGroups
import app.grappin.player.PlayerPrefs
import app.grappin.player.ResumeInfo
import app.grappin.player.StreamEntryMeta
import app.grappin.player.StreamLocations
import app.grappin.player.StreamingInfo
import app.grappin.player.StreamingPlaylists
import app.grappin.player.VideoSections
import app.grappin.ui.AlbumPage
import app.grappin.ui.ArtistPage
import app.grappin.ui.MediaHost
import app.grappin.ui.MediaPagesScreen
import app.grappin.ui.PlayerHost
import app.grappin.ui.PlaylistView
import app.grappin.ui.StreamingPlaylistPage
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test

/** A richer example library for the media pages: albums, artists, series, a started video, a streaming playlist. */
object MediaPagesData {
    private val now = System.currentTimeMillis()
    private fun song(id: Long, title: String, artist: String, album: String, art: String, sec: Long, pos: Long, ageMin: Long) = LibraryItem(
        id, "content://example/$id", title, "$title.mp3", album, MediaKind.AUDIO, "art:$art", now - ageMin * 60_000L, sec * 1000, pos, true, artist, album, artist,
    )
    private fun vid(id: Long, title: String, pkg: String, art: String, sec: Long, ageMin: Long) = LibraryItem(
        id, "content://example/$id", title, "$title.mp4", pkg, MediaKind.VIDEO, "art:$art", now - ageMin * 60_000L, sec * 1000,
    )

    val songs = listOf(
        song(1, "Intro", "Mira Vale", "Late Drive", "mix", 84, 1, 10), song(2, "Late Drive", "Mira Vale", "Late Drive", "mix", 192, 2, 11),
        song(3, "Neon Rain", "Mira Vale", "Late Drive", "mix", 185, 3, 12), song(4, "Glass Tide", "Mira Vale", "Late Drive", "mix", 211, 4, 13),
        song(5, "Slow Light", "Solenne", "Ambient Study", "aurora", 268, 1, 60), song(6, "Drift", "Solenne", "Ambient Study", "aurora", 301, 2, 61),
        song(7, "Studio Session 12", "Solenne", "Studio Sessions", "grid", 415, 1, 120), song(8, "Dunes", "Northwind", "Coastline", "dunes", 233, 1, 300),
        song(9, "Harbor", "Northwind", "Coastline", "dunes", 199, 2, 301), song(10, "Peaks", "Studio Nord", "Heights", "peaks", 250, 1, 500),
        song(11, "Weekend Mix", "Lumen Sessions", "Weekend", "ocean", 3494, 1, 700),
    )
    val videos = listOf(
        vid(21, "Ocean Timelapse 4K", "Northwind Studio", "ocean", 372, 35), vid(22, "Coastline Sketch", "Northwind Studio", "dunes", 541, 300),
        vid(23, "Drone Footage Reel", "Northwind Studio", "peaks", 224, 600), vid(24, "Tuto montage 01", "Atelier Cut", "grid", 900, 1000),
        vid(25, "Tuto montage 02", "Atelier Cut", "aurora", 840, 1010), vid(26, "Tuto montage 03", "Atelier Cut", "mix", 910, 1020),
        vid(27, "Mon voyage à Lisbonne", "Grappin", "dunes", 1500, 2000),
    )
    val library = songs + videos
    val positions = mapOf(
        videos[1].location to PlaybackStateEntity(videos[1].location, 301_000, videos[1].durationMs, now - 3_600_000L),
        videos[3].location to PlaybackStateEntity(videos[3].location, 400_000, videos[3].durationMs, now - 2 * 86_400_000L),
        songs[2].location to PlaybackStateEntity(songs[2].location, 90_000, songs[2].durationMs, now - 86_400_000L),
    )

    private fun cloud(n: Int, title: String, artist: String, art: String, sec: Long) =
        StreamingPlaylists.cloudItem(StreamEntryMeta(StreamLocations.locationOf("https://v/$n"), title, artist, "art:$art", sec * 1000))

    /** "This Is HolyBrune": 12 titles, 3 on the phone, 9 streamed. */
    val streamingItems: List<LibraryItem?> = listOf(
        songs[0], songs[1], cloud(3, "Lyon 2h du mat", "HolyBrune", "mix", 168), songs[3],
        cloud(5, "Pluie d'été", "HolyBrune", "dunes", 211), cloud(6, "Sans toi", "HolyBrune", "peaks", 224), cloud(7, "Retour", "HolyBrune", "aurora", 179),
        cloud(8, "Nuits blanches", "HolyBrune", "grid", 192), cloud(9, "Mirage", "HolyBrune", "ocean", 201),
    )
    val streamingList = PlaylistView(
        9, "This Is HolyBrune", streamingItems.map { it!!.location }, streamingItems, StreamingInfo("https://open.spotify.com/playlist/x", "SPOTIFY", "art:mix"),
    )
    val playlists = listOf(
        PlaylistView(1, "Focus Mix", listOf(songs[4], songs[5], songs[8], songs[9]).map { it.location }, listOf(songs[4], songs[5], songs[8], songs[9])),
        streamingList,
        PlaylistView(2, "Road trip", listOf(songs[1], songs[7]).map { it.location }, listOf(songs[1], songs[7])),
    )
}

/** The media host of the screenshots: the example player, with the richer library above. */
class ExampleMediaHost(
    private val base: ExamplePlayerHost, prefs: PlayerPrefs, search: String = "",
    private val lib: List<LibraryItem> = MediaPagesData.library, private val pos: Map<String, PlaybackStateEntity> = MediaPagesData.positions,
    resume: ResumeInfo? = null,
) : MediaHost, PlayerHost by base {
    override val playerPrefs: StateFlow<PlayerPrefs> = MutableStateFlow(prefs)
    override val libraryView: StateFlow<LibraryView> = MutableStateFlow(LibraryTabs.view(lib, prefs, search, pos))
    override val librarySearch: StateFlow<String> = MutableStateFlow(search)
    override val positions: StateFlow<Map<String, PlaybackStateEntity>> = MutableStateFlow(pos)
    override val resumeAudio: StateFlow<ResumeInfo?> = MutableStateFlow(resume)
    override val recents: StateFlow<List<LibraryItem>> = MutableStateFlow(LibraryTabs.recents(lib, pos))
    override val favoriteLocations: StateFlow<Set<String>> = MutableStateFlow(lib.take(2).map { it.location }.toSet())
    override val favoriteItems: StateFlow<List<app.grappin.player.FavoriteEntry>> = MutableStateFlow(lib.take(3).map { app.grappin.player.FavoriteEntry(it.location, it) })
    override val playlists: StateFlow<List<PlaylistView>> = MutableStateFlow(if (lib === MediaPagesData.library) MediaPagesData.playlists else emptyList())
    override val musicGroups: StateFlow<MusicGroups> = MutableStateFlow(MediaPages.musicGroups(lib))
    override val videoSections: StateFlow<VideoSections> = MutableStateFlow(MediaPages.videoSections(lib, pos))
}

/** Music, Videos and Lists pages, an album, an artist and a streaming playlist. Not exported to marketing/screens. */
class MediaPagesShots {
    private fun config(dark: Boolean, locale: String = "en") = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun page(tab: LibraryTab, dark: Boolean = true, locale: String = "en") {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            val player = remember { ExamplePlayerHost.nowPlaying(true) }
            val host = remember { ExampleMediaHost(player, PlayerPrefs(tab = tab)) }
            ShotFrame(dark, 1, 3, miniPlayer = player) { MediaPagesScreen(host, Modifier, onBack = {}, onSettings = {}, onSearch = {}) }
        }
    }

    @Test fun music_dark() = page(LibraryTab.MUSIC)
    @Test fun music_light() = page(LibraryTab.MUSIC, dark = false)
    @Test fun music_fr() = page(LibraryTab.MUSIC, locale = "fr")
    @Test fun videos_dark() = page(LibraryTab.VIDEOS)
    @Test fun videos_light() = page(LibraryTab.VIDEOS, dark = false)
    @Test fun lists_dark() = page(LibraryTab.LISTS)

    private fun full(dark: Boolean = true, content: @androidx.compose.runtime.Composable (ExampleMediaHost) -> Unit) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            val player = remember { ExamplePlayerHost.nowPlaying(true) }
            val host = remember { ExampleMediaHost(player, PlayerPrefs()) }
            ShotFrame(dark, null) { content(host) }
        }
    }

    @Test fun album_dark() = full { h -> AlbumPage(h, h.musicGroups.value.albums.first { it.name == "Late Drive" }, onBack = {}) }
    @Test fun album_light() = full(false) { h -> AlbumPage(h, h.musicGroups.value.albums.first { it.name == "Late Drive" }, onBack = {}) }
    @Test fun artist_dark() = full { h -> ArtistPage(h, h.musicGroups.value.artists.first { it.name == "Mira Vale" }, onBack = {}) }
    @Test fun streaming_playlist_dark() = full { h -> StreamingPlaylistPage(h, MediaPagesData.streamingList, onBack = {}) }
    @Test fun streaming_playlist_light() = full(false) { h -> StreamingPlaylistPage(h, MediaPagesData.streamingList, onBack = {}) }

    @Test fun grid_with_empty_tiles_dark() {
        rule.unsafeUpdateConfig(config(true))
        rule.snapshot {
            ShotFrame(true, 1) {
                app.grappin.ui.LibraryGridContent(
                    mapOf(app.grappin.library.LibraryType.MUSIC to 128, app.grappin.library.LibraryType.VIDEOS to 14), emptyList(), emptyMap(), object : app.grappin.ui.GridActions {},
                )
            }
        }
    }

    @Test fun empty_books_dark() {
        rule.unsafeUpdateConfig(config(true))
        rule.snapshot {
            ShotFrame(true, 1) {
                androidx.compose.foundation.layout.Box(Modifier.padding(top = 80.dp)) {
                    app.grappin.ui.EmptyShelf(app.grappin.library.LibraryType.BOOKS, androidx.compose.ui.res.stringResource(app.grappin.R.string.books_empty), Modifier.padding(24.dp))
                }
            }
        }
    }
}

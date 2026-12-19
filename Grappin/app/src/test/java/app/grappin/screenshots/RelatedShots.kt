package app.grappin.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.Related
import app.grappin.library.RelatedIndex
import app.grappin.player.LibraryItem
import app.grappin.player.MediaKind
import app.grappin.player.PlayerPrefs
import app.grappin.ui.AlbumPage
import app.grappin.ui.FullPlayer
import app.grappin.ui.LocalArtworkResolver
import app.grappin.ui.LocalWaveformProvider
import app.grappin.ui.MediaHost
import app.grappin.ui.PlayerHost
import app.grappin.ui.RelatedSection
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test

/** "Aussi dans ta bibliothèque" in the music player, on an album page and as in the design (concert, clip, interview). */
class RelatedShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private var next = 900L
    private fun entry(title: String, type: LibraryType, artist: String? = null, folder: String = "", sec: Long = 200, art: String = "mix", file: String? = null): LibraryEntry {
        val id = next++
        return LibraryEntry(
            location = "content://example/$id", fileName = file ?: (title + if (type == LibraryType.VIDEOS) ".mp4" else ".mp3"), title = title, type = type, mime = null,
            sizeBytes = 1000, addedAt = System.currentTimeMillis() - id * 60_000L, folder = folder, mediaId = id, durationMs = sec * 1000, thumbnailUrl = "art:$art", artist = artist,
        )
    }

    private fun entryOf(i: LibraryItem) = LibraryEntry(
        location = i.location, fileName = i.fileName, title = i.title, type = if (i.kind == MediaKind.VIDEO) LibraryType.VIDEOS else LibraryType.MUSIC, mime = null,
        sizeBytes = 1000, addedAt = i.addedAt, folder = i.packageName, mediaId = i.id, durationMs = i.durationMs, thumbnailUrl = i.thumbnailUrl, artist = i.artist,
    )

    /** What the example library also holds around the songs of Mira Vale. */
    private fun extras() = listOf(
        entry("Mira Vale - Neon Rain (Clip officiel)", LibraryType.VIDEOS, null, "Mira Vale", 203, "ocean"),
        entry("Late Drive (Live at Olympia)", LibraryType.VIDEOS, null, "Mira Vale", 3300, "peaks"),
        entry("Interview Mira Vale", LibraryType.PODCASTS, null, "Studio Nord #148", 2900, "grid"),
    )

    private fun suggestions(): (List<String>) -> List<Related> {
        val entries = ExampleData.library.map(::entryOf) + MediaPagesData.songs.map(::entryOf) + extras()
        val idx = RelatedIndex.build(entries)
        return { locs -> if (locs.size == 1) idx.relatedTo(locs[0]) else idx.relatedToAll(locs) }
    }

    private class PlayerWithRelated(base: PlayerHost, private val f: (List<String>) -> List<Related>) : PlayerHost by base {
        override fun relatedTo(locations: List<String>): Flow<List<Related>> = flowOf(f(locations))
    }

    private class MediaWithRelated(base: ExampleMediaHost, private val f: (List<String>) -> List<Related>) : MediaHost by base {
        override fun relatedTo(locations: List<String>): Flow<List<Related>> = flowOf(f(locations))
    }

    private fun player(dark: Boolean) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            val host = remember { PlayerWithRelated(ExamplePlayerHost.nowPlaying(), suggestions()) }
            ShotFrame(dark, null) {
                CompositionLocalProvider(LocalArtworkResolver provides ExampleArtwork::resolve, LocalWaveformProvider provides ({ _ -> FloatArray(200) { i -> 0.3f + 0.6f * ((i * 7) % 11) / 11f } })) {
                    FullPlayer(host, onCollapse = {})
                }
            }
        }
    }

    private fun album(dark: Boolean) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            val host = remember { MediaWithRelated(ExampleMediaHost(ExamplePlayerHost.nowPlaying(true), PlayerPrefs()), suggestions()) }
            ShotFrame(dark, null) { AlbumPage(host, host.musicGroups.value.albums.first { it.name == "Late Drive" }, onBack = {}) }
        }
    }

    /** The three rows of the design: the tracks of a concert, the clip, the interview. */
    private fun design(dark: Boolean) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            val items = remember {
                val tracks = (1..9).map { entry("Titre $it", LibraryType.MUSIC, "HolyBrune", "Concert Live 2026", 240, "mix", "%02d.mp3".format(it)) }
                listOf(
                    Related(tracks.first(), app.grappin.library.Relation.SAME_CONCERT, 85, tracks),
                    Related(entry("Le clip de Lyon 2h du mat", LibraryType.VIDEOS, "HolyBrune", "", 182, "aurora"), app.grappin.library.Relation.CLIP, 100),
                    Related(entry("L'interview de HolyBrune", LibraryType.PODCASTS, null, "Studio Nord #148", 2900, "grid"), app.grappin.library.Relation.INTERVIEW, 72),
                    Related(entry("Concert Live 2026 (Live)", LibraryType.VIDEOS, "HolyBrune", "", 5040, "ocean"), app.grappin.library.Relation.LIVE, 70),
                    Related(entry("Lyon 2h du mat (Acoustic)", LibraryType.MUSIC, "HolyBrune", "Sessions", 200, "dunes"), app.grappin.library.Relation.ACOUSTIC, 60),
                )
            }
            ShotFrame(dark, null) {
                CompositionLocalProvider(LocalArtworkResolver provides ExampleArtwork::resolve) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 20.dp).padding(top = 120.dp)) { RelatedSection(items, {}, collapsedCount = 3) }
                }
            }
        }
    }

    @Test fun music_player_dark() = player(true)
    @Test fun music_player_light() = player(false)
    @Test fun album_dark() = album(true)
    @Test fun album_light() = album(false)
    @Test fun design_rows_dark() = design(true)
    @Test fun design_rows_light() = design(false)
}

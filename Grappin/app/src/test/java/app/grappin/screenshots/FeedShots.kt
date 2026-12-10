package app.grappin.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.data.ThemeMode
import app.grappin.feed.FeedChip
import app.grappin.feed.FeedHighlight
import app.grappin.feed.FeedItem
import app.grappin.feed.FeedItems
import app.grappin.feed.FeedKind
import app.grappin.feed.FeedMemory
import app.grappin.feed.FeedMusicRef
import app.grappin.feed.FeedNetwork
import app.grappin.feed.FeedState
import app.grappin.feed.MemoryAccess
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.lyrics.LyricLine
import app.grappin.ui.ArtImage
import app.grappin.ui.FeedActions
import app.grappin.ui.FeedContent
import app.grappin.ui.FeedFrame
import app.grappin.ui.FeedLyrics
import app.grappin.ui.FeedTile
import app.grappin.ui.FeedToast
import app.grappin.ui.FeedUi
import app.grappin.ui.GrappinTheme
import app.grappin.ui.HomeActions
import app.grappin.ui.HomeContent
import app.grappin.ui.HomeData
import app.grappin.ui.LocalArtworkResolver
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** The vertical feed ("Flux"): the Home tile and every kind of card, at 360 and 412 dp, dark. */
class FeedShots {
    private fun config(widthDp: Int, locale: String = "fr") = DeviceConfig.PIXEL_5.copy(
        screenWidth = widthDp * 420 / 160, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = locale, nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(412), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val video = FeedItem(id = "v1", kind = FeedKind.VIDEO, title = "Le plus beau but de la saison", subtitle = "Foot Express", coverUrl = "art:dunes", url = "https://example.org/v", durationSec = 42)
    private val song = FeedItem(id = "s1", kind = FeedKind.MUSIC, title = "Nuits blanches", subtitle = "Lou Marin", coverUrl = "art:mix", durationSec = 214)
    private val memory = FeedItems.memory("art:ocean", "Plage", FeedMemory(false, System.currentTimeMillis() - 2 * 365 * 86_400_000L, "Lisbonne", FeedMusicRef("c://s", "Nuits blanches", "Lou Marin", 214_000, 1)))
    private val lines = listOf(LyricLine(0, "On court sous les néons"), LyricLine(10_000, "Les yeux grands ouverts, la ville s'allume"), LyricLine(20_000, "Rien ne nous retient plus"), LyricLine(30_000, "On danse jusqu'au matin"))
    private val window = FeedHighlight.Window(80_000, 30_000)

    private fun ui(item: FeedItem, chip: FeedChip = FeedChip.ALL, extra: (FeedUi) -> FeedUi = { it }) =
        extra(FeedUi(state = FeedState(chip = chip, items = listOf(item, video.copy(id = "v2")), index = 0), loading = false, queueLocation = "q"))

    private fun shot(widthDp: Int, ui: FeedUi, frame: FeedFrame = FeedFrame(framed = true), locale: String = "fr", positionMs: Long = 0) {
        rule.unsafeUpdateConfig(config(widthDp, locale))
        rule.snapshot {
            GrappinTheme(ThemeMode.DARK) {
                CompositionLocalProvider(LocalArtworkResolver provides ExampleArtwork::resolve) {
                    Box(Modifier.fillMaxSize()) {
                        FeedContent(
                            ui, frame, object : FeedActions {}, Modifier.fillMaxSize(),
                            surface = { m -> ArtImage("art:dunes", null, m, ContentScale.Crop) }, progress = { 0.4f }, position = { positionMs },
                        )
                    }
                }
            }
        }
    }

    // The home tile, with the pictures of the first cards and with the gradients.
    private val now = System.currentTimeMillis()
    private fun entry(name: String) = LibraryEntry("content://x/$name", name, name.substringBefore('.'), LibraryType.MUSIC, null, 2_400_000, now, "Grappin", mediaId = name.hashCode().toLong(), durationMs = 200_000, thumbnailUrl = "art:mix")
    private fun home(widthDp: Int, tile: FeedTile) {
        rule.unsafeUpdateConfig(config(widthDp))
        rule.snapshot {
            ShotFrame(true, 1) {
                HomeContent(HomeData(1, mapOf(LibraryType.MUSIC to 12), null, null, true, emptyList(), listOf(entry("Nuits blanches.mp3")), feed = tile), object : HomeActions {}, { 0f }, null)
            }
        }
    }
    @Test fun home_tile_thumbs_360() = home(360, FeedTile(true, listOf("art:dunes", "art:mix", "art:ocean")))
    @Test fun home_tile_gradients_412() = home(412, FeedTile(true, emptyList()))

    @Test fun video_card_360() = shot(360, ui(video))
    @Test fun video_card_412() = shot(412, ui(video))
    @Test fun video_card_kept_412() = shot(412, ui(video) { it.copy(kept = setOf("v1"), toast = FeedToast(FeedToast.Kind.KEPT_VIDEOS, 1)) })
    @Test fun music_card_lyrics_360() = shot(360, ui(song) { it.copy(lyrics = FeedLyrics.Lines(lines), window = window) }, FeedFrame(framed = true), positionMs = 95_000)
    @Test fun music_card_lyrics_412() = shot(412, ui(song) { it.copy(lyrics = FeedLyrics.Lines(lines), window = window) }, FeedFrame(framed = true), positionMs = 95_000)
    @Test fun music_card_no_lyrics_412() = shot(412, ui(song, FeedChip.MUSIC) { it.copy(lyrics = FeedLyrics.None, window = window) })
    @Test fun memory_card_360() = shot(360, ui(memory, FeedChip.MEMORIES))
    @Test fun memory_card_412() = shot(412, ui(memory, FeedChip.MEMORIES))
    @Test fun permission_card_360() = shot(360, FeedUi(state = FeedState(chip = FeedChip.MEMORIES), loading = false, memoryAccess = MemoryAccess.NEEDS_PERMISSION))
    @Test fun permission_card_412() = shot(412, FeedUi(state = FeedState(chip = FeedChip.MEMORIES), loading = false, memoryAccess = MemoryAccess.NEEDS_PERMISSION))
    @Test fun error_card_360() = shot(360, ui(video) { it.copy(state = it.state.markFailed("v1")) })
    @Test fun error_card_412() = shot(412, ui(video) { it.copy(state = it.state.markFailed("v1")) })
    @Test fun loading_card_412() = shot(412, FeedUi(state = FeedState(), loading = true))
    @Test fun loading_video_card_412() = shot(412, ui(video) { it.copy(queueLocation = null) }, FeedFrame(playing = false, framed = false))
    @Test fun offline_card_412() = shot(412, FeedUi(state = FeedState(chip = FeedChip.VIDEOS), loading = false, network = FeedNetwork.OFFLINE))
    @Test fun chips_music_412() = shot(412, FeedUi(state = FeedState(chip = FeedChip.MUSIC), loading = true))
    @Test fun wifi_only_card_360() = shot(360, FeedUi(state = FeedState(chip = FeedChip.VIDEOS), loading = false, network = FeedNetwork.WIFI_ONLY))
    @Test fun music_card_pt_360() = shot(360, ui(song, FeedChip.MUSIC) { it.copy(lyrics = FeedLyrics.None, window = window) }, locale = "pt")
    @Test fun memory_card_es_360() = shot(360, ui(memory, FeedChip.MEMORIES), locale = "es")
    @Test fun video_card_talkback_360() = shot(360, ui(video), FeedFrame(framed = true, touchExploration = true))
}

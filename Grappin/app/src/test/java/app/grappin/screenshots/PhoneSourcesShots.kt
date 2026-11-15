package app.grappin.screenshots

import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.phone.FolderStat
import app.grappin.phone.Origin
import app.grappin.phone.OriginFilter
import app.grappin.phone.PhoneKind
import app.grappin.phone.PhoneScanResult
import app.grappin.phone.PhoneSources
import app.grappin.player.LibraryTab
import app.grappin.player.PlayerPrefs
import app.grappin.player.ScanRow
import app.grappin.ui.MediaHost
import app.grappin.ui.MediaPagesScreen
import app.grappin.ui.PhotoActions
import app.grappin.ui.PhotosContent
import app.grappin.ui.settings.SourcesContent
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test

/** Settings > Library > Sources, and the Grappin / Phone chips and marks of the library pages (the beta 7 mockups B7Sources and B7Origin). */
class PhoneSourcesShots {
    private fun config(dark: Boolean, locale: String) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true, "en"), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val result = PhoneScanResult(
        rows = List(1326) { ScanRow(it + 1L, "x$it.mp3", null, "Music/", 0, 0, 0, 0, null, null, null, "u$it", origin = Origin.PHONE) }, ignored = 412,
        folders = listOf(
            FolderStat("Music", music = 1240), FolderStat("DCIM/Camera", videos = 86),
            FolderStat("WhatsApp", music = 12, included = false, defaultExcluded = true), FolderStat("Recordings", music = 4, included = false, defaultExcluded = true),
        ),
    )

    private fun sources(dark: Boolean, locale: String, missing: List<PhoneKind> = emptyList(), denied: Boolean = false, s: PhoneSources = PhoneSources()) {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            ShotFrame(dark, null) {
                SourcesContent(s, result, missing, denied, photosPartial = false, onToggle = { _, _ -> }, onFolder = { _, _ -> }, onAllow = {}, onAppSettings = {}, onAdvanced = {}, onBack = {})
            }
        }
    }

    @Test fun sources_dark_fr() = sources(true, "fr")
    @Test fun sources_dark_en() = sources(true, "en")
    @Test fun sources_light_en() = sources(false, "en")
    @Test fun sources_needs_access_dark() = sources(true, "en", missing = listOf(PhoneKind.AUDIO, PhoneKind.VIDEO), denied = true)
    @Test fun sources_photos_on_dark() = sources(true, "en", s = PhoneSources(photos = true, screenshots = true))

    /** The music page of a library with files of the phone: chips under the title, marks on the rows, the summary line. */
    private fun music(dark: Boolean, locale: String, origin: OriginFilter, tab: LibraryTab = LibraryTab.MUSIC) {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            val player = remember { ExamplePlayerHost.nowPlaying(true) }
            val lib = remember {
                MediaPagesData.library.map { i -> if (i.id % 2L == 0L) i.copy(origin = Origin.PHONE) else i }
            }
            val host = remember(origin) {
                val base = ExampleMediaHost(player, PlayerPrefs(tab = tab, origin = origin), lib = lib)
                object : MediaHost by base { override val phoneResult: StateFlow<PhoneScanResult> = MutableStateFlow(result) }
            }
            ShotFrame(dark, 1, 3, miniPlayer = player) { MediaPagesScreen(host, Modifier, onBack = {}, onSettings = {}) }
        }
    }

    @Test fun origin_music_all_dark_fr() = music(true, "fr", OriginFilter.ALL)
    @Test fun origin_music_all_dark_en() = music(true, "en", OriginFilter.ALL)
    @Test fun origin_music_phone_dark_en() = music(true, "en", OriginFilter.PHONE)
    @Test fun origin_music_all_light_en() = music(false, "en", OriginFilter.ALL)
    @Test fun origin_videos_dark_en() = music(true, "en", OriginFilter.ALL, LibraryTab.VIDEOS)

    @Test fun origin_photos_dark_en() {
        rule.unsafeUpdateConfig(config(true, "en"))
        rule.snapshot {
            ShotFrame(true, 1) {
                val now = System.currentTimeMillis()
                val p = (0 until 14).map { i ->
                    LibraryEntry(
                        "content://x/p$i", "p$i.jpg", "p$i", LibraryType.PHOTOS, "image/jpeg", 2_000_000, now - i * 3L * 86_400_000L, listOf("Camera", "Pictures", "Download")[i % 3],
                        thumbnailUrl = "art:${listOf("ocean", "mix", "dunes", "grid", "aurora", "peaks")[i % 6]}", origin = Origin.PHONE,
                    )
                }
                PhotosContent(p, null, {}, object : PhotoActions {}, hasPhone = true, phoneAdded = 1326, phoneIgnored = 412)
            }
        }
    }

    /** The rows with their origin marks, and the summary line, as in the B7Origin mockup. */
    private fun rows(locale: String) {
        rule.unsafeUpdateConfig(config(true, locale))
        rule.snapshot {
            val player = remember { ExamplePlayerHost.nowPlaying(true) }
            ShotFrame(true, 1) {
                androidx.compose.runtime.CompositionLocalProvider(app.grappin.ui.LocalOriginMarks provides true) {
                    androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = 12.dp, vertical = 80.dp)) {
                        app.grappin.ui.OriginChips(OriginFilter.ALL, {}, Modifier.padding(horizontal = 8.dp))
                        MediaPagesData.songs.take(3).forEachIndexed { n, i ->
                            app.grappin.ui.MusicRow(i.copy(origin = if (n == 1) Origin.PHONE else Origin.GRAPPIN), player, false, false, null, false) {}
                        }
                        app.grappin.ui.PhoneSummaryNote(1326, 412, Modifier.padding(horizontal = 8.dp, vertical = 8.dp))
                    }
                }
            }
        }
    }

    @Test fun origin_rows_dark_fr() = rows("fr")
    @Test fun origin_rows_dark_en() = rows("en")
}

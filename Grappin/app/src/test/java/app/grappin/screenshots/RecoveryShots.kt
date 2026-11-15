package app.grappin.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.library.*
import app.grappin.ui.*
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** "Find your books and documents too?": the one-time offer on the Home after a reinstall, and the same action in the "Find your files" card. */
class RecoveryShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val now = System.currentTimeMillis()
    private fun e(name: String, type: LibraryType, ago: Long = 0, art: String? = null, dur: Long = 0) =
        LibraryEntry("content://x/$name", name, name.substringBeforeLast('.'), type, null, 2_400_000, now - ago * 86_400_000L, "Grappin", mediaId = if (type.isAudioVideo) name.hashCode().toLong() else null, durationMs = dur, thumbnailUrl = art)

    private val sample = listOf(
        e("Nuits blanches.mp3", LibraryType.MUSIC, 0, art = "art:mix", dur = 200_000), e("Harbour Drone 8K.mp4", LibraryType.VIDEOS, 2, art = "art:aurora", dur = 300_000),
        e("Lyon 2h du mat.mp3", LibraryType.MUSIC, 6, art = "art:dunes", dur = 240_000),
    )
    private val counts = mapOf(LibraryType.MUSIC to 128, LibraryType.VIDEOS to 42)

    /** The Home of a reinstall: the music and videos are back (media permission), the offer sits under the title. */
    private fun home(dark: Boolean) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            ShotFrame(dark, 1) {
                HomeContent(
                    HomeData(sample.size, counts, null, null, true, emptyList(), sample), object : HomeActions {}, { 0f }, null,
                    recovery = RecoveryActions({}, {}),
                )
            }
        }
    }

    @Test fun offer_home_dark() = home(true)
    @Test fun offer_home_light() = home(false)

    @Test fun find_files_card() {
        rule.snapshot {
            ShotFrame(true, 1) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 24.dp)) {
                    FindFilesCard(FindFiles(false, TreeAction(false) {}) {})
                }
            }
        }
    }
}

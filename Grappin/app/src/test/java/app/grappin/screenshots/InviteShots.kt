package app.grappin.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.comfort.InviteActions
import app.grappin.comfort.InviteCard
import app.grappin.comfort.InviteContent
import app.grappin.comfort.QrCode
import app.grappin.comfort.ShareLogic
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.ui.HomeActions
import app.grappin.ui.HomeContent
import app.grappin.ui.HomeData
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** "Fais découvrir Grappin": the QR page and the invitation card of the Home, in dark and light. */
class InviteShots {
    private fun config(dark: Boolean, locale: String = "fr") = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun page(dark: Boolean, locale: String = "fr") {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot { ShotFrame(dark, null) { InviteContent(QrCode.encode(ShareLogic.RELEASES_URL), {}, {}, {}, {}) } }
    }
    @Test fun page_dark() = page(true)
    @Test fun page_light() = page(false)
    @Test fun page_en_dark() = page(true, "en")

    private val now = System.currentTimeMillis()
    private fun e(name: String, type: LibraryType, ago: Long, art: String?) =
        LibraryEntry("content://x/$name", name, name.substringBeforeLast('.'), type, null, 2_400_000, now - ago * 86_400_000L, "Grappin", mediaId = name.hashCode().toLong(), durationMs = 200_000, thumbnailUrl = art)
    private val sample = listOf(e("Nuits blanches.mp3", LibraryType.MUSIC, 0, "art:mix"), e("Lyon 2h du mat.mp3", LibraryType.MUSIC, 6, "art:dunes"))

    private fun home(dark: Boolean) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            ShotFrame(dark, 1) {
                HomeContent(
                    HomeData(sample.size, mapOf(LibraryType.MUSIC to 128), null, null, true, emptyList(), sample), object : HomeActions {}, { 0f }, null,
                    invite = InviteActions({}, {}, {}),
                )
            }
        }
    }
    @Test fun card_home_dark() = home(true)
    @Test fun card_home_light() = home(false)

    @Test fun card_alone_en_light() {
        rule.unsafeUpdateConfig(config(false, "en"))
        rule.snapshot { ShotFrame(false, null) { Box(Modifier.fillMaxSize().padding(20.dp)) { InviteCard(InviteActions({}, {}, {})) } } }
    }
}

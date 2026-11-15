package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.library.DeleteTarget
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.phone.Origin
import app.grappin.ui.DeleteDialogCard
import app.grappin.ui.EntrySheetBody
import app.grappin.ui.ItemMenuEntries
import app.grappin.ui.MusicRow
import app.grappin.ui.grappin
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** "Supprimer" in the ⋮ menu of a title, in the sheet of a book / document, and its confirmation. */
class LibraryDeleteShots {
    private fun config(dark: Boolean, locale: String) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true, "fr"), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val target = DeleteTarget("content://x/a", "Weekend Mix", "Weekend Mix [aB3dE].m4a", 8_400_000, Origin.GRAPPIN, 4, 4)

    /** Popups are not captured by the screenshots: the menu's lines are drawn in a card where the popup would open. */
    private fun menu(dark: Boolean, locale: String) {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            val host = remember { ExamplePlayerHost.nowPlaying(true) }
            val tracks = ExampleData.library.filter { it.kind == app.grappin.player.MediaKind.AUDIO }
            ShotFrame(dark, 1, 0, host) {
                Box(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                        tracks.forEach { t -> MusicRow(t, host, false, false, null, false) {} }
                    }
                    Surface(Modifier.align(Alignment.TopEnd).padding(top = 150.dp, end = 24.dp).width(240.dp), shape = RoundedCornerShape(12.dp), color = grappin.card, shadowElevation = 8.dp) {
                        Column(Modifier.padding(vertical = 8.dp)) { ItemMenuEntries({}, tracks[1], host, false, false, null, false) {} }
                    }
                }
            }
        }
    }

    private fun dialog(dark: Boolean, locale: String, t: DeleteTarget = target) {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            ShotFrame(dark, null) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f))) {
                    DeleteDialogCard(t, {}, {}, Modifier.align(Alignment.Center).padding(horizontal = 24.dp).widthIn(max = 560.dp))
                }
            }
        }
    }

    private fun sheet(dark: Boolean, locale: String) {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            ShotFrame(dark, null) {
                val d = LibraryEntry("content://x/r", "Rapport annuel 2025.pdf", "Rapport annuel 2025", LibraryType.DOCUMENTS, null, 3_200_000, 0, "Grappin")
                Box(Modifier.fillMaxSize()) { EntrySheetBody(d, 46, onShelf = {}, onOpen = {}, onShare = {}, onDelete = {}) }
            }
        }
    }

    @Test fun menu_dark_fr() = menu(true, "fr")
    @Test fun menu_light_en() = menu(false, "en")
    @Test fun dialog_dark_fr() = dialog(true, "fr")
    @Test fun dialog_light_en() = dialog(false, "en")
    @Test fun dialog_phone_dark_fr() = dialog(true, "fr", target.copy(origin = Origin.PHONE))
    @Test fun sheet_dark_fr() = sheet(true, "fr")
}

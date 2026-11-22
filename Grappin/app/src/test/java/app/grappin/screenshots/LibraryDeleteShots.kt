package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import app.grappin.library.DeletePlan
import app.grappin.library.LibrarySelection
import app.grappin.library.SelectionState
import app.grappin.ui.BarAction
import app.grappin.ui.DeleteConfirmBody
import app.grappin.ui.DeletePhoneBody
import app.grappin.ui.EntryArt
import app.grappin.ui.LibGlyphs
import app.grappin.ui.LocalSelection
import app.grappin.ui.SelectionActionBar
import app.grappin.ui.SelectionController
import app.grappin.ui.SelectionTopBar
import app.grappin.ui.pickable
import app.grappin.ui.selectMark
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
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

    // ---- the three screens of the multi-selection delete (mockups B8xDelSelect, B8xDelConfirm, B8xDelPhone)

    private val arts = listOf("art:mix", "art:dunes", "art:ocean", "art:aurora", "art:grid", "art:peaks")
    private fun tile(i: Int, origin: Origin) = LibraryEntry(
        "content://x/t$i", "Titre $i.mp3", "Titre $i", LibraryType.MUSIC, null, 68_000_000, 0, "", mediaId = i.toLong(), durationMs = 200_000,
        thumbnailUrl = arts[(i - 1) % arts.size], origin = origin,
    )
    private val tiles = (1..12).map { tile(it, if (it in setOf(1, 5, 9)) Origin.PHONE else Origin.GRAPPIN) }

    private fun targets(n: Int, origin: Origin) = (1..n).map { DeleteTarget("content://x/$origin$it", "Titre $it", "Titre $it.mp3", 68_000_000, origin, it.toLong(), it.toLong()) }

    private fun selectionScreen(dark: Boolean, locale: String) {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            val sel = remember { SelectionController(SelectionState(setOf(2, 3, 6, 7, 10).map { tiles[it - 1].location }.toCollection(LinkedHashSet()), true)) }
            ShotFrame(dark, null) {
                CompositionLocalProvider(LocalSelection provides sel) {
                    Box(Modifier.fillMaxSize()) {
                        Column(Modifier.fillMaxSize()) {
                            SelectionTopBar(sel.count, {}, {})
                            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                for (row in tiles.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    for (e in row) {
                                        val ids = listOf(e.location)
                                        Column(Modifier.weight(1f).pickable(ids, onClick = {})) {
                                            EntryArt(e, Modifier.fillMaxWidth().aspectRatio(1f).selectMark(ids, RoundedCornerShape(14.dp)), RoundedCornerShape(14.dp))
                                            Text(e.title, color = grappin.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                                            Text(if (e.origin == Origin.PHONE) "Téléphone" else "Grappin", color = grappin.muted, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                        SelectionActionBar(
                            listOf(BarAction(LibGlyphs.Share, "Partager") {}, BarAction(LibGlyphs.Plus, "Playlist") {}, BarAction(LibGlyphs.Trash, "Supprimer", destructive = true) {}),
                            Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
    }

    private fun sheetOver(dark: Boolean, locale: String, body: @androidx.compose.runtime.Composable () -> Unit) {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            ShotFrame(dark, null) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f))) {
                    Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp), color = grappin.card) {
                        Column { Box(Modifier.padding(top = 12.dp, bottom = 16.dp).align(Alignment.CenterHorizontally).size(width = 40.dp, height = 5.dp).background(Color(0xFF3A3E4C), RoundedCornerShape(3.dp))); body() }
                    }
                }
            }
        }
    }

    private fun confirm(dark: Boolean, locale: String, n: Int = 5, playing: Boolean = false) = sheetOver(dark, locale) {
        val g = targets(n, Origin.GRAPPIN)
        DeleteConfirmBody(DeletePlan(g, emptyList(), playing = g.first().takeIf { playing }), {}, {})
    }

    private fun phone(dark: Boolean, locale: String, ticked: Boolean) = sheetOver(dark, locale) {
        DeletePhoneBody(DeletePlan(emptyList(), targets(3, Origin.PHONE)), ticked, {}, {}, {})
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
    @Test fun select_dark_fr() = selectionScreen(true, "fr")
    @Test fun select_light_en() = selectionScreen(false, "en")
    @Test fun confirm_dark_fr() = confirm(true, "fr")
    @Test fun confirm_light_en() = confirm(false, "en")
    @Test fun confirm_playing_dark_fr() = confirm(true, "fr", 1, playing = true)
    @Test fun phone_dark_fr() = phone(true, "fr", ticked = false)
    @Test fun phone_ticked_dark_fr() = phone(true, "fr", ticked = true)
    @Test fun phone_light_en() = phone(false, "en", ticked = false)
    @Test fun sheet_dark_fr() = sheet(true, "fr")
}

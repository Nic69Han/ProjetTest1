package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.journal.JournalEntry
import app.grappin.journal.JournalFilter
import app.grappin.journal.JournalKeys
import app.grappin.journal.JournalLevel
import app.grappin.journal.JournalTag
import app.grappin.journal.JournalText
import app.grappin.ui.JournalActions
import app.grappin.ui.JournalContent
import app.grappin.ui.JournalUiState
import app.grappin.ui.grappin
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * The debug journal in its main states, dark and light: the lines with Follow on, one filtered and opened, copy / share / clear, and empty.
 * Not part of the marketing set (it writes nothing to marketing/).
 */
class JournalShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val base = 1_795_000_000_000L - 1_795_000_000_000L % 86_400_000L + 12L * 3_600_000L + 41L * 60_000L + 9_000L
    private var seq = 0L
    private fun e(back: Int, level: JournalLevel, tag: JournalTag, msg: String, vararg d: Pair<String, String>) =
        JournalEntry(++seq, base - back * 1_000L, level, tag, msg, d.toMap())

    private val lines: List<JournalEntry> = listOf(
        e(0, JournalLevel.ERROR, JournalTag.DL, "Failed · youtube.com", JournalKeys.CODE to "ERR_HTTP_403", JournalKeys.HTTP to "403", JournalKeys.DURATION to "1400", JournalKeys.RETRIES to "2", JournalKeys.ENGINE to "yt-dlp"),
        e(2, JournalLevel.WARN, JournalTag.NET, "Slow reply · soundcloud.com", JournalKeys.CODE to "WARN_SLOW", JournalKeys.HTTP to "200", JournalKeys.DURATION to "6800"),
        e(4, JournalLevel.INFO, JournalTag.PLAY, "Stream opened · soundcloud.com", JournalKeys.CODE to "OK", JournalKeys.DURATION to "1800"),
        e(11, JournalLevel.INFO, JournalTag.LIB, "Index updated · 3 items added", JournalKeys.CODE to "OK", JournalKeys.DURATION to "400"),
        e(28, JournalLevel.ERROR, JournalTag.NET, "Timeout · lrclib.net", JournalKeys.CODE to "ERR_TIMEOUT", JournalKeys.DURATION to "10000"),
        e(39, JournalLevel.INFO, JournalTag.DL, "Finished · archive.org", JournalKeys.CODE to "OK", JournalKeys.HTTP to "200", JournalKeys.DURATION to "48000"),
        e(57, JournalLevel.WARN, JournalTag.PLAY, "Buffering 2.4 s · youtube.com", JournalKeys.CODE to "WARN_BUFFER", JournalKeys.DURATION to "2400"),
        e(79, JournalLevel.INFO, JournalTag.NET, "Wi-Fi connected", JournalKeys.CODE to "OK"),
        e(85, JournalLevel.ERROR, JournalTag.PLAY, "Playback error · decoding failed (4003)", JournalKeys.CODE to "ERR_DECODING_FAILED", JournalKeys.ENGINE to "local"),
        e(109, JournalLevel.INFO, JournalTag.LIB, "Scan finished · 128 items", JournalKeys.CODE to "OK", JournalKeys.DURATION to "3200"),
        e(133, JournalLevel.WARN, JournalTag.NEWS, "YOUTUBE · MUSIC · failed (1 of 3 answered)", JournalKeys.CODE to "timeout"),
        e(158, JournalLevel.INFO, JournalTag.BOOKS, "Catalogue ready · 70000 books (bundled copy)", JournalKeys.CODE to "OK"),
        e(300, JournalLevel.INFO, JournalTag.APP, "Start · 1.0.0-beta.8 · HIGH · Wi-Fi · FR"),
    )
    private val header = JournalText.Header("1.0.0-beta.8", "2026.11.20", "Pixel 8", "HIGH", "Wi-Fi", "FR")

    private fun shot(dark: Boolean, state: JournalUiState, overlay: (@androidx.compose.runtime.Composable androidx.compose.foundation.layout.BoxScope.() -> Unit)? = null) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            ShotFrame(dark, selectedTab = null) {
                JournalContent(state, state.entries.filter(state.filter::accepts), overlay = overlay)
            }
        }
    }

    private fun main(dark: Boolean) = shot(dark, JournalUiState(header, lines, follow = true))
    private fun errors(dark: Boolean) = shot(dark, JournalUiState(header, lines, JournalFilter.ERRORS, expanded = lines[0].seq))
    private fun actions(dark: Boolean) {
        val st = JournalUiState(header, lines, JournalFilter.ERRORS, copied = true)
        shot(dark, st) {
            Box(Modifier.fillMaxSize().background(Color(0xB3000000)))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(grappin.card).padding(top = 12.dp, bottom = 30.dp).navigationBarsPadding()) {
                JournalActions(lines.size, lines.count { it.level == JournalLevel.ERROR }, JournalFilter.ERRORS, {}, {}, {})
            }
        }
    }
    private fun empty(dark: Boolean) = shot(dark, JournalUiState(header, emptyList(), keep = true))

    @Test fun main_dark() = main(true)
    @Test fun main_light() = main(false)
    @Test fun errors_open_dark() = errors(true)
    @Test fun errors_open_light() = errors(false)
    @Test fun actions_dark() = actions(true)
    @Test fun actions_light() = actions(false)
    @Test fun empty_dark() = empty(true)
    @Test fun empty_light() = empty(false)
}

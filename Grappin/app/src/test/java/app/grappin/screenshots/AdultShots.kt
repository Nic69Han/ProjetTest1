package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.adult.AdultActions
import app.grappin.adult.AdultEngineReset
import app.grappin.adult.AdultEngineUpdate
import app.grappin.adult.AdultFailure
import app.grappin.adult.AdultFailureInfo
import app.grappin.adult.AdultFeedState
import app.grappin.adult.AdultGateContent
import app.grappin.adult.AdultNow
import app.grappin.adult.AdultPhase
import app.grappin.adult.AdultQuery
import app.grappin.adult.AdultSessionState
import app.grappin.adult.AdultVideoUi
import app.grappin.adult.AdultViewMode
import app.grappin.adult.AdultWebActions
import app.grappin.adult.AdultWebContent
import app.grappin.adult.AdultWebSheet
import app.grappin.adult.AdultWebUi
import app.grappin.adult.AdultSectionContent
import app.grappin.adult.AdultSite
import app.grappin.adult.AdultUi
import app.grappin.adult.AdultVideo
import app.grappin.adult.AdultView
import app.grappin.adult.KeepPhase
import app.grappin.adult.KeptVideo
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * The screens of the hidden section, from made-up data: neutral titles, no picture (the placeholders are drawn by the code).
 * Never part of the marketing set: these PNGs stay in the git-ignored snapshots folder and are never copied to marketing/.
 */
class AdultShots {
    private fun config(dark: Boolean, locale: String = "en") = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun shot(dark: Boolean, locale: String = "en", content: @Composable () -> Unit) {
        if (dark || locale != "en") rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot { ShotFrame(dark, selectedTab = null) { content() } }
    }

    private fun v(i: Int, site: AdultSite, dur: Int = 60 * (3 + i * 4)) = AdultVideo(site, "s$i", "Video $i", if (i % 2 == 0) "Channel name" else "", dur, null, "https://example.invalid/$i")

    private val rows = listOf(
        v(1, AdultSite.PORNHUB), v(2, AdultSite.REDTUBE), v(3, AdultSite.YOUPORN), v(4, AdultSite.XHAMSTER), v(5, AdultSite.REDTUBE), v(6, AdultSite.PORNHUB),
    )

    private val list = AdultUi(
        query = AdultQuery(),
        feed = AdultFeedState(query = AdultQuery(), rows = rows, started = true, failures = mapOf(AdultSite.XHAMSTER to "XH-L")),
        kept = listOf(KeptVideo(rows[1], "v1.mp4", 1000, 1)),
        favorites = listOf(rows[1]),
        keeping = mapOf(rows[3].key to KeepPhase.Running(42)),
        now = AdultNow(rows[0], AdultPhase.Ready(playing = true, buffering = false), fromPhone = false),
    )

    // ---- the gate
    @Test fun gate_age_light() = shot(false) { AdultGateContent(4, 0, false, true, "Enter your code", "", {}, {}, {}, {}) }
    @Test fun gate_age_dark() = shot(true) { AdultGateContent(4, 0, false, true, "Enter your code", "", {}, {}, {}, {}) }
    @Test fun gate_code_light() = shot(false) { AdultGateContent(4, 3, false, false, "Enter your code", "", {}, {}, {}, {}) }
    @Test fun gate_code_dark() = shot(true) { AdultGateContent(4, 3, false, false, "Enter your code", "", {}, {}, {}, {}) }
    @Test fun gate_wrong_dark() = shot(true) { AdultGateContent(4, 4, true, false, "Wrong code", "2 tries left", {}, {}, {}, {}) }
    @Test fun gate_pause_light() = shot(false) { AdultGateContent(4, 0, true, false, "Wrong code", "Too many tries. Wait 24 s.", {}, {}, {}, {}) }
    @Test fun gate_code_fr() = shot(false, "fr") { AdultGateContent(4, 2, false, true, "Saisissez votre code", "", {}, {}, {}, {}) }

    // ---- the section
    @Test fun section_list_blocked_fr() = shot(false, "fr") {
        AdultSectionContent(list.copy(now = null, feed = list.feed.copy(failures = mapOf(AdultSite.PORNHUB to "PH-JG", AdultSite.XHAMSTER to "XH-H403"), degraded = setOf(AdultSite.REDTUBE))), AdultActions())
    }
    @Test fun section_list_age_wall_dark() = shot(true) {
        AdultSectionContent(list.copy(now = null, feed = list.feed.copy(failures = mapOf(AdultSite.PORNHUB to "PH-JA"))), AdultActions())
    }
    @Test fun section_list_light() = shot(false) { AdultSectionContent(list, AdultActions()) }
    @Test fun section_list_dark() = shot(true) { AdultSectionContent(list, AdultActions()) }
    @Test fun section_list_fr() = shot(false, "fr") { AdultSectionContent(list, AdultActions()) }
    @Test fun section_search_dark() = shot(true) {
        AdultSectionContent(list.copy(text = "two words", query = AdultQuery("two words"), now = null, feed = list.feed.copy(failures = emptyMap())), AdultActions())
    }
    @Test fun section_loading_dark() = shot(true) { AdultSectionContent(AdultUi(feed = AdultFeedState(loading = true, started = true)), AdultActions()) }
    @Test fun section_kept_light() = shot(false) {
        AdultSectionContent(list.copy(view = AdultView.KEPT, kept = listOf(KeptVideo(rows[1], "v1.mp4", 1000, 1), KeptVideo(rows[4], "v2.mp4", 1000, 2))), AdultActions())
    }
    @Test fun section_favorites_empty_dark() = shot(true) { AdultSectionContent(list.copy(view = AdultView.FAVORITES, favorites = emptyList(), now = null), AdultActions()) }
    private fun failed(reason: AdultFailure, stage: Char? = null, number: Int? = null, tried: Int = 0, update: AdultEngineUpdate = AdultEngineUpdate.Idle) =
        list.copy(expanded = true, engineUpdate = update, now = AdultNow(rows[2], AdultPhase.Failed(false, AdultFailureInfo(reason, stage = stage, number = number, tried = tried)), false))

    @Test fun section_player_failed_dark() = shot(true) { AdultSectionContent(failed(AdultFailure.FORMAT), AdultActions()) }
    @Test fun section_player_failed_forbidden_light() = shot(false) { AdultSectionContent(failed(AdultFailure.FORBIDDEN, 'P', 403), AdultActions()) }
    @Test fun section_player_failed_region_fr() = shot(false, "fr") { AdultSectionContent(failed(AdultFailure.REGION), AdultActions()) }
    @Test fun section_player_failed_region_fr_dark() = shot(true, "fr") { AdultSectionContent(failed(AdultFailure.REGION, 'P', 451), AdultActions()) }
    @Test fun section_player_failed_media_dark() = shot(true) { AdultSectionContent(failed(AdultFailure.FORBIDDEN, 'C', 403, 2), AdultActions()) }
    @Test fun section_player_failed_media_fr() = shot(false, "fr") { AdultSectionContent(failed(AdultFailure.FORBIDDEN, 'C', 403, 2), AdultActions()) }
    @Test fun section_player_failed_page_fr_dark() = shot(true, "fr") { AdultSectionContent(failed(AdultFailure.FORBIDDEN, 'P', 403), AdultActions()) }
    @Test fun section_player_failed_repeated_fr() = shot(false, "fr") {
        AdultSectionContent(failed(AdultFailure.FORMAT, 'P').let { u -> u.copy(now = u.now!!.copy(phase = AdultPhase.Failed(false, AdultFailureInfo(AdultFailure.FORMAT, stage = 'P'), repeated = true))) }, AdultActions())
    }
    @Test fun section_list_failure_signature_fr() = shot(false, "fr") {
        AdultSectionContent(list.copy(now = null, feed = list.feed.copy(failures = mapOf(AdultSite.XHAMSTER to "XH-L · «Titre de la page» · 0/212 · f1 i0 s34 · J1 · 200 · 120k"))), AdultActions())
    }
    private val signature = "XH-L · «Titre de la page» · 0/212 · f1 i0 s34 · J1 · 200 · 120k"
    private fun signed() = list.copy(now = null, feed = list.feed.copy(failures = mapOf(AdultSite.XHAMSTER to signature)))
    @Test fun section_list_failure_signature_dark() = shot(true) { AdultSectionContent(signed(), AdultActions()) }
    @Test fun section_list_failure_signature_es() = shot(false, "es") { AdultSectionContent(signed(), AdultActions()) }
    @Test fun section_list_failure_signature_pt_dark() = shot(true, "pt") { AdultSectionContent(signed(), AdultActions()) }
    @Test fun section_player_failed_repeated_dark() = shot(true) {
        AdultSectionContent(failed(AdultFailure.FORBIDDEN, 'C', 403, 2).let { u -> u.copy(now = u.now!!.copy(phase = AdultPhase.Failed(false, AdultFailureInfo(AdultFailure.FORBIDDEN, stage = 'C', number = 403, tried = 2), repeated = true))) }, AdultActions())
    }
    @Test fun section_player_failed_reset_error_es_dark() = shot(true, "es") {
        AdultSectionContent(failed(AdultFailure.FORMAT, 'P').copy(engineReset = AdultEngineReset.Done(false)), AdultActions())
    }
    @Test fun section_player_failed_updating_dark() = shot(true) { AdultSectionContent(failed(AdultFailure.NOT_READY, update = AdultEngineUpdate.Running), AdultActions()) }
    @Test fun section_player_failed_update_error_fr() = shot(false, "fr") { AdultSectionContent(failed(AdultFailure.TIMEOUT, update = AdultEngineUpdate.Done(false)), AdultActions()) }
    @Test fun section_mini_failed_fr() = shot(false, "fr") {
        AdultSectionContent(list.copy(now = AdultNow(rows[2], AdultPhase.Failed(false, AdultFailureInfo(AdultFailure.FORBIDDEN, stage = 'C', number = 474, tried = 2)), false)), AdultActions())
    }

    // ---- the browser (the page itself cannot be drawn here: a neutral placeholder stands for it)
    private val webFail = list.copy(now = null, feed = list.feed.copy(failures = mapOf(AdultSite.XHAMSTER to "XH-L · «Title» · 0/212 · 200")))
    @Test fun web_list_failure_dark() = shot(true) { AdultSectionContent(webFail, AdultActions()) }
    @Test fun web_list_failure_light() = shot(false) { AdultSectionContent(webFail, AdultActions()) }
    @Test fun web_list_failure_fr() = shot(false, "fr") { AdultSectionContent(webFail, AdultActions()) }
    @Test fun web_list_session_dark() = shot(true) { AdultSectionContent(list.copy(now = null, feed = list.feed.copy(failures = emptyMap()), session = AdultSessionState(setOf(AdultSite.XHAMSTER))), AdultActions()) }
    @Test fun web_list_session_fr() = shot(false, "fr") { AdultSectionContent(list.copy(now = null, feed = list.feed.copy(failures = emptyMap()), session = AdultSessionState(setOf(AdultSite.XHAMSTER))), AdultActions()) }
    private val still = list.copy(now = null, feed = list.feed.copy(failures = mapOf(AdultSite.XHAMSTER to "XH-H403")), session = AdultSessionState(setOf(AdultSite.XHAMSTER)))
    @Test fun web_still_refuses_dark() = shot(true) { AdultSectionContent(still, AdultActions()) }
    @Test fun web_still_refuses_light_fr() = shot(false, "fr") { AdultSectionContent(still, AdultActions()) }
    @Test fun web_player_failed_dark() = shot(true) { AdultSectionContent(failed(AdultFailure.FORBIDDEN, 'P', 403), AdultActions()) }
    @Test fun web_player_failed_fr() = shot(false, "fr") { AdultSectionContent(failed(AdultFailure.FORBIDDEN, 'P', 403), AdultActions()) }

    @Composable
    private fun PagePlaceholder(m: Modifier) {
        Box(m.background(Color(0xFF12141B))) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(4) { i -> Box(Modifier.fillMaxWidth().height(if (i == 0) 150.dp else 56.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF262A36))) }
            }
        }
    }
    @Composable private fun web(ui: AdultWebUi) = AdultWebContent(ui, AdultWebActions()) { m -> PagePlaceholder(m) }
    private fun vid(mode: AdultViewMode, found: Boolean = false, noVideo: Boolean = false) = AdultWebUi("www.example-site.com", 0, 6, true, video = AdultVideoUi(mode, found = found, noVideo = noVideo))
    @Composable private fun VideoPlaceholder(m: Modifier) {
        Box(m.background(Color.Black), contentAlignment = Alignment.Center) { Box(Modifier.fillMaxWidth().height(210.dp).background(Color(0xFF1B1E29))) }
    }
    @Composable private fun watching(ui: AdultWebUi) = AdultWebContent(ui, AdultWebActions()) { m -> if (ui.video?.mode == AdultViewMode.VIDEO) VideoPlaceholder(m) else PagePlaceholder(m) }
    @Test fun web_watch_full_dark() = shot(true) { watching(vid(AdultViewMode.FULL)) }
    @Test fun web_watch_full_light_fr() = shot(false, "fr") { watching(vid(AdultViewMode.FULL)) }
    @Test fun web_watch_video_dark() = shot(true) { watching(vid(AdultViewMode.VIDEO, found = true)) }
    @Test fun web_watch_video_light() = shot(false) { watching(vid(AdultViewMode.VIDEO, found = true)) }
    @Test fun web_watch_video_fr() = shot(false, "fr") { watching(vid(AdultViewMode.VIDEO, found = true)) }
    @Test fun web_watch_none_dark() = shot(true) { watching(vid(AdultViewMode.VIDEO, noVideo = true)) }
    @Test fun web_watch_none_fr() = shot(false, "fr") { watching(vid(AdultViewMode.VIDEO, noVideo = true)) }
    @Test fun web_watch_list_switch_on_dark() = shot(true) { AdultSectionContent(list.copy(now = null, watch = true, feed = list.feed.copy(failures = emptyMap())), AdultActions()) }
    @Test fun web_watch_list_switch_off_light_fr() = shot(false, "fr") { AdultSectionContent(list.copy(now = null, feed = list.feed.copy(failures = emptyMap())), AdultActions()) }
    private fun failedOwn(stage: Char) = failed(AdultFailure.FORBIDDEN, stage, 403).let { u -> u.copy(now = u.now!!.copy(video = u.now!!.video.copy(pageUrl = "https://www.youporn.com/watch/1234567/some-title/"))) }
    @Test fun web_watch_failure_overlay_dark() = shot(true) { AdultSectionContent(failedOwn('P'), AdultActions()) }
    @Test fun web_watch_failure_overlay_fr() = shot(false, "fr") { AdultSectionContent(failedOwn('P'), AdultActions()) }
    @Test fun web_watch_failure_overlay_media_dark() = shot(true) { AdultSectionContent(failedOwn('C'), AdultActions()) }

    @Test fun web_browser_dark() = shot(true) { web(AdultWebUi("www.example-site.com", 0, 14, true)) }
    @Test fun web_browser_light() = shot(false) { web(AdultWebUi("www.example-site.com", 40, 14, true)) }
    @Test fun web_browser_off_fr() = shot(false, "fr") { web(AdultWebUi("www.example-site.com", 0, 0, false)) }
    @Test fun web_use_session_dark() = shot(true) { web(AdultWebUi("www.example-site.com", 0, 21, true, AdultWebSheet.UseSession)) }
    @Test fun web_use_session_light_fr() = shot(false, "fr") { web(AdultWebUi("www.example-site.com", 0, 21, true, AdultWebSheet.UseSession)) }
    @Test fun web_other_site_dark() = shot(true) { web(AdultWebUi("www.example-site.com", 0, 3, true, AdultWebSheet.OtherSite("example.org", "https://x.example.org/"))) }
    @Test fun web_other_site_fr() = shot(false, "fr") { web(AdultWebUi("www.example-site.com", 0, 3, true, AdultWebSheet.OtherSite("example.org", "https://x.example.org/"))) }
}

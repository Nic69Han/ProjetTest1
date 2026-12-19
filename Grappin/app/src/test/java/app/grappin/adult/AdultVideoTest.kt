package app.grappin.adult

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The video-only mode of the browser: its script, its states, its entries and its lifecycle. Synthetic pages and made-up addresses only. */
@OptIn(ExperimentalCoroutinesApi::class)
class AdultVideoTest {
    // ---------------------------------------------------------------- the script

    private val forbidden = listOf(
        "fetch", "XMLHttpRequest", "WebSocket", "EventSource", "sendBeacon", "eval", "Function(", "document.write", "cookie", "Cookie",
        "localStorage", "sessionStorage", "indexedDB", "openDatabase", "caches", "postMessage", "import(", "importScripts", "window.open",
        "location", "history", "navigator", "innerHTML", "outerHTML", "insertAdjacentHTML", "createElement('script", "http", "//", "src=", ".src", "href",
        "addJavascriptInterface", "Worker", "ServiceWorker", "MediaSession", "mediaSession", "play(", "requestFullscreen", "click(",
        // code built from text, or hidden by escapes, and the ways to reach another window or another page
        "constructor", "setInterval", "setAttribute", "javascript:", "srcdoc", "atob", "fromCharCode", "unescape", "decodeURI", "\\x", "\\u",
        "opener", "parent.", "top.", "dispatchEvent", "focus(", "submit(", "Reflect", "Proxy", "prototype", "__proto__",
    )

    @Test fun the_scripts_hold_no_network_storage_navigation_or_code_loading_token_and_stay_small() {
        for (s in AdultVideoScript.all) {
            for (t in forbidden) assertFalse("script holds $t", t in s)
            assertTrue("size ${s.length}", s.length <= AdultVideoScript.MAX_CHARS)
            assertTrue(s.startsWith("(function(){") && s.endsWith("})()"))
            // one piece of text, no template, no placeholder to fill with anything of the page
            assertFalse("\${" in s || "%s" in s || "\n" in s)
            // no text glued together inside the script (a way to spell a forbidden name), no property reached by a computed name
            assertFalse("'+" in s || "+'" in s || "\"+" in s || "+\"" in s)
            assertFalse(Regex("""[\w\)\]]\[['"]""").containsMatchIn(s))
            // a timer only ever runs a function of the script, never a text
            for (m in Regex("""setTimeout\(""").findAll(s)) assertTrue(s.startsWith("setTimeout(function(){", m.range.first))
        }
        // what it does, by name
        assertTrue("MutationObserver" in AdultVideoScript.ON && "setTimeout" in AdultVideoScript.ON && "250" in AdultVideoScript.ON)
        assertTrue("getBoundingClientRect" in AdultVideoScript.ON && "controls=true" in AdultVideoScript.ON)
        assertTrue("display:none!important" in AdultVideoScript.ON && ".gv-chain" in AdultVideoScript.ON)
        assertTrue("pause()" in AdultVideoScript.PAUSE)
        assertTrue("gv-on" in AdultVideoScript.OFF)
    }

    @Test fun the_script_never_starts_a_video_and_the_answer_is_a_plain_number() {
        assertFalse(".play" in AdultVideoScript.ON)
        assertTrue("autoplay=false" in AdultVideoScript.ON)
        assertTrue(AdultVideoScript.found("1"))
        assertTrue(AdultVideoScript.found("\"1\""))
        assertFalse(AdultVideoScript.found("0"))
        assertFalse(AdultVideoScript.found(null))
        assertFalse(AdultVideoScript.found("null"))
    }

    @Test fun leaving_or_changing_the_video_gives_back_everything_and_a_failure_leaves_nothing_half_applied() {
        val on = AdultVideoScript.ON
        // a video given up (another one is larger, or it went) gets its own controls setting back, as at the end of the mode
        assertTrue("S.c=null;if(S.v){try{S.v.controls=S.cv}catch(e){}}" in on)
        // the chain is known from its first mark, so a failure half-way is undone, and the answer stays a number
        assertTrue("seen=[v];S.c=seen;" in on)
        assertTrue("try{chain(v)}catch(e){clear();S.v=null;return 0}" in on)
        assertTrue("try{arm()}catch(e){}try{return run()}catch(e){return 0}" in on)
        // every rule needs the mark of the root, which comes last: a chain cut short hides nothing
        for (rule in on.substringAfter("var CSS='").substringBefore("';").split('}').filter { it.isNotBlank() }) assertTrue(rule, rule.startsWith("html.gv-on"))
        val off = AdultVideoScript.OFF
        assertTrue("window.clearTimeout(S.t)" in off && "S.o.disconnect()" in off && "classList.remove('gv-on')" in off && "S.v.controls=S.cv" in off)
    }

    @Test fun the_shared_timers_are_given_back_once_through_a_live_view() {
        val view = File(mainDir(), "java/app/grappin/adult/AdultWebView.kt").readText()
        assertTrue("if (timersHeld.compareAndSet(false, true)) web.pauseTimers()" in view)
        assertTrue("fun releaseTimers(web: WebView) { if (timersHeld.compareAndSet(true, false)) runCatching { web.resumeTimers() } }" in view)
        assertEquals(1, Regex("""\.pauseTimers\(""").findAll(view).count())
        assertEquals(1, Regex("""\.resumeTimers\(""").findAll(view).count())
        val screen = File(mainDir(), "java/app/grappin/adult/AdultWebScreen.kt").readText()
        // the release of the view (still alive) ends the whole screen, pauses, gives the timers back, then destroys
        val release = screen.substringAfter("onRelease = { w ->").substringBefore("AdultWebPurge.release(w)")
        assertTrue("onCustomViewHidden()" in release && "AdultVideoLifecycle.onClose()" in release && "AdultWebView.releaseTimers(w)" in release)
        // out of sight: the whole screen ends and the view is not asked anything
        assertTrue("if (e == Lifecycle.Event.ON_STOP && custom != null) leaveFullscreen()" in screen)
        assertTrue("owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)" in screen)
        // the bars come back with the behaviour they had
        assertTrue("if (behaviorBefore != null) controller.systemBarsBehavior = behaviorBefore" in screen)
    }

    @Test fun the_script_text_is_in_one_file_and_balanced() {
        for (s in AdultVideoScript.all) {
            assertEquals(s.count { it == '(' }, s.count { it == ')' })
            assertEquals(s.count { it == '{' }, s.count { it == '}' })
            assertEquals(s.count { it == '[' }, s.count { it == ']' })
            assertEquals(0, s.count { it == '\'' } % 2)
        }
    }

    // ---------------------------------------------------------------- the states

    @Test fun the_browser_starts_on_the_full_page_and_nothing_switches_by_itself() {
        var s = AdultVideoFlow.start()
        assertEquals(AdultViewMode.FULL, s.mode)
        // a probe in the full page changes nothing (the person may still be passing a notice)
        s = AdultVideoFlow.onProbe(s, true)
        assertEquals(AdultViewMode.FULL, s.mode)
        assertFalse(s.found)
    }

    @Test fun done_shows_only_the_video_and_the_switch_goes_back_and_forth() {
        var s = AdultVideoFlow.start()
        s = AdultVideoFlow.showVideo(s, 1_000)
        assertEquals(AdultViewMode.VIDEO, s.mode)
        assertEquals(1_000L, s.since)
        // a second "Done" does not restart the wait
        assertEquals(s, AdultVideoFlow.showVideo(s, 5_000))
        s = AdultVideoFlow.onProbe(s, true)
        assertTrue(s.found)
        s = AdultVideoFlow.toggle(s, 9_000)
        assertEquals(AdultViewMode.FULL, s.mode)
        assertFalse(s.found)
        s = AdultVideoFlow.toggle(s, 9_500)
        assertEquals(AdultViewMode.VIDEO, s.mode)
        assertEquals(9_500L, s.since)
        assertFalse(s.found)
    }

    @Test fun the_back_key_goes_fullscreen_then_full_page_then_history_then_closes() {
        var s = AdultVideoFlow.showVideo(AdultVideoFlow.start(), 0)
        s = AdultVideoFlow.onFullscreen(s, true)
        assertEquals(AdultBack.EXIT_FULLSCREEN, AdultVideoFlow.back(s, historyCanGoBack = true))
        s = AdultVideoFlow.onFullscreen(s, false)
        assertEquals(AdultBack.TO_FULL_PAGE, AdultVideoFlow.back(s, true))
        s = AdultVideoFlow.showFullPage(s)
        assertEquals(AdultBack.PAGE_HISTORY, AdultVideoFlow.back(s, true))
        assertEquals(AdultBack.CLOSE, AdultVideoFlow.back(s, false))
        // leaving the video only also leaves the whole screen
        assertFalse(AdultVideoFlow.showFullPage(AdultVideoFlow.onFullscreen(AdultVideoFlow.showVideo(AdultVideoFlow.start(), 0), true)).fullscreen)
    }

    @Test fun the_message_comes_after_fifteen_seconds_without_a_video_and_only_in_video_only() {
        var s = AdultVideoFlow.showVideo(AdultVideoFlow.start(), 10_000)
        assertFalse(AdultVideoFlow.noVideoDue(s, 24_999))
        assertTrue(AdultVideoFlow.noVideoDue(s, 25_000))
        assertFalse(AdultVideoFlow.noVideoDue(AdultVideoFlow.start(), 99_000))
        assertFalse(AdultVideoFlow.noVideoDue(AdultVideoFlow.onFullscreen(s, true), 99_000))
        s = AdultVideoFlow.onProbe(s, true)
        assertFalse(AdultVideoFlow.noVideoDue(s, 99_000))
        // the message is cleared by a video that shows up later, and is never set once one was found
        var w = AdultVideoFlow.onNoVideo(AdultVideoFlow.showVideo(AdultVideoFlow.start(), 0))
        assertTrue(w.noVideo)
        w = AdultVideoFlow.onProbe(w, true)
        assertFalse(w.noVideo)
        assertFalse(AdultVideoFlow.onNoVideo(w).noVideo)
        assertFalse(AdultVideoFlow.onNoVideo(AdultVideoFlow.start()).noVideo)
    }

    @Test fun the_timer_waits_fifteen_seconds_of_virtual_time_and_stays_silent_when_a_video_came() = runTest {
        var found = false
        var shown = 0
        val job = launch { AdultVideoFlow.waitForVideo({ found }) { shown++ } }
        runCurrent()
        advanceTimeBy(14_999)
        assertEquals(0, shown)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, shown)
        assertEquals(15_001L, currentTime)
        job.join()
        found = true
        var shown2 = 0
        launch { AdultVideoFlow.waitForVideo({ found }) { shown2++ } }
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(0, shown2)
    }

    // ---------------------------------------------------------------- the entries

    private val own = "https://www.pornhub.com/view_video.php?viewkey=abc"

    @Test fun the_button_is_offered_for_a_refusal_of_the_page_and_for_no_other_stage() {
        val site = AdultSite.PORNHUB
        assertTrue(AdultWatch.offered(AdultFailureInfo(AdultFailure.FORBIDDEN, stage = 'P', number = 403), site))
        assertTrue(AdultWatch.offered(AdultFailureInfo(AdultFailure.FORMAT, stage = 'P'), site))
        assertTrue(AdultWatch.offered(AdultFailureInfo(AdultFailure.REGION, stage = 'P', number = 451), site))
        assertFalse(AdultWatch.offered(AdultFailureInfo(AdultFailure.FORBIDDEN, stage = 'C', number = 403), site))
        assertFalse(AdultWatch.offered(AdultFailureInfo(AdultFailure.FORBIDDEN, stage = 'S'), site))
        assertFalse(AdultWatch.offered(AdultFailureInfo(AdultFailure.NOT_READY), site))
        assertFalse(AdultWatch.offered(AdultFailureInfo(AdultFailure.OTHER), site))
        assertFalse(AdultWatch.offered(AdultFailureInfo(AdultFailure.FORBIDDEN, stage = 'P'), null))
        assertFalse(AdultWatch.offered(null, site))
    }

    @Test fun the_page_is_the_videos_own_https_page_of_its_site_and_nothing_else() {
        assertEquals(own, AdultWatch.startUrl(AdultSite.PORNHUB, own))
        assertNull(AdultWatch.startUrl(AdultSite.PORNHUB, null))
        assertNull(AdultWatch.startUrl(null, own))
        assertNull(AdultWatch.startUrl(AdultSite.REDTUBE, own))
        assertNull(AdultWatch.startUrl(AdultSite.PORNHUB, "http://www.pornhub.com/view_video.php?viewkey=abc"))
        assertNull(AdultWatch.startUrl(AdultSite.PORNHUB, "https://www.pornhub.com:8443/view_video.php?viewkey=abc"))
        assertNull(AdultWatch.startUrl(AdultSite.PORNHUB, "https://evil.example/view_video.php"))
        assertNull(AdultWatch.startUrl(AdultSite.PORNHUB, "https://www.pornhub.com/"))
        assertNull(AdultWatch.startUrl(AdultSite.PORNHUB, "javascript:alert(1)"))
    }

    @Test fun the_switch_is_off_until_the_person_turns_it_on_and_is_kept_in_the_excluded_file() {
        assertEquals("webWatch", AdultWebFlag.WATCH_KEY)
        assertFalse(AdultWebFlag.WATCH_KEY == AdultWebFlag.KEY)
        val hub = File(mainDir(), "java/app/grappin/adult/AdultHub.kt").readText()
        assertTrue("MutableStateFlow(webFlag.watch)" in hub)
        assertTrue("fun setWatch(on: Boolean) { _watch.value = on; webFlag.watch = on }" in hub)
        val state = File(mainDir(), "java/app/grappin/adult/AdultWebState.kt").readText()
        assertTrue("getBoolean(key, false)" in state)
        // a direct opening is a video target; a list's browser is not
        assertTrue("AdultWebTarget(site, url, video = true)" in hub)
        assertFalse(AdultWebTarget(AdultSite.PORNHUB, own).video)
        assertTrue(AdultWebTarget(AdultSite.PORNHUB, own, video = true).video)
        // the tap uses it only for a video that is not on the phone, and falls back to the usual playback
        val ui = File(mainDir(), "java/app/grappin/adult/AdultUi.kt").readText()
        assertTrue("watch && hub.store.keptOf(v.key) == null && hub.watchInBrowser(v.site, v.pageUrl)" in ui)
        assertTrue("AdultWatchSwitch(ui.watch, act.onWatchSwitch)" in ui)
        // the failure overlay: the amber button of the browser for stage P, the usual one for the others
        assertTrue("AdultBrowserButton({ act.onWatch(site, now.video.pageUrl) }, label = R.string.adx_web_watch)" in ui)
    }

    @Test fun a_session_needs_nothing_for_this_mode_and_done_does_not_ask_for_one() {
        val screen = File(mainDir(), "java/app/grappin/adult/AdultWebScreen.kt").readText()
        // "Done" of a video: video only; the sheet "use this session" is the other branch
        assertTrue("onDone = { if (watching) videoUi = AdultVideoFlow.showVideo(videoUi, now()) else sheet = AdultWebSheet.UseSession }" in screen)
        // the video mode reads no cookie and exports nothing: the session code is the "use" action of the list's browser only
        assertEquals(1, Regex("""readSessionCookies\(target""").findAll(screen).count())
    }

    // ---------------------------------------------------------------- the lifecycle

    @Test fun the_video_is_paused_and_the_view_frozen_when_the_screen_leaves_sight_and_nothing_restarts_it() {
        assertEquals(listOf(AdultVideoStep.PAUSE_VIDEO, AdultVideoStep.FREEZE_VIEW), AdultVideoLifecycle.on(Lifecycle.Event.ON_STOP))
        assertEquals(listOf(AdultVideoStep.THAW_VIEW), AdultVideoLifecycle.on(Lifecycle.Event.ON_START))
        assertFalse(AdultVideoStep.PAUSE_VIDEO in AdultVideoLifecycle.on(Lifecycle.Event.ON_START))
        for (e in listOf(Lifecycle.Event.ON_CREATE, Lifecycle.Event.ON_RESUME, Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_DESTROY)) assertEquals(listOf(AdultVideoStep.NONE), AdultVideoLifecycle.on(e))
    }

    @Test fun closing_pauses_first_and_gives_the_shared_timers_back() {
        val steps = AdultVideoLifecycle.onClose()
        assertEquals(AdultVideoStep.PAUSE_VIDEO, steps.first())
        assertEquals(AdultVideoStep.RELEASE_TIMERS, steps.last())
    }

    // ---------------------------------------------------------------- strings, accessibility

    private fun mainDir(): File = File("src/main").let { if (it.isDirectory) it else File("app/src/main") }

    @Test fun the_new_strings_exist_in_the_six_languages_and_the_french_says_vous() {
        val keys = listOf("adx_web_watch", "adx_web_watch_switch", "adx_web_watch_on_desc", "adx_web_watch_off_desc", "adx_web_mode_video", "adx_web_mode_full",
            "adx_web_mode_to_full_desc", "adx_web_mode_to_video_desc", "adx_web_watch_hint", "adx_web_show_video", "adx_web_video_note", "adx_web_no_video", "adx_web_video_desc")
        for (d in listOf("values", "values-fr", "values-es", "values-pt", "values-pt-rBR", "values-zh-rCN")) {
            val t = File(mainDir(), "res/$d/strings_adult.xml").readText()
            for (k in keys) assertTrue("$d $k", Regex("""<string name="$k">[^<]+</string>""").containsMatchIn(t))
            for (s in AdultSite.entries) assertFalse("$d names ${s.label}", s.label.lowercase() in t.lowercase())
        }
        val en = File(mainDir(), "res/values/strings_adult.xml").readText()
        for (w in listOf("Watching in the browser: not saved on the phone", "No video found on this page. Try playing it, or switch to Full page.", "Watch videos in the browser", "Video only", "Full page", "Watch in Grappin browser")) assertTrue(w, w in en)
        val fr = File(mainDir(), "res/values-fr/strings_adult.xml").readText()
        assertTrue("Faites ce que le site demande" in fr && "Essayez de la lancer" in fr)
    }

    @Test fun the_toggle_and_the_video_region_are_described() {
        val parts = File(mainDir(), "java/app/grappin/adult/AdultWebParts.kt").readText()
        assertTrue("R.string.adx_web_mode_to_full_desc" in parts && "R.string.adx_web_mode_to_video_desc" in parts)
        assertTrue("R.string.adx_web_watch_on_desc" in parts && "R.string.adx_web_watch_off_desc" in parts)
        assertTrue("role = Role.Switch" in parts)
        val screen = File(mainDir(), "java/app/grappin/adult/AdultWebScreen.kt").readText()
        assertTrue("R.string.adx_web_video_desc" in screen)
    }
}

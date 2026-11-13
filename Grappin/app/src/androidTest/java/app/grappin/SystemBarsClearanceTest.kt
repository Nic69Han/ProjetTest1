package app.grappin

import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.Role
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.grappin.comfort.ComfortState
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.player.MediaKind
import app.grappin.player.PlayQueue
import app.grappin.player.QueueItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Nothing the user must reach may sit under the status bar, the navigation bar (three buttons or gestures) or a display cutout.
 * Each check reads the real insets from the activity's root WindowInsets and requires the control's bounds, in the window, to lie
 * fully inside the window minus those insets; then it taps the control. Covers the onboarding (the bug: the "Get started" button was
 * drawn under the three-button bar), the Downloads "+" button, the selection action bar and the full player's controls.
 * The onboarding is also checked with three-button navigation forced through the navigation-bar overlay (skipped when the
 * emulator cannot switch it); the overlay is put back afterwards. Assumes an English device locale, like the other device tests.
 */
@RunWith(AndroidJUnit4::class)
class SystemBarsClearanceTest {
    private val compose = createEmptyComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(DeviceTest.permissions()).around(compose)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private var scenario: ActivityScenario<MainActivity>? = null
    private var restoreNavMode: String? = null
    private val cleanup = mutableListOf<() -> Unit>()

    @After fun tearDown() {
        cleanup.reversed().forEach { runCatching { it() } }
        runCatching { scenario?.close() }
        restoreNavMode?.let { runCatching { shell("cmd overlay enable $it"); Thread.sleep(1500) } }
    }

    private fun shell(cmd: String): String {
        val pfd: ParcelFileDescriptor = instrumentation.uiAutomation.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().decodeToString() }
    }

    private fun launch(): ActivityScenario<MainActivity> {
        // Not first run, whatever an earlier test left: the onboarding is shown only by the tests that ask for it.
        runOnMain { ComfortState.onboarding(DeviceTest.app).finish() }
        return ActivityScenario.launch(MainActivity::class.java).also { scenario = it }
    }

    private fun <T> runOnMain(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    /** The system bars and the cutout, from the activity's root insets, and the window's size. */
    private class Window(val width: Int, val height: Int, val insets: androidx.core.graphics.Insets)

    private fun window(): Window {
        var w: Window? = null
        scenario!!.onActivity { a ->
            val decor = a.window.decorView
            val root = WindowInsetsCompat.toWindowInsetsCompat(decor.rootWindowInsets ?: error("no root insets"), decor)
            w = Window(decor.width, decor.height, root.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()))
        }
        return w!!
    }

    /** [bounds] (window coordinates) must lie fully inside the window minus the system bars. */
    private fun assertClearOfBars(what: String, bounds: ComposeRect) {
        val w = window()
        val allowed = Rect(w.insets.left, w.insets.top, w.width - w.insets.right, w.height - w.insets.bottom)
        val msg = "$what bounds=$bounds must lie inside $allowed (window ${w.width}x${w.height}, insets ${w.insets})"
        assertTrue("$msg: left", bounds.left >= allowed.left - 1)
        assertTrue("$msg: top", bounds.top >= allowed.top - 1)
        assertTrue("$msg: right", bounds.right <= allowed.right + 1)
        assertTrue("$msg: bottom", bounds.bottom <= allowed.bottom + 1)
    }

    private fun boundsOf(tag: String): ComposeRect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow

    private fun shown(m: SemanticsMatcher) = compose.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()

    // ------------------------------------------------------------------ onboarding

    private fun onboardingLastPageButtonIsReachable() {
        launch()
        runOnMain { ComfortState.onboarding(DeviceTest.app).reopen() }
        compose.waitUntil(15_000) { shown(hasTestTag("onboarding_primary")) }
        // Next, Next: the third and last page, whose button reads "Get started".
        repeat(2) {
            compose.onNodeWithTag("onboarding_primary").performClick()
            compose.waitForIdle()
        }
        compose.waitUntil(10_000) { shown(hasTestTag("onboarding_primary") and hasText("Get started")) }
        compose.waitForIdle()
        assertClearOfBars("onboarding primary button", boundsOf("onboarding_primary"))
        compose.onNodeWithTag("onboarding_primary").assertHasClickAction()
        compose.onNodeWithTag("onboarding_primary").performClick()
        compose.waitUntil(10_000) { !shown(hasTestTag("onboarding_primary")) }
        assertEquals("the onboarding is closed", false, ComfortState.onboarding(DeviceTest.app).visible.value)
    }

    @Test fun onboardingButtonClearsSystemBars() = onboardingLastPageButtonIsReachable()

    @Test fun onboardingButtonClearsSystemBarsWithThreeButtonNavigation() {
        assumeTrue("needs Android 10+ navigation overlays", Build.VERSION.SDK_INT >= 29)
        val list = shell("cmd overlay list")
        val three = "com.android.internal.systemui.navbar.threebutton"
        assumeTrue("three-button overlay not available on this image", list.contains(three))
        val enabled = list.lines().firstOrNull { it.trim().startsWith("[x]") && it.contains("navbar") }?.trim()?.removePrefix("[x]")?.trim()
        assumeTrue("could not tell the current navigation mode", enabled != null)
        if (enabled != three) {
            val out = shell("cmd overlay enable $three")
            assumeTrue("overlay refused: $out", !out.contains("Error", true) && !out.contains("Failed", true) && !out.contains("Exception", true))
            restoreNavMode = enabled
            Thread.sleep(2000) // the system UI rebuilds its navigation bar
        }
        onboardingLastPageButtonIsReachable()
    }

    // ------------------------------------------------------------------ Downloads: the "+" button and the selection bar

    private fun downloadsTab() = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText("Downloads")

    @Test fun downloadsAddButtonClearsSystemBars() {
        launch()
        compose.waitUntil(15_000) { shown(downloadsTab()) }
        val fab = hasContentDescription("Add links") and hasClickAction()
        compose.waitUntil(10_000) { shown(fab) }
        compose.waitForIdle()
        assertClearOfBars("Downloads + button", compose.onNode(fab).fetchSemanticsNode().boundsInWindow)
    }

    @Test fun selectionBarClearsSystemBars() {
        val name = "clearance-${System.nanoTime().toString(16)}.bin"
        val id = runBlocking {
            DeviceTest.container.db.downloadDao().insertAll(
                listOf(DownloadEntity(packageName = "Clearance", url = "https://example.invalid/$name", fileName = name, status = DownloadStatus.PAUSED)),
            ).first()
        }
        cleanup += { runBlocking { DeviceTest.container.db.downloadDao().delete(id) } }
        launch()
        compose.waitUntil(15_000) { shown(downloadsTab()) }
        compose.waitUntil(15_000) { shown(hasText(name)) }
        compose.onNode(hasText(name)).performTouchInput { longClick() }
        compose.waitUntil(10_000) { shown(hasTestTag("selection_bar")) }
        compose.waitForIdle()
        assertClearOfBars("selection action bar", boundsOf("selection_bar"))
    }

    // ------------------------------------------------------------------ full player

    @Test fun fullPlayerControlsClearSystemBars() {
        val uri = DeviceTest.putInDownloads("clearance-${System.nanoTime().toString(16)}.wav", "audio/x-wav", DeviceTest.wav(seconds = 20))
        cleanup += { DeviceTest.deleteQuietly(uri) }
        val title = "Clearance tone"
        val item = QueueItem(id = 986_000_000L + (System.nanoTime() and 0xFFFFF), location = uri.toString(), title = title, subtitle = "Test", kind = MediaKind.AUDIO, thumbnailUrl = null)
        launch()
        compose.waitUntil(15_000) { shown(downloadsTab()) }
        runBlocking(Dispatchers.Main) { DeviceTest.container.player.play(PlayQueue(listOf(item), 0)) }
        cleanup += { runCatching { runOnMain { DeviceTest.container.player.stop() } } }
        // The mini-player appears over the navigation bar: tapping its title opens the full player.
        compose.waitUntil(30_000) { shown(hasText(title)) }
        // Invoke the mini-player's own click action (not a touch at its centre): the bar may still be sliding in,
        // and a touch can land on its play button instead of opening the player.
        compose.waitForIdle()
        compose.onNode(hasText(title) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(20_000) { shown(hasTestTag("player_transport")) }
        for (tag in listOf("player_transport", "player_options")) {
            compose.onNodeWithTag(tag).performScrollTo()
            compose.waitForIdle()
            assertClearOfBars("full player $tag", boundsOf(tag))
        }
    }
}

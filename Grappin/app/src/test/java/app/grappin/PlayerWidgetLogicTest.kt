package app.grappin

import app.grappin.player.widget.LastPlayed
import app.grappin.player.widget.PlayerLive
import app.grappin.player.widget.PlayerWidgetColors
import app.grappin.player.widget.PlayerWidgetFrame
import app.grappin.player.widget.PlayerWidgetKind
import app.grappin.player.widget.PlayerWidgetLogic
import app.grappin.player.widget.PlayerWidgetModel
import app.grappin.player.widget.PlayerWidgetPublisher
import app.grappin.player.widget.PlayerWidgetThrottle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerWidgetLogicTest {
    private fun live(
        title: String = "Weekend Mix", artist: String = "Mira Vale", upNext: String? = "Ambient Study 01", playing: Boolean = true,
        favorite: Boolean = false, shuffle: Boolean = false, hasNext: Boolean = true, pos: Long = 1_450_000, dur: Long = 3_494_000, cover: String? = "uri:x",
    ) = PlayerLive(title, artist, upNext, playing, favorite, shuffle, hasNext, pos, dur, cover)

    // ------------------------------------------------------------ which picture, and its texts

    @Test fun aLoadedMediaIsThePlayerPicture() {
        val m = PlayerWidgetLogic.model(live(), LastPlayed("Old", "Someone", 5_000))
        assertEquals(PlayerWidgetKind.PLAYING, m.kind)
        assertEquals("Weekend Mix", m.title); assertEquals("Mira Vale", m.artist); assertEquals("Ambient Study 01", m.upNext)
        assertEquals("24:10", m.elapsedText); assertEquals("58:14", m.totalText)
        assertEquals(0.415f, m.progress, 0.001f)
        assertTrue(m.playing); assertTrue(m.hasNext); assertEquals("uri:x", m.coverKey)
    }

    @Test fun aPausedMediaStaysThePlayerPicture() {
        val m = PlayerWidgetLogic.model(live(playing = false), null)
        assertEquals(PlayerWidgetKind.PLAYING, m.kind); assertFalse(m.playing)
    }

    @Test fun aLiveItemHidesTheHeartAndAnythingElseShowsIt() {
        assertTrue(PlayerWidgetLogic.model(live(), null).canFavorite)
        assertFalse(PlayerWidgetLogic.model(live().copy(canFavorite = false), null).canFavorite)
    }

    @Test fun favouriteAndShuffleAreCarried() {
        val m = PlayerWidgetLogic.model(live(favorite = true, shuffle = true), null)
        assertTrue(m.favorite); assertTrue(m.shuffle)
        assertFalse(PlayerWidgetLogic.model(live(), null).favorite)
    }

    @Test fun blankNextTitleMeansNoUpNextLine() {
        assertNull(PlayerWidgetLogic.model(live(upNext = null), null).upNext)
        assertNull(PlayerWidgetLogic.model(live(upNext = "   "), null).upNext)
    }

    @Test fun titlesAreTrimmed() {
        val m = PlayerWidgetLogic.model(live(title = "  Song  ", artist = " Band "), null)
        assertEquals("Song", m.title); assertEquals("Band", m.artist)
    }

    @Test fun unknownDurationShowsPlaceholderAndEmptyBar() {
        val m = PlayerWidgetLogic.model(live(dur = 0, pos = 90_000), null)
        assertEquals("--:--", m.totalText); assertEquals(0f, m.progress, 0f); assertEquals("1:30", m.elapsedText)
    }

    @Test fun nothingLoadedWithHistoryIsResume() {
        val m = PlayerWidgetLogic.model(null, LastPlayed("Studio Session 12", "Someone", 1_862_000))
        assertEquals(PlayerWidgetKind.RESUME, m.kind)
        assertEquals("Studio Session 12", m.title); assertEquals("31:02", m.stoppedAtText)
        assertNull(m.coverKey)
    }

    @Test fun resumeFromTheBeginningHasNoStoppedAt() {
        assertNull(PlayerWidgetLogic.model(null, LastPlayed("Studio Session 12", "", 0)).stoppedAtText)
    }

    @Test fun noHistoryAtAllIsEmpty() {
        assertEquals(PlayerWidgetKind.EMPTY, PlayerWidgetLogic.model(null, null).kind)
    }

    // ------------------------------------------------------------ time

    @Test fun timeFormat() {
        assertEquals("0:00", PlayerWidgetLogic.formatTime(0))
        assertEquals("0:09", PlayerWidgetLogic.formatTime(9_999))
        assertEquals("3:05", PlayerWidgetLogic.formatTime(185_000))
        assertEquals("24:10", PlayerWidgetLogic.formatTime(1_450_000))
        assertEquals("59:59", PlayerWidgetLogic.formatTime(3_599_999))
        assertEquals("1:00:00", PlayerWidgetLogic.formatTime(3_600_000))
        assertEquals("2:03:04", PlayerWidgetLogic.formatTime(7_384_000))
        assertEquals("0:00", PlayerWidgetLogic.formatTime(-5_000))
    }

    @Test fun progressIsClamped() {
        assertEquals(0f, PlayerWidgetLogic.progress(-10, 100), 0f)
        assertEquals(1f, PlayerWidgetLogic.progress(500, 100), 0f)
        assertEquals(0.5f, PlayerWidgetLogic.progress(50, 100), 0f)
        assertEquals(0f, PlayerWidgetLogic.progress(50, 0), 0f)
    }

    @Test fun resumeStartsWhereTheRulesSay() {
        assertEquals(1_862_000L, PlayerWidgetLogic.resumeAt(1_862_000, 3_600_000, true))
        assertEquals(0L, PlayerWidgetLogic.resumeAt(1_862_000, 3_600_000, false))   // setting off
        assertEquals(0L, PlayerWidgetLogic.resumeAt(3_000, 3_600_000, true))        // barely started
        assertEquals(0L, PlayerWidgetLogic.resumeAt(3_500_000, 3_600_000, true))    // finished
        assertEquals(60_000L, PlayerWidgetLogic.resumeAt(60_000, 0, true))          // unknown duration
    }

    // ------------------------------------------------------------ colours

    private val tints = listOf(
        0xFFC96A3A.toInt(), 0xFF7A3F8F.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFFE600.toInt(), 0xFF00FF40.toInt(),
        0xFF1B2350.toInt(), 0xFFFF0000.toInt(), 0xFF808080.toInt(), 0xFFFFB547.toInt(), 0xFFE8F4FF.toInt(), 0xFF202020.toInt(),
    )

    @Test fun contrastRatioMatchesTheDefinition() {
        assertEquals(21.0, PlayerWidgetColors.contrast(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
        assertEquals(1.0, PlayerWidgetColors.contrast(0xFF336699.toInt(), 0xFF336699.toInt()), 0.0001)
        assertEquals(PlayerWidgetColors.contrast(0xFF123456.toInt(), 0xFFFEDCBA.toInt()), PlayerWidgetColors.contrast(0xFFFEDCBA.toInt(), 0xFF123456.toInt()), 1e-9)
    }

    @Test fun textStaysReadableOnAnyCoverColour() {
        for (tint in tints + listOf<Int?>(null)) for (dark in listOf(true, false)) {
            val p = PlayerWidgetColors.palette(tint, dark)
            val where = "tint=${tint?.toUInt()?.toString(16)} dark=$dark"
            assertTrue("ink $where", PlayerWidgetColors.contrast(p.ink, p.background) >= 4.5)
            assertTrue("muted $where", PlayerWidgetColors.contrast(p.muted, p.background) >= 4.5)
            assertTrue("accent $where", PlayerWidgetColors.contrast(p.accent, p.background) >= 4.5)
            assertTrue("heart $where", PlayerWidgetColors.contrast(p.heart, p.background) >= 3.0)
            assertTrue("track $where", PlayerWidgetColors.contrast(p.track, p.background) > 1.0)
        }
    }

    @Test fun amberButtonKeepsAReadableIcon() {
        assertTrue(PlayerWidgetColors.contrast(PlayerWidgetColors.ON_AMBER, PlayerWidgetColors.AMBER) >= 7.0)
    }

    @Test fun darkModeIsDarkAndLightModeIsLight() {
        for (tint in tints) {
            assertTrue(PlayerWidgetColors.luminance(PlayerWidgetColors.palette(tint, true).background) < 0.2)
            assertTrue(PlayerWidgetColors.luminance(PlayerWidgetColors.palette(tint, false).background) > 0.5)
        }
    }

    @Test fun withoutACoverTheAppSurfacesAreUsed() {
        assertEquals(0xFF1A1C24.toInt(), PlayerWidgetColors.palette(null, true).background)
        assertEquals(0xFFFFFFFF.toInt(), PlayerWidgetColors.palette(null, false).background)
        assertEquals(PlayerWidgetColors.AMBER, PlayerWidgetColors.palette(null, true).accent)   // amber as is on dark
        assertTrue(PlayerWidgetColors.palette(null, false).accent != PlayerWidgetColors.AMBER)  // darkened on white
    }

    @Test fun theBackgroundCarriesTheCoverHue() {
        val orange = PlayerWidgetColors.palette(0xFFC96A3A.toInt(), true).background
        val blue = PlayerWidgetColors.palette(0xFF3A6AC9.toInt(), true).background
        assertTrue(((orange shr 16) and 0xFF) > (orange and 0xFF))   // red over blue
        assertTrue((blue and 0xFF) > ((blue shr 16) and 0xFF))
    }

    @Test fun averageIgnoresTransparentPixelsAndFavoursColour() {
        assertNull(PlayerWidgetColors.average(IntArray(0)))
        assertNull(PlayerWidgetColors.average(intArrayOf(0x00FF0000, 0x00000000)))
        assertEquals(0xFF336699.toInt(), PlayerWidgetColors.average(intArrayOf(0xFF336699.toInt(), 0x00FFFFFF)))
        // 9 grey pixels and 1 vivid red: the red pulls much more than 10 %.
        val avg = PlayerWidgetColors.average(IntArray(9) { 0xFF808080.toInt() } + intArrayOf(0xFFFF0000.toInt()))!!
        assertTrue(((avg shr 16) and 0xFF) - (avg and 0xFF) > 25)
    }

    @Test fun ensureContrastMovesTowardsTheReadableSide() {
        val onWhite = PlayerWidgetColors.ensureContrast(0xFFFFB547.toInt(), 0xFFFFFFFF.toInt(), 4.5)
        assertTrue(PlayerWidgetColors.contrast(onWhite, 0xFFFFFFFF.toInt()) >= 4.5)
        val onBlack = PlayerWidgetColors.ensureContrast(0xFF202020.toInt(), 0xFF000000.toInt(), 4.5)
        assertTrue(PlayerWidgetColors.contrast(onBlack, 0xFF000000.toInt()) >= 4.5)
        assertEquals(0xFFFFB547.toInt(), PlayerWidgetColors.ensureContrast(0xFFFFB547.toInt(), 0xFF14101C.toInt(), 4.5))
    }

    // ------------------------------------------------------------ redraw throttling

    private fun playing(pos: Long = 10_000) = PlayerWidgetLogic.model(live(pos = pos), null)

    @Test fun theFirstPictureIsDrawnAtOnce() {
        assertEquals(0L, PlayerWidgetThrottle.delayMs(null, 0, 1_000, playing()))
    }

    @Test fun anIdenticalPictureIsNeverRedrawn() {
        assertNull(PlayerWidgetThrottle.delayMs(playing(), 0, 99_000, playing()))
    }

    @Test fun aChangeOfPictureWaitsOnlyForTheBurstWindow() {
        val a = playing(); val b = a.copy(playing = false)
        assertEquals(0L, PlayerWidgetThrottle.delayMs(a, 0, PlayerWidgetThrottle.STATE_MIN_MS, b))
        assertEquals(PlayerWidgetThrottle.STATE_MIN_MS - 300, PlayerWidgetThrottle.delayMs(a, 0, 300, b))
        val next = a.copy(title = "Another")
        assertEquals(0L, PlayerWidgetThrottle.delayMs(a, 0, 60_000, next))
        assertEquals(0L, PlayerWidgetThrottle.delayMs(a, 0, 60_000, a.copy(favorite = true)))
        assertEquals(0L, PlayerWidgetThrottle.delayMs(a, 0, 60_000, a.copy(coverReady = true, coverTint = 0xFF112233.toInt())))
    }

    @Test fun playingProgressIsShownAtMostEveryTwentySeconds() {
        val a = playing(10_000); val b = playing(14_000)
        assertEquals(PlayerWidgetThrottle.PROGRESS_MIN_MS - 3_000, PlayerWidgetThrottle.delayMs(a, 0, 3_000, b))
        assertEquals(0L, PlayerWidgetThrottle.delayMs(a, 0, PlayerWidgetThrottle.PROGRESS_MIN_MS, b))
        assertEquals(0L, PlayerWidgetThrottle.delayMs(a, 0, 90_000, b))
    }

    @Test fun progressOfAPausedMediaIsNotWorthADrawing() {
        val a = PlayerWidgetLogic.model(live(playing = false, pos = 10_000), null)
        val b = PlayerWidgetLogic.model(live(playing = false, pos = 14_000), null)
        assertNull(PlayerWidgetThrottle.delayMs(a, 0, 90_000, b))
    }

    @Test fun aSeekOrAPauseShowsTheNewPositionAfterTheBurstWindow() {
        val a = PlayerWidgetLogic.model(live(playing = true, pos = 10_000), null)
        val seeked = PlayerWidgetLogic.model(live(playing = true, pos = 1_000_000), null)
        assertEquals(PlayerWidgetThrottle.STATE_MIN_MS - 500, PlayerWidgetThrottle.delayMs(a, 0, 500, seeked, urgent = true))
        val pausedAt = PlayerWidgetLogic.model(live(playing = false, pos = 14_000), null)
        assertEquals(0L, PlayerWidgetThrottle.delayMs(a, 0, 5_000, pausedAt, urgent = true))
        // Even a paused media shows the seek.
        val p1 = PlayerWidgetLogic.model(live(playing = false, pos = 10_000), null)
        val p2 = PlayerWidgetLogic.model(live(playing = false, pos = 500_000), null)
        assertEquals(0L, PlayerWidgetThrottle.delayMs(p1, 0, 5_000, p2, urgent = true))
    }

    // ------------------------------------------------------------ publisher

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.publisher(feed: MutableStateFlow<PlayerWidgetFrame?>, published: MutableList<Long>) =
        PlayerWidgetPublisher(this, feed, { currentTime }, { f: PlayerWidgetFrame -> f.model }) { published += currentTime }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun publisherDrawsTheFirstFrameThenSpacesProgressOut() {
        val scope = TestScope(StandardTestDispatcher())
        val feed = MutableStateFlow<PlayerWidgetFrame?>(null)
        val times = mutableListOf<Long>()
        val pub = scope.publisher(feed, times)
        pub.offer(PlayerWidgetFrame(playing(10_000)))
        scope.runCurrent()
        assertEquals(listOf(0L), times)
        pub.offer(PlayerWidgetFrame(playing(14_000)))                    // progress only: waits for the window
        scope.runCurrent()
        assertEquals(listOf(0L), times)
        scope.advanceTimeBy(PlayerWidgetThrottle.PROGRESS_MIN_MS - 1); scope.runCurrent()
        assertEquals(listOf(0L), times)
        scope.advanceTimeBy(2); scope.runCurrent()
        assertEquals(2, times.size)
        assertEquals("0:14", feed.value!!.model.elapsedText)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun publisherKeepsOnlyTheLatestOfABurstAndForceNowSkipsTheWait() {
        val scope = TestScope(StandardTestDispatcher())
        val feed = MutableStateFlow<PlayerWidgetFrame?>(null)
        val times = mutableListOf<Long>()
        val pub = scope.publisher(feed, times)
        val a = playing()
        pub.offer(PlayerWidgetFrame(a)); scope.runCurrent()
        pub.offer(PlayerWidgetFrame(a.copy(title = "B"))); scope.runCurrent()
        pub.offer(PlayerWidgetFrame(a.copy(title = "C"))); scope.runCurrent()
        scope.advanceTimeBy(PlayerWidgetThrottle.STATE_MIN_MS + 1); scope.runCurrent()
        assertEquals("C", feed.value!!.model.title)
        assertEquals(2, times.size)                                       // A, then C (B was replaced)
        pub.forceNow(PlayerWidgetFrame(PlayerWidgetLogic.model(null, null))); scope.runCurrent()
        assertEquals(PlayerWidgetKind.EMPTY, feed.value!!.model.kind)
        assertEquals(3, times.size)
        assertNotNull(feed.value)
    }
}

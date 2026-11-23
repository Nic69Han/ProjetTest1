package app.grappin

import app.grappin.player.ScanRow
import app.grappin.welcome.FirstRun
import app.grappin.welcome.PhoneStep
import app.grappin.welcome.PhoneStepMachine
import app.grappin.welcome.SummaryCover
import app.grappin.welcome.SummaryCovers
import app.grappin.welcome.WelcomeLogic
import app.grappin.welcome.WelcomeNav
import app.grappin.welcome.WelcomeState
import app.grappin.welcome.WelcomeType
import app.grappin.welcome.WelcomeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WelcomeLogicTest {
    // ---------------------------------------------------------------- first run

    @Test fun aFreshInstallSeesTheWelcome() {
        assertEquals(FirstRun.SHOW, WelcomeLogic.firstRun(welcomeSeen = 0, legacyIntroSeen = 0))
    }

    @Test fun anInstallUpdatedFromAnEarlierBetaIsNeverForced() {
        assertEquals(FirstRun.EXISTING_USER, WelcomeLogic.firstRun(welcomeSeen = 0, legacyIntroSeen = 1))
    }

    @Test fun finishedPagesAreDoneWhateverTheLegacyRecord() {
        assertEquals(FirstRun.DONE, WelcomeLogic.firstRun(WelcomeLogic.CURRENT_VERSION, 0))
        assertEquals(FirstRun.DONE, WelcomeLogic.firstRun(WelcomeLogic.CURRENT_VERSION + 1, 1))
    }

    @Test fun theStateIsShownOnceThenOnlyOnDemand() {
        var seen = 0
        var writes = 0
        val first = WelcomeState({ seen }, { 0 }, { seen = it; writes++ })
        assertTrue(first.visible.value); assertTrue(first.pending)
        assertTrue("the first run says so (the notification question follows)", first.finish())
        assertFalse(first.visible.value); assertFalse(first.pending)
        assertEquals(WelcomeLogic.CURRENT_VERSION, seen); assertEquals(1, writes)

        val second = WelcomeState({ seen }, { 0 }, { seen = it; writes++ })   // next launch
        assertFalse(second.visible.value)
        second.reopen()                                                        // "Revoir la présentation"
        assertTrue(second.visible.value)
        assertFalse("a revisit is not a first run", second.finish())
        assertFalse(second.visible.value); assertEquals(1, writes)
    }

    @Test fun anExistingUserOnlySeesItFromSettings() {
        var seen = 0
        val s = WelcomeState({ seen }, { 1 }, { seen = it })
        assertFalse(s.visible.value); assertFalse(s.pending)
        s.reopen()
        assertTrue(s.visible.value)
        assertFalse(s.finish())
        assertFalse(s.visible.value)
    }

    @Test fun aSharedLinkPostponesTheWelcomeWithoutRecordingIt() {
        var seen = 0
        val s = WelcomeState({ seen }, { 0 }, { seen = it })
        s.postpone()
        assertFalse(s.visible.value); assertEquals(0, seen)
        assertTrue(WelcomeState({ seen }, { 0 }, { seen = it }).visible.value)   // back at the next launch
    }

    // ---------------------------------------------------------------- navigation

    @Test fun nextWalksThePagesThenEnds() {
        var n = WelcomeNav()
        val seen = ArrayList<Int>()
        repeat(WelcomeLogic.PAGE_COUNT - 1) { n = n.next(); seen += n.page }
        assertEquals(listOf(1, 2, 3), seen); assertFalse(n.done)
        n = n.next()
        assertTrue(n.done); assertEquals(3, n.page)
        assertEquals(n, n.next())   // nothing moves once ended
    }

    @Test fun previousGoesBackThenLeavesInsteadOfLooping() {
        val n = WelcomeNav(2).previous()
        assertEquals(1, n.page); assertFalse(n.done)
        val first = WelcomeNav(0).previous()
        assertTrue("Back on the first page ends the pages (recorded as seen: they do not come back)", first.done)
        assertEquals(first, first.previous())
    }

    @Test fun skipEndsFromAnyPageAndOnlyTheLastHasNoSkip() {
        for (p in 0 until WelcomeLogic.PAGE_COUNT) assertTrue(WelcomeNav(p).skip().done)
        assertTrue(WelcomeNav(0).canSkip && WelcomeNav(2).canSkip)
        assertFalse(WelcomeNav(3).canSkip)
    }

    @Test fun aSwipeIsClamped() {
        assertEquals(0, WelcomeNav().settled(-4).page)
        assertEquals(3, WelcomeNav().settled(9).page)
        assertEquals(2, WelcomeNav().settled(2).page)
    }

    // ---------------------------------------------------------------- the phone summary

    private val covers = listOf(SummaryCover("content://a/1", false, "Disc"), SummaryCover("content://v/2", true, "Clip"))

    @Test fun grantedThenScannedGivesTheCounts() {
        var s: PhoneStep = PhoneStep.Idle
        s = PhoneStepMachine.accept(s, granted = true)
        assertEquals(PhoneStep.Scanning, s)
        s = PhoneStepMachine.scanned(s, 1326, 86, covers)
        assertEquals(PhoneStep.Found(1326, 86, covers), s)
        assertFalse(s.isNeutral)
    }

    @Test fun askedThenGrantedScansAndDeniedIsNeutral() {
        var s = PhoneStepMachine.accept(PhoneStep.Idle, granted = false)
        assertEquals(PhoneStep.Asking, s)
        assertEquals(PhoneStep.Scanning, PhoneStepMachine.permissionResult(s, true))
        s = PhoneStepMachine.permissionResult(s, false)
        assertEquals(PhoneStep.Denied, s); assertTrue(s.isNeutral)
    }

    @Test fun skippedIsNeutralAndFinalForThePage() {
        val s = PhoneStepMachine.skip(PhoneStep.Idle)
        assertEquals(PhoneStep.Skipped, s); assertTrue(s.isNeutral)
        assertEquals(s, PhoneStepMachine.accept(s, true))                 // nothing restarts by itself
        assertEquals(s, PhoneStepMachine.permissionResult(s, true))
        assertEquals(s, PhoneStepMachine.enter(s, true))
    }

    @Test fun anEmptyScanIsNeutral() {
        val s = PhoneStepMachine.scanned(PhoneStep.Scanning, 0, 0, emptyList())
        assertEquals(PhoneStep.Empty, s); assertTrue(s.isNeutral)
    }

    @Test fun aGrantedPermissionStartsTheSummaryOnArrivalButNothingElseDoes() {
        assertEquals(PhoneStep.Scanning, PhoneStepMachine.enter(PhoneStep.Idle, granted = true))
        assertEquals(PhoneStep.Idle, PhoneStepMachine.enter(PhoneStep.Idle, granted = false))   // never asks by itself
        assertEquals(PhoneStep.Asking, PhoneStepMachine.enter(PhoneStep.Asking, granted = true))
    }

    @Test fun lateAnswersAreIgnoredOutOfOrder() {
        assertEquals(PhoneStep.Idle, PhoneStepMachine.permissionResult(PhoneStep.Idle, true))
        assertEquals(PhoneStep.Idle, PhoneStepMachine.scanned(PhoneStep.Idle, 5, 5, covers))
        val found = PhoneStep.Found(1, 1, covers)
        assertEquals(found, PhoneStepMachine.scanned(found, 9, 9, covers))
    }

    @Test fun aWithdrawnPermissionGoesBackToTheQuestion() {
        assertEquals(PhoneStep.Idle, PhoneStepMachine.revoked(PhoneStep.Found(3, 0, covers), granted = false))
        assertEquals(PhoneStep.Asking, PhoneStepMachine.revoked(PhoneStep.Asking, granted = false))   // the dialog is up
        assertEquals(PhoneStep.Denied, PhoneStepMachine.revoked(PhoneStep.Denied, granted = false))
        val f = PhoneStep.Found(3, 0, covers)
        assertEquals(f, PhoneStepMachine.revoked(f, granted = true))
    }

    @Test fun theStepSurvivesRotation() {
        val all = listOf(PhoneStep.Idle, PhoneStep.Asking, PhoneStep.Scanning, PhoneStep.Empty, PhoneStep.Denied, PhoneStep.Skipped, PhoneStep.Found(1326, 86, covers), PhoneStep.Found(2, 0, emptyList()))
        for (s in all) assertEquals(s, PhoneStepMachine.decode(PhoneStepMachine.encode(s)))
        assertEquals(PhoneStep.Idle, PhoneStepMachine.decode(emptyList()))
        assertEquals(PhoneStep.Idle, PhoneStepMachine.decode(listOf("???")))
    }

    // ---------------------------------------------------------------- covers and types

    private fun row(id: Long, name: String, mime: String, added: Long, album: String? = null, uri: String = "content://x/$id") = ScanRow(
        id = id, name = name, mime = mime, relativePath = "Music/", addedSeconds = added, durationMs = 200_000, sizeBytes = 5_000_000, modifiedSeconds = added,
        artist = null, album = album, albumArtist = null, uri = uri, owned = false,
    )

    @Test fun theStackHasOneCoverPerAlbumAndTwoVideos() {
        val rows = (1..10).map { row(it.toLong(), "t$it.mp3", "audio/mpeg", it.toLong(), album = if (it <= 6) "Same" else "A$it") } +
            (11..14).map { row(it.toLong(), "v$it.mp4", "video/mp4", it.toLong()) }
        val c = SummaryCovers.pick(rows)
        assertEquals(SummaryCovers.MAX, c.size)
        assertEquals(2, c.count { it.video })
        val albums = c.filter { !it.video }.map { it.seed }
        assertEquals(albums.size, albums.toSet().size)   // no album twice
    }

    @Test fun fewAlbumsAreFilledWithOtherTracksAndNothingIsInvented() {
        val rows = (1..3).map { row(it.toLong(), "t$it.mp3", "audio/mpeg", it.toLong(), album = "Same") }
        val c = SummaryCovers.pick(rows)
        assertEquals(3, c.size); assertTrue(c.none { it.video })
        assertTrue(SummaryCovers.pick(emptyList()).isEmpty())
    }

    @Test fun onlyVideosFillTheStack() {
        val rows = (1..8).map { row(it.toLong(), "v$it.mp4", "video/mp4", it.toLong()) }
        val c = SummaryCovers.pick(rows)
        assertEquals(SummaryCovers.MAX, c.size); assertTrue(c.all { it.video })
    }

    @Test fun theNewsPillAppearsOnlyWhenTheExplorerHasThatType() {
        val base = listOf("ALL", "MUSIC", "VIDEOS", "PODCASTS", "RADIOS", "BOOKS")
        assertEquals(listOf(WelcomeType.MUSIC, WelcomeType.VIDEOS, WelcomeType.PODCASTS, WelcomeType.RADIOS, WelcomeType.BOOKS), WelcomeTypes.of(base))
        assertEquals(WelcomeType.NEWS, WelcomeTypes.of(base + "NEWS").last())
    }
}

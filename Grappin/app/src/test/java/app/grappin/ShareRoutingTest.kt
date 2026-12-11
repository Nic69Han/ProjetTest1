package app.grappin

import app.grappin.data.ShareMode
import app.grappin.player.AutoKeep
import app.grappin.player.GateDecision
import app.grappin.player.StreamGate
import app.grappin.share.LinkShape
import app.grappin.share.PlaylistAdd
import app.grappin.share.ShareAction
import app.grappin.share.ShareRouting
import app.grappin.streaming.MatchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShareRoutingTest {
    private val spotifyTrack = "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC"
    private val spotifyAlbum = "https://open.spotify.com/album/4uLU6hMCjMI75M1A2tKUQC"
    private val deezerShort = "https://link.deezer.com/s/abc123"
    private val youtube = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
    private val directFile = "https://example.org/audio/episode.mp3"

    @Test fun theShapeOfWhatIsShared() {
        assertEquals(LinkShape.STREAM_TRACK, ShareRouting.shapeOf("Listen: $spotifyTrack"))
        assertEquals(LinkShape.STREAM_OTHER, ShareRouting.shapeOf(spotifyAlbum))
        assertEquals(LinkShape.STREAM_SHORT, ShareRouting.shapeOf(deezerShort))
        assertEquals(LinkShape.WEB_SINGLE, ShareRouting.shapeOf(youtube))
        assertEquals(LinkShape.WEB_SINGLE, ShareRouting.shapeOf("look $directFile !"))
        assertEquals(LinkShape.MULTI, ShareRouting.shapeOf("$youtube $directFile"))
        assertEquals(LinkShape.MULTI, ShareRouting.shapeOf("$spotifyTrack $youtube"))
        assertEquals(LinkShape.MULTI, ShareRouting.shapeOf("ftp://example.org/file.bin"))
        assertEquals(LinkShape.NONE, ShareRouting.shapeOf("no link here"))
    }

    @Test fun playModePlaysASingleItemAndKeepsEverythingElseOnTheReviewPage() {
        assertEquals(ShareAction.PlayStreamingTrack, ShareRouting.decide(ShareMode.PLAY, LinkShape.STREAM_TRACK))
        assertEquals(ShareAction.PlayStreamingTrack, ShareRouting.decide(ShareMode.PLAY, LinkShape.STREAM_SHORT))
        assertEquals(ShareAction.PlayWeb, ShareRouting.decide(ShareMode.PLAY, LinkShape.WEB_SINGLE))
        assertEquals(ShareAction.PlayFile("content://kept/1"), ShareRouting.decide(ShareMode.PLAY, LinkShape.WEB_SINGLE, "content://kept/1"))
        for (s in listOf(LinkShape.STREAM_OTHER, LinkShape.MULTI, LinkShape.NONE)) assertEquals(s.name, ShareAction.Review, ShareRouting.decide(ShareMode.PLAY, s))
    }

    @Test fun askModeIsTodaysReviewPageForEverything() {
        for (s in LinkShape.entries) assertEquals(s.name, ShareAction.Review, ShareRouting.decide(ShareMode.ASK, s, "content://kept/1"))
    }

    @Test fun downloadModeQueuesWebLinksAndLeavesTheStreamingServicesToTheReviewPage() {
        assertEquals(ShareAction.DownloadAfterAnalysis, ShareRouting.decide(ShareMode.DOWNLOAD, LinkShape.WEB_SINGLE))
        assertEquals(ShareAction.DownloadAfterAnalysis, ShareRouting.decide(ShareMode.DOWNLOAD, LinkShape.MULTI))
        for (s in listOf(LinkShape.STREAM_TRACK, LinkShape.STREAM_SHORT, LinkShape.STREAM_OTHER, LinkShape.NONE)) assertEquals(s.name, ShareAction.Review, ShareRouting.decide(ShareMode.DOWNLOAD, s))
        // Never played in download mode, even when kept.
        assertEquals(ShareAction.DownloadAfterAnalysis, ShareRouting.decide(ShareMode.DOWNLOAD, LinkShape.WEB_SINGLE, "content://kept/1"))
    }

    @Test fun aSureMatchPlaysAGoodOneToCheckPlaysAnythingElseNever() {
        assertTrue(ShareRouting.acceptMatch(MatchState.MATCH, 72, false))
        assertTrue(ShareRouting.acceptMatch(MatchState.CHECK, 60, false))
        assertFalse(ShareRouting.acceptMatch(MatchState.CHECK, 59, false))
        assertFalse(ShareRouting.acceptMatch(MatchState.NOT_FOUND, 90, false))
        assertFalse(ShareRouting.acceptMatch(MatchState.PROTECTED, 90, true))
        assertFalse("a protected version is never played", ShareRouting.acceptMatch(MatchState.MATCH, 100, true))
        assertFalse(ShareRouting.acceptMatch(null, 100, false))
    }

    @Test fun theWifiQuestionIsTheSameWhateverTheRoute() {
        // The routing never looks at the network: the player's gate decides, with its ask-once flow.
        assertEquals(ShareAction.PlayWeb, ShareRouting.decide(ShareMode.PLAY, LinkShape.WEB_SINGLE))
        assertEquals(GateDecision.ASK_MOBILE, StreamGate.decide(online = true, unmetered = false, wifiOnly = true, mobileApproved = false))
        assertEquals(GateDecision.ALLOW, StreamGate.decide(online = true, unmetered = false, wifiOnly = true, mobileApproved = true))
        assertEquals(GateDecision.OFFLINE, StreamGate.decide(online = false, unmetered = false, wifiOnly = false, mobileApproved = false))
    }

    @Test fun theFirstPlayOfAShareNeverKeepsAndAReplayStillDoes() {
        assertFalse(AutoKeep.shouldKeep(true, 1, 100L, 200L, alreadyKept = false, alreadyOnPhone = false))
        assertTrue(AutoKeep.shouldKeep(true, 2, 100L, 200L, alreadyKept = false, alreadyOnPhone = false))
        val src = File("src/main/java/app/grappin/ui/ShareController.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/ui/ShareController.kt") }.readText()
        assertFalse("sharing must not count a completion", src.contains("noteCompleted") || src.contains("recordCompletion"))
    }

    @Test fun journalLinesAreCodesOnly() {
        assertEquals("play", ShareRouting.journalMode(ShareMode.PLAY))
        assertEquals("single", ShareRouting.journalShape(LinkShape.WEB_SINGLE))
        assertEquals("multi", ShareRouting.journalShape(LinkShape.MULTI))
        val src = File("src/main/java/app/grappin/ui/ShareController.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/ui/ShareController.kt") }.readText()
        for (call in Regex("""JournalEvents\.share\(([^)]*)\)""").findAll(src)) assertFalse(call.value, call.value.contains("url") || call.value.contains("title"))
    }

    @Test fun noAnalyticsEventAndNothingReferencesThePrivateSection() {
        val root = File("src/main/java/app/grappin").let { if (it.isDirectory) it else File("app/src/main/java/app/grappin") }
        for (f in listOf("ui/ShareController.kt", "share/ShareRouting.kt", "ui/AddToPlaylistUi.kt", "player/KeepAwake.kt")) {
            val t = File(root, f).readText()
            assertFalse(f, t.contains("app.grappin.adult"))
            assertFalse(f, t.contains("Analytics."))
        }
    }

    // ---- what a hostile share can do

    @Test fun onlyWebAddressesCanPlayNeverFileContentOrIntentOnes() {
        for (t in listOf("file:///sdcard/a.mp3", "content://com.evil/a.mp3", "intent://x#Intent;scheme=http;end", "javascript:alert(1)", "data:audio/mp3;base64,AAAA")) {
            assertEquals(t, LinkShape.NONE, ShareRouting.shapeOf(t))
        }
        assertEquals(LinkShape.MULTI, ShareRouting.shapeOf("sftp://host/a.mp3"))
    }

    @Test fun anAddressOfThePhoneOrTheLocalNetworkIsNeverPlayedByItself() {
        for (u in listOf(
            "http://localhost:8080/a.mp3", "http://127.0.0.1/a.mp3", "http://10.0.0.5/a", "http://172.20.1.1/a", "http://192.168.1.10:8096/a.mkv",
            "http://169.254.169.254/latest/meta-data/", "http://metadata.google.internal/x", "http://nas.local/a.mp3", "http://[::1]/a", "http://[fe80::1]/a",
            "http://[fd00::2]/a", "http://[::ffff:127.0.0.1]/a", "http://2130706433/a", "http://0x7f.0.0.1/a", "http://0177.0.0.1/a", "http://0.0.0.0/a",
            "http://user@127.0.0.1/a", "http://%31%32%37.0.0.1/a", "http://100.64.0.1/a", "http:///a",
        )) assertTrue(u, ShareRouting.isLocalAddress(u))
        for (u in listOf(youtube, directFile, "https://8.8.8.8/a.mp3", "https://cdn.deadbeef.com/a.mp3", "https://172.32.0.1/a", "https://[2001:db8::1]/a")) {
            assertFalse(u, ShareRouting.isLocalAddress(u))
        }
        assertEquals(ShareAction.Review, ShareRouting.decide(ShareMode.PLAY, LinkShape.WEB_SINGLE, local = true))
        // Kept in the library: it plays from its file, the address is not fetched.
        assertEquals(ShareAction.PlayFile("content://kept/1"), ShareRouting.decide(ShareMode.PLAY, LinkShape.WEB_SINGLE, "content://kept/1", local = true))
    }

    @Test fun theSameShareTwiceWithinAFewSecondsIsHandledOnce() {
        assertFalse(ShareRouting.isRepeat(null, 0, "a", 1_000, 5_000))
        assertTrue(ShareRouting.isRepeat("a", 1_000, "a", 5_999, 5_000))
        assertFalse(ShareRouting.isRepeat("a", 1_000, "a", 6_000, 5_000))
        assertFalse(ShareRouting.isRepeat("a", 1_000, "b", 1_500, 5_000))
        assertFalse("a clock that went back is not a repeat", ShareRouting.isRepeat("a", 9_000, "a", 1_000, 5_000))
    }

    @Test fun aNewShareCancelsTheOneBeingPreparedAndNeverPausesTheSameTitle() {
        val src = File("src/main/java/app/grappin/ui/ShareController.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/ui/ShareController.kt") }.readText()
        assertTrue(src.contains("job?.cancel()"))
        assertTrue("a hidden package does not outlive a cancelled share", src.contains("grabber.removePackage(pkg.id)\n            throw e"))
        assertTrue("sharing what plays now must not toggle it off", src.contains("resumeIfPlaying"))
        val lib = File("src/main/java/app/grappin/ui/LibraryController.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/ui/LibraryController.kt") }.readText()
        assertTrue("two shares at once never make two Shared playlists", Regex("""fun addToShared\(t: PlaylistTarget\) = playlistWrites\.withLock""").containsMatchIn(lib))
        val act = File("src/main/java/app/grappin/MainActivity.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/MainActivity.kt") }.readText()
        assertTrue("a share is not handled again when the activity is recreated", act.contains("if (savedInstanceState == null &&"))
    }

    // ---- the "Shared" playlist and the "+"

    private val yt = "stream:https://www.youtube.com/watch?v=abcdefghijk"

    @Test fun aTitleIsAddedOnceWhateverTheSpellingOfItsAddress() {
        assertEquals(listOf(yt), PlaylistAdd.added(emptyList(), yt))
        assertNull(PlaylistAdd.added(listOf(yt), yt))
        assertNull(PlaylistAdd.added(listOf(yt), "stream:https://youtu.be/abcdefghijk?si=tracking"))
        assertEquals(listOf(yt, "stream:https://www.youtube.com/watch?v=zzzzzzzzzzz"), PlaylistAdd.added(listOf(yt), "stream:https://www.youtube.com/watch?v=zzzzzzzzzzz"))
    }

    @Test fun aKeptFileIsTheSameTitleAsItsStream() {
        val origin = mapOf("content://f/1" to "https://www.youtube.com/watch?v=abcdefghijk")
        assertNull(PlaylistAdd.added(listOf("content://f/1"), yt) { origin[it] })
        assertNull(PlaylistAdd.added(listOf(yt), "content://f/1") { origin[it] })
        assertEquals(listOf("content://f/1", "content://f/2"), PlaylistAdd.added(listOf("content://f/1"), "content://f/2") { origin[it] })
    }

    @Test fun keepingATitleTurnsItsStreamEntryIntoItsFileWithoutDoubles() {
        val files = mapOf("https://www.youtube.com/watch?v=abcdefghijk" to "content://f/1")
        assertEquals(listOf("a", "content://f/1", "b"), PlaylistAdd.rekey(listOf("a", yt, "b"), files))
        assertEquals(listOf("content://f/1", "b"), PlaylistAdd.rekey(listOf("content://f/1", yt, "b"), files))
        assertEquals(listOf(yt), PlaylistAdd.rekey(listOf(yt), emptyMap()))
        assertEquals(listOf(yt), PlaylistAdd.replacedStreams(listOf(yt, "a"), listOf("content://f/1", "a")))
    }

    @Test fun theSheetListsTheLastUsedPlaylistFirst() {
        val pls = listOf(1L to "Focus", 2L to "Road trip", 3L to "Shared")
        assertEquals(listOf(3L, 1L, 2L), PlaylistAdd.sheetRows(pls, 3).map { it.id })
        assertTrue(PlaylistAdd.sheetRows(pls, 3).first().recent)
        assertEquals(listOf(1L, 2L, 3L), PlaylistAdd.sheetRows(pls, 0).map { it.id })
        assertEquals("a deleted last playlist is not shown", listOf(1L, 2L, 3L), PlaylistAdd.sheetRows(pls, 99).map { it.id })
        assertTrue(PlaylistAdd.sheetRows(emptyList(), 5).isEmpty())
    }

    @Test fun aNewPlaylistGetsAUniqueCleanName() {
        assertEquals("Chill", PlaylistAdd.newName("  Chill ", listOf("Focus")))
        assertEquals("focus (2)", PlaylistAdd.newName("focus", listOf("Focus")))
        assertNull(PlaylistAdd.newName("   ", emptyList()))
        assertEquals(60, PlaylistAdd.newName("x".repeat(80), emptyList())!!.length)
    }

    @Test fun theSharedPlaylistIsRememberedWhileItExists() {
        assertNull(PlaylistAdd.sharedPlaylistId(listOf(1, 2), 0))
        assertNull(PlaylistAdd.sharedPlaylistId(listOf(1, 2), 7))
        assertEquals(2L, PlaylistAdd.sharedPlaylistId(listOf(1, 2), 2))
    }

    // ---- resources

    @Test fun everyNewStringExistsInTheSixLanguages() {
        val res = File("src/main/res").let { if (it.isDirectory) it else File("app/src/main/res") }
        val keys = listOf("st_share_title", "st_share_play", "st_share_ask", "st_share_download", "kw_downloads_share", "pl_add_cd", "pl_added_to", "pl_shared_name", "pl_recent", "share_preparing", "share_review", "pl_sheet_title")
        for (d in listOf("values", "values-fr", "values-es", "values-pt", "values-pt-rBR", "values-zh-rCN")) {
            val t = File(res, "$d/strings.xml").readText()
            for (k in keys) assertTrue("$d/$k", Regex("""name="$k">[^<]+<""").containsMatchIn(t))
            assertTrue("$d pl_added_to keeps its name", Regex("""name="pl_added_to">[^<]*%1\${'$'}s""").containsMatchIn(t))
        }
        val fr = File(res, "values-fr/strings.xml").readText()
        assertTrue(fr.contains(">Partagés<"))
        assertFalse("vouvoiement", Regex("""name="share_preparing">[^<]*\b(ton|ta|tes)\b""").containsMatchIn(fr))
    }
}

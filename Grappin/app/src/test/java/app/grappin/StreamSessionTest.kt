package app.grappin

import app.grappin.data.DownloadKind
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.engine.media.MediaPreset
import app.grappin.engine.media.MediaOptions
import app.grappin.engine.media.PlaylistSlot
import app.grappin.engine.media.TrackTags
import app.grappin.engine.media.YtDlpArgs
import app.grappin.player.PlaylistOps
import app.grappin.streaming.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamSessionTest {
    private fun cand(n: Int, title: String = "x", sec: Long = 200) = SourceCandidate("https://v/$n", title, "Band - Topic", sec)
    private fun scored(n: Int, state: MatchState, reason: CheckReason? = null) = ScoredCandidate(cand(n), 80, state, reason, 0)
    private fun match(state: MatchState, vararg versions: ScoredCandidate) =
        TrackMatch(state, versions.firstOrNull().takeIf { state != MatchState.NOT_FOUND }, versions.toList())

    private fun session(): StreamSession {
        val tracks = (1..4).map { StreamTrack("Song $it", listOf("Band"), "Album", 200_000, coverUrl = "https://c/$it", position = it) }
        val col = StreamCollection(StreamKind.PLAYLIST, StreamService.SPOTIFY, "Road Trip 2026", "https://c/p", tracks, owner = "me")
        var s = StreamSession(1, "https://open.spotify.com/playlist/x", StreamService.SPOTIFY, StreamPhase.RESULTS, collection = col,
            rows = tracks.mapIndexed { i, t -> StreamRow(i, t) })
        s = s.withMatch(0, match(MatchState.MATCH, scored(10, MatchState.MATCH)))
        s = s.withMatch(1, match(MatchState.CHECK, scored(11, MatchState.CHECK, CheckReason.Similarity), scored(12, MatchState.CHECK)))
        s = s.withMatch(2, match(MatchState.NOT_FOUND))
        s = s.withMatch(3, match(MatchState.MATCH, scored(13, MatchState.MATCH)))
        return s
    }

    @Test fun countsAndDefaults() {
        val s = session()
        assertEquals(4, s.searched)
        assertEquals(1, s.checkCount)
        assertEquals(1, s.missingCount)
        assertEquals(3, s.foundCount)
        // Found titles, even those to check, are ticked; the missing one is not.
        assertEquals(listOf(0, 1, 3), s.selectedRows.map { it.index })
        assertEquals(3, s.downloadCount)
    }

    private fun locked(n: Int) = ScoredCandidate(cand(n).copy(isProtected = true), 80, MatchState.MATCH, null, 0)

    @Test fun allProtectedRowIsProtectedUntickedAndNotCounted() {
        var s = session()
        // Row 2: only protected versions were found.
        s = s.withMatch(2, TrackMatch(MatchState.PROTECTED, locked(20), listOf(locked(20), locked(21))))
        val r = s.rows[2]
        assertEquals(MatchState.PROTECTED, r.state)
        assertFalse(r.included)
        assertFalse(r.downloadable)
        assertEquals(1, s.protectedCount)
        assertEquals(0, s.missingCount)
        assertEquals(3, s.foundCount)
        assertEquals(listOf(0, 1, 3), s.selectedRows.map { it.index })
        assertEquals(3, s.downloadCount)
        // Toggling it does nothing; the row still opens the sheet of versions.
        assertFalse(s.toggleRow(2).rows[2].included)
        assertTrue(s.canPick(r))
        assertFalse(s.trackDownloads(null).any { it.url.endsWith("/20") })
    }

    @Test fun protectedVersionCannotBeChosenAndIsNotDownloaded() {
        var s = session().withMatch(1, match(MatchState.CHECK, scored(11, MatchState.CHECK), locked(14)))
        s = s.choose(1, "https://v/14")
        assertNull(s.rows[1].chosenUrl)
        assertEquals("https://v/11", s.rows[1].version!!.candidate.url)
        // A row whose proposed version is unprotected still lists the protected one in its sheet.
        assertTrue(s.rows[1].match!!.candidates.any { it.candidate.isProtected })
        assertTrue(s.canPick(s.rows[1]))
        // If a row's chosen version were protected, it shows the chip and leaves the count.
        val forced = s.rows[1].copy(chosenUrl = "https://v/14", included = true)
        assertEquals(MatchState.PROTECTED, forced.state)
        val s2 = s.copy(rows = s.rows.map { if (it.index == 1) forced else it })
        assertEquals(2, s2.downloadCount)
        assertFalse(s2.trackDownloads(null).any { it.url.endsWith("/14") })
    }

    @Test fun filters() {
        val s = session()
        assertEquals(4, s.visibleRows().size)
        assertEquals(listOf(1), s.copy(filter = StreamFilter.CHECK).visibleRows().map { it.index })
        assertEquals(listOf(2), s.copy(filter = StreamFilter.NOT_FOUND).visibleRows().map { it.index })
    }

    @Test fun toggleSkipChoose() {
        var s = session().toggleRow(0)
        assertFalse(s.rows[0].included)
        s = s.toggleRow(2) // nothing to download: stays unticked
        assertFalse(s.rows[2].included)
        s = s.choose(1, "https://v/12")
        assertEquals("https://v/12", s.rows[1].version!!.candidate.url)
        assertEquals(MatchState.MATCH, s.rows[1].state)
        assertEquals(0, s.checkCount)
        val unchanged = s.choose(1, "https://v/unknown")
        assertEquals("https://v/12", unchanged.rows[1].chosenUrl)
        s = s.copy(pickingIndex = 1).skip(1)
        assertFalse(s.rows[1].included)
        assertNull(s.pickingIndex)
    }

    @Test fun downloadsCarryTagsPresetAndPlaylistSlot() {
        val s = session().copy(format = StreamFormat.OPUS).choose(1, "https://v/12")
        val d = s.trackDownloads(playlistId = 7)
        assertEquals(listOf("https://v/10", "https://v/12", "https://v/13"), d.map { it.url })
        assertTrue(d.all { it.kind == DownloadKind.MEDIA && it.packageName == "Road Trip 2026" })
        assertEquals("https://c/1", d[0].thumbnailUrl)
        val o = MediaOptionsCodec.fromJson(d[1].ytdlpOptions)
        assertEquals(MediaPreset.AUDIO_OPUS, o.preset)
        assertEquals(TrackTags("Song 2", "Band", "Album", null, 2), o.tags)
        assertEquals(PlaylistSlot(7, 1), o.playlist)
    }

    @Test fun tagsAndListCanBeOff() {
        val d = session().copy(writeTags = false).trackDownloads(null)
        val o = MediaOptionsCodec.fromJson(d[0].ytdlpOptions)
        assertNull(o.tags); assertNull(o.playlist)
    }

    @Test fun estimates() {
        val s = session()
        // 3 tracks of 200 s at 245 kbit/s
        assertEquals(3 * 200L * 245_000 / 8, s.estimatedBytes)
        assertTrue(s.copy(format = StreamFormat.M4A).estimatedBytes < s.estimatedBytes)
    }

    @Test fun podcastSelection() {
        val eps = (1..3).map { PodcastEpisode("Ep $it", "https://cdn/e$it.mp3", null, 100, 1000L * it, "audio/mpeg", it, null) }
        val col = StreamCollection(StreamKind.SHOW, StreamService.DEEZER, "Show", null, emptyList())
        var s = StreamSession(2, "u", StreamService.DEEZER, StreamPhase.PODCAST, collection = col,
            feed = PodcastFeed("Show", null, eps), episodes = eps.mapIndexed { i, e -> EpisodeRow(e, i < 2) })
        assertTrue(s.isPodcast)
        assertEquals(2, s.downloadCount)
        assertEquals(3000L, s.estimatedBytes)
        s = s.toggleEpisode(2).setAllEpisodes(false)
        assertEquals(0, s.downloadCount)
        s = s.setAllEpisodes(true)
        val d = s.episodeDownloads()
        assertEquals(listOf("Ep 1.mp3", "Ep 2.mp3", "Ep 3.mp3"), d.map { it.fileName })
        assertTrue(d.all { it.kind == null && it.packageName == "Show" })
    }

    // ---- tag arguments and name template
    @Test fun tagArgumentsEscapeSpecialCharacters() {
        val a = YtDlpArgs.download(MediaOptions(MediaPreset.AUDIO_MP3, tags = TrackTags("100% Pure: Live", "AC/DC", "Album", null, 3)), "/out")
        assertEquals("100%% Pure: Live.%(ext)s", a[a.indexOf("-o") + 1])
        assertTrue("--embed-metadata" in a)
        val rules = a.filterIndexed { i, _ -> i > 0 && a[i - 1] == "--parse-metadata" }
        assertEquals("100%% Pure\\: Live%(x|)s:%(meta_title)s", rules[0])
        assertEquals("AC/DC%(x|)s:%(meta_artist)s", rules[1])
        assertTrue(rules.contains("3%(x|)s:%(meta_track)s"))
        assertTrue(rules.none { it.contains("meta_album_artist") })
    }

    @Test fun tagsForceMetadataStepAndOpusSkipsThumbnail() {
        val a = YtDlpArgs.download(MediaOptions(MediaPreset.AUDIO_OPUS, embedMetadata = false, tags = TrackTags("T", "A")), "/out")
        assertTrue("--embed-metadata" in a)
        assertFalse("--embed-thumbnail" in a)
        assertEquals(listOf("-x", "--audio-format", "opus"), a.subList(a.indexOf("-x"), a.indexOf("-x") + 3))
        val plain = YtDlpArgs.download(MediaOptions(MediaPreset.AUDIO_MP3), "/out")
        assertEquals(YtDlpArgs.OUTPUT_TEMPLATE, plain[plain.indexOf("-o") + 1])
        assertFalse("--parse-metadata" in plain)
    }

    @Test fun nameTemplateCutsBeforeEscapingAndNeutralisesVariables() {
        // A cut in the middle of "%%" would leave a lone "%" in front of ".%(ext)s".
        val t = YtDlpArgs.nameTemplate("a".repeat(199) + "%%%")
        assertEquals("a".repeat(199) + "%%.%(ext)s", t)
        // At most 200 bytes of UTF-8, never a split character.
        assertEquals("音".repeat(66) + ".%(ext)s", YtDlpArgs.nameTemplate("音".repeat(100)))
        // "$HOME" would be expanded by the engine; a lone "$" is harmless.
        assertEquals("Ca\uFF04h \uFF04{X} 5 $.%(ext)s", YtDlpArgs.nameTemplate("Ca\$h \${X} 5 $"))
    }

    @Test fun shortLinksOnlyRedirectToServiceHosts() {
        assertTrue(OkHttpStreamFetcher.isAllowedRedirectHost("open.spotify.com"))
        assertTrue(OkHttpStreamFetcher.isAllowedRedirectHost("www.deezer.com"))
        assertTrue(OkHttpStreamFetcher.isAllowedRedirectHost("spotify.app.link"))
        assertTrue(OkHttpStreamFetcher.isAllowedRedirectHost("shz.am"))
        assertTrue(OkHttpStreamFetcher.isAllowedRedirectHost("www.shazam.com"))
        assertTrue(OkHttpStreamFetcher.isAllowedRedirectHost("boomplay.lnk.to"))
        assertTrue(OkHttpStreamFetcher.isAllowedRedirectHost("www.boomplay.com"))
        assertFalse(OkHttpStreamFetcher.isAllowedRedirectHost("shazam.com.evil.example"))
        assertFalse(OkHttpStreamFetcher.isAllowedRedirectHost("lnk.to"))
        assertFalse(OkHttpStreamFetcher.isAllowedRedirectHost("evil.example"))
        assertFalse(OkHttpStreamFetcher.isAllowedRedirectHost("deezer.com.evil.example"))
        assertFalse(OkHttpStreamFetcher.isAllowedRedirectHost("127.0.0.1"))
    }

    @Test fun episodeNumberIsNotRepeated() {
        fun ep(title: String, n: Int?) = app.grappin.ui.episodeTitle(PodcastEpisode(title, "https://e/x.mp3", null, null, -1, null, n, null))
        assertEquals("#148 · Les ports la nuit", ep("#148 · Les ports la nuit", 148))
        assertEquals("148. Les ports", ep("148. Les ports", 148))
        assertEquals("Ep. 0148 - Les ports", ep("Ep. 0148 - Les ports", 148))
        assertEquals("#148 · Les ports", ep("Les ports", 148))
        // Another number that merely contains the digits does not count.
        assertEquals("#14 · Episode 148", ep("Episode 148", 14))
        // The number far into the title is not the episode prefix.
        assertEquals("#3 · Les nouvelles chansons de 3", ep("Les nouvelles chansons de 3", 3))
        assertEquals("Plain", ep("Plain", null))
    }

    @Test fun optionsRoundTrip() {
        val o = MediaOptions(MediaPreset.AUDIO_M4A, tags = TrackTags("T", null, "Alb", "AA", 2), playlist = PlaylistSlot(5, 9))
        assertEquals(o.tags, MediaOptionsCodec.fromJson(MediaOptionsCodec.toJson(o)).tags)
        assertEquals(o.playlist, MediaOptionsCodec.fromJson(MediaOptionsCodec.toJson(o)).playlist)
        assertNull(MediaOptionsCodec.fromJson(MediaOptionsCodec.toJson(MediaOptions())).tags)
    }

    // ---- playlist order
    @Test fun playlistKeepsSourceOrderWhenDownloadsFinishOutOfOrder() {
        val pos = mapOf("c" to 2, "a" to 0, "b" to 1, "d" to 3)
        var list = emptyList<String>()
        for (loc in listOf("c", "a", "d", "b")) list = PlaylistOps.insertOrdered(list, loc, pos.getValue(loc)) { pos[it] }
        assertEquals(listOf("a", "b", "c", "d"), list)
        assertEquals(list, PlaylistOps.insertOrdered(list, "b", 1) { pos[it] })
    }

    @Test fun playlistInsertKeepsHandAddedEntries() {
        val pos = mapOf("a" to 0, "b" to 2)
        assertEquals(listOf("a", "x", "hand", "b"), PlaylistOps.insertOrdered(listOf("a", "hand", "b"), "x", 1) { pos[it] })
        assertEquals(listOf("x", "a"), PlaylistOps.insertOrdered(listOf("a"), "x", -1) { pos[it] })
    }
}

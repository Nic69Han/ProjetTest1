package app.grappin

import app.grappin.engine.media.MediaOptions
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.engine.media.YtDlpErrors
import app.grappin.engine.media.YtDlpInfoParser
import app.grappin.engine.plugins.MediaErrorText
import app.grappin.streaming.CandidateFilter
import app.grappin.streaming.DrmFallback
import app.grappin.streaming.MatchRunner
import app.grappin.streaming.MatchState
import app.grappin.streaming.ScoredCandidate
import app.grappin.streaming.SearchSource
import app.grappin.streaming.SourceCandidate
import app.grappin.streaming.StreamRow
import app.grappin.streaming.StreamTrack
import app.grappin.streaming.TrackMatch
import app.grappin.streaming.TrackMatcher
import app.grappin.streaming.TrackSearch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrmProtectionTest {
    private fun j(s: String) = JSONObject(s)

    // ---------------------------------------------------------------- predicate

    @Test fun hasDrmTrueOrMaybeIsProtected() {
        assertTrue(CandidateFilter.isProtected(j("""{"id":"1","has_drm":true}""")))
        assertTrue(CandidateFilter.isProtected(j("""{"id":"1","has_drm":"maybe"}""")))
        assertTrue(CandidateFilter.isProtected(j("""{"id":"1","_has_drm":true}""")))
        assertFalse(CandidateFilter.isProtected(j("""{"id":"1","has_drm":false}""")))
        assertFalse(CandidateFilter.isProtected(j("""{"id":"1","has_drm":null}""")))
    }

    @Test fun soundCloudPremiumPoliciesAreProtected() {
        assertTrue(CandidateFilter.isProtected(j("""{"id":"704286811","policy":"BLOCK"}""")))
        assertTrue(CandidateFilter.isProtected(j("""{"id":"2","policy":"SNIP"}""")))
        assertTrue(CandidateFilter.isProtected(j("""{"id":"3","policy":"ALLOW","monetization_model":"SUB_HIGH_TIER"}""")))
        assertFalse(CandidateFilter.isProtected(j("""{"id":"4","policy":"ALLOW","monetization_model":"NOT_APPLICABLE"}""")))
        assertFalse(CandidateFilter.isProtected(j("""{"id":"5","policy":"MONETIZE","monetization_model":"AD_SUPPORTED"}""")))
    }

    @Test fun formatsAllProtectedIsProtectedButOneClearFormatIsNot() {
        assertTrue(CandidateFilter.isProtected(j("""{"id":"1","formats":[{"format_id":"a","has_drm":true},{"format_id":"b","has_drm":"maybe"}]}""")))
        assertFalse(CandidateFilter.isProtected(j("""{"id":"1","formats":[{"format_id":"a","has_drm":true},{"format_id":"b"}]}""")))
        assertFalse(CandidateFilter.isProtected(j("""{"id":"1","title":"plain flat entry","url":"https://x/y"}""")))
    }

    @Test fun parserFlagsProtectedEntriesAndInfo() {
        val search = """{"_type":"playlist","id":"q","entries":[
            {"id":"1","url":"https://soundcloud.com/a/open","title":"Open"},
            {"id":"2","url":"https://soundcloud.com/a/go","title":"Go","policy":"SNIP","monetization_model":"SUB_HIGH_TIER"}]}"""
        val info = YtDlpInfoParser.fromJson(j(search))
        assertEquals(listOf(false, true), info.entries.map { it.protectedMedia })
        // A full info dict with no usable format at all cannot be downloaded either.
        assertTrue(YtDlpInfoParser.fromJson(j("""{"id":"1","title":"t","formats":[]}""")).protectedMedia)
        assertFalse(YtDlpInfoParser.fromJson(j("""{"id":"1","title":"t","formats":[{"format_id":"a","ext":"mp3"}]}""")).protectedMedia)
    }

    // ---------------------------------------------------------------- error classification

    private val raw = "[soundcloud] 704286811: This video is DRM protected\n[soundcloud] Downloading info JSON\nERROR: [soundcloud] 704286811: This video is DRM protected"

    @Test fun drmErrorIsRecognisedOnAnySite() {
        assertTrue(YtDlpErrors.isDrm(raw))
        assertTrue(YtDlpErrors.isDrm("ERROR: [youtube] abc: This video is DRM protected"))
        assertTrue(YtDlpErrors.isDrm("ERROR: [generic] x: video is drm-protected"))
        assertFalse(YtDlpErrors.isDrm("ERROR: [youtube] abc: Sign in to confirm your age"))
        assertFalse(YtDlpErrors.isDrm(null))
        assertEquals(MediaErrorText.Kind.DRM, MediaErrorText.classify(raw))
        // Checked before the "account / log in" family.
        assertEquals(MediaErrorText.Kind.DRM, MediaErrorText.classify("This video is DRM protected; log in with an account"))
        assertEquals(MediaErrorText.Kind.OTHER, MediaErrorText.classify("Requested format is not available"))
    }

    // ---------------------------------------------------------------- fallback choice

    private fun cand(n: Int, src: SearchSource = SearchSource.YOUTUBE) = SourceCandidate("https://v/$n", "Desert Lights", "Mira Vale", 231, source = src)
    private fun sc(n: Int, src: SearchSource = SearchSource.YOUTUBE) = ScoredCandidate(cand(n, src), 90 - n, MatchState.MATCH, null, 0)

    @Test fun nextAlternativeSkipsCurrentAndHandlesNone() {
        assertEquals("https://v/2", DrmFallback.next(listOf("https://v/2", "https://v/3"), "https://v/1"))
        assertEquals("https://v/3", DrmFallback.next(listOf("https://v/2", "https://v/3"), "https://v/2"))
        assertNull(DrmFallback.next(emptyList(), "https://v/1"))
        assertNull(DrmFallback.next(null, "https://v/1"))
        assertEquals(listOf("https://v/3"), DrmFallback.remaining(listOf("https://v/2", "https://v/3"), "https://v/1", "https://v/2"))
    }

    @Test fun alternatesComeFromTheRowsOtherVersionsAndSurviveTheCodec() {
        val t = StreamTrack("Desert Lights", listOf("Mira Vale"), null, 231_000)
        val all = listOf(sc(1), sc(2, SearchSource.SOUNDCLOUD), sc(3))
        val row = StreamRow(0, t, TrackMatch(MatchState.MATCH, all[0], all))
        assertEquals(listOf("https://v/2", "https://v/3"), DrmFallback.alternatesFor(row))
        val chosen = row.copy(chosenUrl = "https://v/3")
        assertEquals(listOf("https://v/1", "https://v/2"), DrmFallback.alternatesFor(chosen))
        val opts = MediaOptions(alternates = DrmFallback.alternatesFor(row))
        assertEquals(opts.alternates, MediaOptionsCodec.fromJson(MediaOptionsCodec.toJson(opts)).alternates)
        // Null (not from a streaming link) stays null; an empty list stays empty.
        assertNull(MediaOptionsCodec.fromJson(MediaOptionsCodec.toJson(MediaOptions())).alternates)
        assertEquals(emptyList<String>(), MediaOptionsCodec.fromJson(MediaOptionsCodec.toJson(MediaOptions(alternates = emptyList()))).alternates)
    }

    // ---------------------------------------------------------------- matching

    private val track = StreamTrack("Desert Lights", listOf("Mira Vale"), null, 231_000)

    private class Fake(val yt: List<SourceCandidate>, val sc: List<SourceCandidate>, val protectedUrls: Set<String>) : TrackSearch {
        val probed = ArrayList<String>()
        override suspend fun search(track: StreamTrack, source: SearchSource) = if (source == SearchSource.YOUTUBE) yt else sc
        override suspend fun isProtected(candidate: SourceCandidate): Boolean { probed += candidate.url; return candidate.url in protectedUrls }
    }

    @Test fun protectedSoundCloudCandidateIsKeptButTheNextOneIsProposed() = runBlocking {
        val fake = Fake(emptyList(), listOf(cand(1, SearchSource.SOUNDCLOUD), cand(2, SearchSource.SOUNDCLOUD)), setOf("https://v/1"))
        val m = MatchRunner(fake).run(listOf(track)).single()
        assertEquals("https://v/2", m.best!!.candidate.url)
        assertFalse(m.best!!.candidate.isProtected)
        // Kept (shown to the user), flagged, and listed after the unprotected one.
        assertEquals(listOf("https://v/2", "https://v/1"), m.candidates.map { it.candidate.url })
        assertEquals(listOf(false, true), m.candidates.map { it.candidate.isProtected })
        assertEquals(listOf("https://v/1", "https://v/2"), fake.probed)
    }

    @Test fun onlyProtectedSoundCloudMeansProtectedNotNotFound() = runBlocking {
        val fake = Fake(emptyList(), listOf(cand(1, SearchSource.SOUNDCLOUD)), setOf("https://v/1"))
        val m = MatchRunner(fake).run(listOf(track)).single()
        assertEquals(MatchState.PROTECTED, m.state)
        assertTrue(m.best!!.candidate.isProtected)
        assertEquals(1, m.candidates.size)
    }

    @Test fun protectedYoutubeCandidateIsNeverPreferredWhateverItsScore() {
        val better = cand(1).copy(isProtected = true) // same score as the other: ties alone would not decide
        val worse = cand(2).copy(title = "Desert Lights (Live)")
        val m = TrackMatcher.evaluate(track, listOf(better, worse))
        assertEquals("https://v/2", m.best!!.candidate.url)
        assertTrue(m.state != MatchState.PROTECTED)
        assertEquals(listOf("https://v/2", "https://v/1"), m.candidates.map { it.candidate.url })
    }

    @Test fun allProtectedCandidatesGivePROTECTEDState() {
        val m = TrackMatcher.evaluate(track, listOf(cand(1).copy(isProtected = true), cand(2).copy(isProtected = true)))
        assertEquals(MatchState.PROTECTED, m.state)
        assertEquals(2, m.candidates.size)
    }

    @Test fun protectedVersionsAreNeverKeptAsFallbacks() {
        val t = StreamTrack("Desert Lights", listOf("Mira Vale"), null, 231_000)
        val locked = ScoredCandidate(cand(2).copy(isProtected = true), 80, MatchState.MATCH, null, 0)
        val all = listOf(sc(1), locked, sc(3))
        val row = StreamRow(0, t, TrackMatch(MatchState.MATCH, all[0], all))
        assertEquals(listOf("https://v/3"), DrmFallback.alternatesFor(row))
    }

    @Test fun protectedMatchBeatsAnUnprotectedNonMatchSoTheRowIsProtectedNotMissing() {
        val locked = cand(1).copy(isProtected = true)
        val unrelated = cand(2).copy(title = "Something Else Entirely", uploader = "Nobody", durationSec = 30)
        val m = TrackMatcher.evaluate(track, listOf(locked, unrelated))
        assertEquals(MatchState.PROTECTED, m.state)
        assertEquals("https://v/1", m.best!!.candidate.url)
    }

    @Test fun protectedYoutubeProposalStillTriesSoundCloud() = runBlocking {
        val fake = Fake(listOf(cand(1).copy(isProtected = true)), listOf(cand(2, SearchSource.SOUNDCLOUD)), emptySet())
        val m = MatchRunner(fake).run(listOf(track)).single()
        assertEquals("https://v/2", m.best!!.candidate.url)
        assertFalse(m.best!!.candidate.isProtected)
        assertEquals(listOf("https://v/2", "https://v/1"), m.candidates.map { it.candidate.url })
    }

    @Test fun youtubeWinsATieAgainstSoundCloud() {
        val yt = cand(1).copy(url = "https://y/1")
        val s = cand(2, SearchSource.SOUNDCLOUD)
        assertEquals(TrackMatcher.score(track, yt).score, TrackMatcher.score(track, s).score)
        assertEquals(SearchSource.YOUTUBE, TrackMatcher.evaluate(track, listOf(s, yt)).best!!.candidate.source)
        assertEquals(SearchSource.YOUTUBE, TrackMatcher.evaluate(track, listOf(yt, s)).best!!.candidate.source)
    }

    @Test fun soundCloudIsNotTriedWhenYoutubeIsGoodEnough() = runBlocking {
        val fake = Fake(listOf(cand(1)), listOf(cand(2, SearchSource.SOUNDCLOUD)), emptySet())
        val m = MatchRunner(fake).run(listOf(track)).single()
        assertEquals(SearchSource.YOUTUBE, m.best!!.candidate.source)
        assertTrue(fake.probed.isEmpty())
    }
}

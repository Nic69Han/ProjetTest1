package app.grappin

import app.grappin.streaming.CheckReason
import app.grappin.streaming.MatchRunner
import app.grappin.streaming.MatchState
import app.grappin.streaming.SearchSource
import app.grappin.streaming.SourceCandidate
import app.grappin.streaming.StreamTrack
import app.grappin.streaming.TrackMatcher
import app.grappin.streaming.TrackSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class TrackMatcherTest {
    private val track = StreamTrack("Desert Lights", listOf("Mira Vale"), "Dunes", 231_000)
    private fun c(title: String, up: String?, sec: Long?, url: String = "https://v/" + title.hashCode() + up.hashCode()) = SourceCandidate(url, title, up, sec)
    private fun state(c: SourceCandidate, t: StreamTrack = track) = TrackMatcher.score(t, c)

    @Test fun topicChannelWithSameDurationMatches() {
        val s = state(c("Desert Lights", "Mira Vale - Topic", 231))
        assertEquals(MatchState.MATCH, s.state)
        assertTrue(s.score >= 90)
    }

    @Test fun officialAudioWithinThreeSecondsMatches() {
        assertEquals(MatchState.MATCH, state(c("Mira Vale - Desert Lights (Official Audio)", "Mira Vale Official", 234)).state)
        assertEquals(MatchState.MATCH, state(c("Mira Vale - Desert Lights (Official Audio)", "Mira Vale Official", 228)).state)
    }

    @Test fun fourSecondsOffIsToCheckWithDurationReason() {
        val s = state(c("Mira Vale - Desert Lights", "Mira Vale - Topic", 235))
        assertEquals(MatchState.CHECK, s.state)
        assertEquals(CheckReason.Duration(235, 231), s.reason)
    }

    @Test fun liveVersionIsPenalisedAndToCheck() {
        val s = state(c("Mira Vale - Desert Lights (Live)", "Mira Vale", 250))
        assertEquals(MatchState.CHECK, s.state)
        assertEquals(CheckReason.Duration(250, 231), s.reason)
        val sameLength = state(c("Mira Vale - Desert Lights (Live)", "Mira Vale", 231))
        assertEquals(MatchState.CHECK, sameLength.state)
        assertEquals(CheckReason.Unwanted("live"), sameLength.reason)
    }

    @Test fun eachUnwantedWordIsDetected() {
        for (w in listOf("Remix", "Cover", "Slowed", "Sped Up", "8D Audio", "Karaoke", "Instrumental", "Nightcore")) {
            val s = state(c("Mira Vale - Desert Lights ($w)", "Mira Vale - Topic", 231))
            assertTrue("$w should not match", s.state != MatchState.MATCH)
        }
    }

    @Test fun unwantedWordInTheOriginalTitleIsAllowed() {
        val live = StreamTrack("Live and Let Die", listOf("Wings"), "Band on the Run", 192_000)
        assertEquals(MatchState.MATCH, TrackMatcher.score(live, c("Wings - Live and Let Die", "Wings - Topic", 192)).state)
        val remix = StreamTrack("Desert Lights - Remix", listOf("Mira Vale"), null, 200_000)
        assertEquals(MatchState.MATCH, TrackMatcher.score(remix, c("Mira Vale - Desert Lights - Remix", "Mira Vale - Topic", 200)).state)
    }

    @Test fun unrelatedResultIsNotFound() {
        assertEquals(MatchState.NOT_FOUND, state(c("Cooking pasta in 10 minutes", "Chef TV", 231)).state)
        assertEquals(MatchState.NOT_FOUND, state(c("Completely other song", "Someone", 231)).state)
    }

    @Test fun rightTitleWrongArtistNeedsChecking() {
        val s = state(c("Desert Lights", "Random Uploader", 231))
        assertEquals(MatchState.CHECK, s.state)
        assertEquals(CheckReason.Similarity, s.reason)
    }

    @Test fun unknownCandidateDurationNeedsChecking() {
        val s = state(c("Mira Vale - Desert Lights", "Mira Vale - Topic", null))
        assertEquals(MatchState.CHECK, s.state)
        assertEquals(CheckReason.NoDuration, s.reason)
    }

    @Test fun unknownWantedDurationCanStillMatch() {
        val t = track.copy(durationMs = 0)
        assertEquals(MatchState.MATCH, TrackMatcher.score(t, c("Desert Lights", "Mira Vale - Topic", 240)).state)
    }

    @Test fun accentsCaseAndPunctuationAreIgnored() {
        val t = StreamTrack("Élégie (feat. Léa)", listOf("Zoë Étoile"), null, 200_000)
        assertEquals(MatchState.MATCH, TrackMatcher.score(t, c("zoe etoile - ELEGIE", "Zoe Etoile - Topic", 200)).state)
    }

    @Test fun featAndRemasterDecorationsAreDropped() {
        assertEquals("Song", TrackMatcher.cleanTitle("Song (feat. Someone)"))
        assertEquals("Song", TrackMatcher.cleanTitle("Song - Remastered 2011"))
        assertEquals("Song", TrackMatcher.cleanTitle("Song - 2011 Remaster"))
        assertEquals("Song (Live)", TrackMatcher.cleanTitle("Song (Live)"))
    }

    @Test fun otherArtistOfTheTrackCounts() {
        val t = track.copy(artists = listOf("Solenne", "Mira Vale"))
        assertEquals(MatchState.MATCH, TrackMatcher.score(t, c("Desert Lights", "Mira Vale - Topic", 231)).state)
    }

    @Test fun evaluateOrdersBestFirstAndHidesNotFound() {
        val m = TrackMatcher.evaluate(track, listOf(
            c("Mira Vale - Desert Lights (Live)", "Mira Vale", 251),
            c("Cooking pasta", "Chef", 231),
            c("Desert Lights", "Mira Vale - Topic", 231),
            c("Mira Vale - Desert Lights (Official Audio)", "Mira Vale", 232),
        ))
        assertEquals(MatchState.MATCH, m.state)
        assertTrue(m.best!!.candidate.uploader!!.endsWith("Topic"))
        assertEquals(3, m.candidates.size)
        assertEquals(MatchState.CHECK, m.candidates.last().state)
    }

    @Test fun evaluateEmptyIsNotFound() {
        val m = TrackMatcher.evaluate(track, emptyList())
        assertEquals(MatchState.NOT_FOUND, m.state)
        assertNull(m.best)
    }

    @Test fun duplicatedUrlsAreCountedOnce() {
        val x = c("Desert Lights", "Mira Vale - Topic", 231, "https://v/1")
        assertEquals(1, TrackMatcher.evaluate(track, listOf(x, x)).candidates.size)
    }

    @Test fun queriesAndDurations() {
        assertEquals("ytsearch5:\"Mira Vale - Desert Lights\"", TrackMatcher.youtubeQuery(track))
        assertEquals("scsearch3:Mira Vale Desert Lights", TrackMatcher.soundCloudQuery(track))
        assertEquals("ytsearch5:\"A - Song\"", TrackMatcher.youtubeQuery(StreamTrack("Song (feat. B)", listOf("A", "B"))))
        assertEquals("ytsearch5:\"Song\"", TrackMatcher.youtubeQuery(StreamTrack("\"Song\"", emptyList())))
        assertEquals("3:51", TrackMatcher.formatDuration(231))
        assertEquals("1:02:03", TrackMatcher.formatDuration(3723))
    }

    // ---- runner
    private class FakeSearch(val answers: (StreamTrack, SearchSource) -> List<SourceCandidate>) : TrackSearch {
        val active = AtomicInteger(); val peak = AtomicInteger(); val calls = AtomicInteger()
        override suspend fun search(track: StreamTrack, source: SearchSource): List<SourceCandidate> {
            calls.incrementAndGet()
            val n = active.incrementAndGet(); peak.updateAndGet { maxOf(it, n) }
            try { delay(20); return answers(track, source) } finally { active.decrementAndGet() }
        }
    }

    private fun good(t: StreamTrack) = SourceCandidate("https://v/${t.title}", t.title, t.primaryArtist + " - Topic", t.durationMs / 1000)

    @Test fun runnerLimitsConcurrencyAndReportsEveryResult() = runBlocking {
        val tracks = (1..10).map { StreamTrack("Song $it", listOf("Band"), null, 200_000) }
        val fake = FakeSearch { t, s -> if (s == SearchSource.YOUTUBE) listOf(good(t)) else emptyList() }
        val seen = java.util.Collections.synchronizedList(ArrayList<Int>())
        val out = MatchRunner(fake, concurrency = 3).run(tracks) { i, _ -> seen += i }
        assertEquals(10, out.size)
        assertTrue(out.all { it.state == MatchState.MATCH })
        assertEquals(10, seen.size)
        assertTrue("peak ${fake.peak.get()}", fake.peak.get() in 2..3)
    }

    @Test fun runnerFallsBackToSoundCloudOnlyWhenNeeded() = runBlocking {
        val t = StreamTrack("Song", listOf("Band"), null, 200_000)
        val sources = java.util.Collections.synchronizedList(ArrayList<SearchSource>())
        val fake = FakeSearch { tr, s -> sources += s; if (s == SearchSource.SOUNDCLOUD) listOf(good(tr).copy(source = s)) else emptyList() }
        val m = MatchRunner(fake).run(listOf(t)).single()
        assertEquals(MatchState.MATCH, m.state)
        assertEquals(SearchSource.SOUNDCLOUD, m.best!!.candidate.source)
        sources.clear()
        val ok = FakeSearch { tr, s -> sources += s; listOf(good(tr)) }
        MatchRunner(ok).run(listOf(t))
        assertEquals(listOf(SearchSource.YOUTUBE), sources)
    }

    @Test fun runnerMarksTotalFailure() = runBlocking {
        val fake = object : TrackSearch { override suspend fun search(track: StreamTrack, source: SearchSource): List<SourceCandidate> = throw java.io.IOException("offline") }
        val m = MatchRunner(fake).run(listOf(track)).single()
        assertEquals(MatchState.NOT_FOUND, m.state)
        assertTrue(m.failed)
        val empty = MatchRunner(FakeSearch { _, _ -> emptyList() }).run(listOf(track)).single()
        assertEquals(MatchState.NOT_FOUND, empty.state)
        assertTrue(!empty.failed)
    }

    @Test fun runnerIsCancellable() {
        val started = AtomicInteger()
        val fake = object : TrackSearch {
            override suspend fun search(track: StreamTrack, source: SearchSource): List<SourceCandidate> { started.incrementAndGet(); delay(60_000); return emptyList() }
        }
        val r = runCatching { runBlocking { withTimeout(200) { MatchRunner(fake).run((1..20).map { StreamTrack("S$it", listOf("A")) }) } } }
        assertTrue(r.exceptionOrNull() is CancellationException)
        assertTrue(started.get() <= 3)
    }
}

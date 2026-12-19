package app.grappin

import app.grappin.streaming.CheckReason
import app.grappin.streaming.MatchRunner
import app.grappin.streaming.MatchState
import app.grappin.streaming.SearchSource
import app.grappin.streaming.SourceCandidate
import app.grappin.streaming.StreamTrack
import app.grappin.streaming.TrackMatcher
import app.grappin.streaming.TrackSearch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The matching of a title read from a shared text (no duration), with the result titles YouTube gives for a famous 1980s song. No network. */
class TrackMatcherSharedTitleTest {
    private val full = StreamTrack("We Don't Have to Take Our Clothes Off", listOf("Jermaine Stewart"), "Frantic Romantic", 263_000)
    private val shared = StreamTrack("We Don't Have to Take Our Clothes Off", listOf("Jermaine Stewart"), fromShare = true)
    private val fromSlug = StreamTrack("We Dont Have To Take Our Clothes Off", emptyList(), fromShare = true)

    private fun c(title: String, up: String?, sec: Long?, n: Int = title.hashCode()) = SourceCandidate("https://v/$n/${up.hashCode()}", title, up, sec)

    private val official = c("Jermaine Stewart - We Don't Have To Take Our Clothes Off (Official Video)", "JermaineStewartVEVO", 263)
    private val officialMusic = c("Jermaine Stewart - We Don't Have To Take Our Clothes Off (Official Music Video)", "Jermaine Stewart", 262)

    @Test fun theOfficialUploadMatchesWhenTheDurationIsKnown() {
        assertEquals(MatchState.MATCH, TrackMatcher.score(full, official).state)
        assertEquals(MatchState.MATCH, TrackMatcher.score(full, officialMusic).state)
    }

    @Test fun theSameWithoutADurationIsToCheckNeverAnAutomaticMatch() {
        for (cand in listOf(official, officialMusic)) {
            val s = TrackMatcher.score(shared, cand)
            assertEquals(MatchState.CHECK, s.state)
            assertEquals(CheckReason.Unverified, s.reason)
            assertTrue("score ${s.score}", s.score >= 70)
        }
        val m = TrackMatcher.evaluate(shared, listOf(official, officialMusic))
        assertEquals(MatchState.CHECK, m.state)
        assertTrue(m.best != null)
    }

    @Test fun aTitleFromTheSlugAloneStillReachesCheck() {
        val s = TrackMatcher.score(fromSlug, official)
        assertEquals(MatchState.CHECK, s.state)
        assertTrue("score ${s.score}", s.score >= 35)
    }

    @Test fun apostrophesDoNotMatter() {
        for (title in listOf("We Don't Have to Take Our Clothes Off", "We Don’t Have to Take Our Clothes Off", "We Dont Have to Take Our Clothes Off", "WE DON`T HAVE TO TAKE OUR CLOTHES OFF")) {
            val wanted = shared.copy(title = title)
            for (video in listOf("Jermaine Stewart - We Don't Have To Take Our Clothes Off (Official Video)", "Jermaine Stewart - We Don’t Have To Take Our Clothes Off", "Jermaine Stewart - We Dont Have To Take Our Clothes Off")) {
                val s = TrackMatcher.score(wanted, c(video, "Jermaine Stewart", 263))
                assertEquals("$title vs $video", MatchState.CHECK, s.state)
                assertTrue("$title vs $video: ${s.score}", s.score >= 70)
            }
        }
        // The public normalisation still splits at an apostrophe (the library's related-media code relies on it).
        assertEquals("l interview", TrackMatcher.normalize("L'interview"))
    }

    @Test fun accentsCaseAndFeaturingTailsAreIgnored() {
        val t = StreamTrack("Déjà Vu (feat. Beyoncé)", listOf("Artist"), null, 240_000)
        assertEquals(MatchState.MATCH, TrackMatcher.score(t, c("ARTIST - DEJA VU (Official Video)", "Artist", 240)).state)
        val tail = StreamTrack("Déjà Vu feat. Someone", listOf("Artist"), null, 240_000)
        assertEquals(MatchState.MATCH, TrackMatcher.score(tail, c("Artist - Deja Vu", "Artist - Topic", 241)).state)
    }

    @Test fun covertsKaraokeLyricsAndMixesRankBelowTheOfficialUpload() {
        val karaoke = c("We Don't Have To Take Our Clothes Off (Karaoke Version) Jermaine Stewart", "Sing King", 260)
        val cover = c("We Don't Have To Take Our Clothes Off - Jermaine Stewart (cover by Someone)", "Someone", 240)
        val lyrics = c("Jermaine Stewart - We Don't Have To Take Our Clothes Off (Lyrics)", "Lyric Channel", 263)
        val mix = c("Jermaine Stewart - We Don't Have To Take Our Clothes Off | 80s hits full album mix", "80s Mix", 4300)
        for (track in listOf(shared, fromSlug)) {
            val m = TrackMatcher.evaluate(track, listOf(mix, karaoke, cover, lyrics, official))
            assertEquals(official.url, m.best!!.candidate.url)
            assertNotEquals(MatchState.MATCH, m.state)
        }
        val ks = TrackMatcher.score(shared, karaoke)
        assertNotEquals(MatchState.MATCH, ks.state)
        // A very long version is never the better one, whatever else it says.
        assertTrue(TrackMatcher.score(shared, mix).score < TrackMatcher.score(shared, official).score)
    }

    @Test fun anotherSongByTheSameArtistIsNotProposed() {
        val other = c("Jermaine Stewart - Jody (Official Video)", "JermaineStewartVEVO", 255)
        assertEquals(MatchState.NOT_FOUND, TrackMatcher.score(shared, other).state)
    }

    @Test fun theRunnerFindsATrackFromASharedTextInTheSearchResults() = runBlocking {
        val search = object : TrackSearch {
            override suspend fun search(track: StreamTrack, source: SearchSource): List<SourceCandidate> =
                if (source == SearchSource.YOUTUBE) listOf(official, c("Karaoke", "x", 200)) else emptyList()
        }
        val stats = app.grappin.streaming.MatchStats()
        val m = MatchRunner(search, stats = stats).run(listOf(shared)).single()
        assertEquals(MatchState.CHECK, m.state)
        assertEquals(official.url, m.best!!.candidate.url)
        val lines = stats.lines("ok")
        assertTrue(lines.any { it.message.startsWith("Search youtube · 1 searches · 2 results") })
        assertTrue(lines.any { it.message == "Tracks found · check 1" })
    }
}

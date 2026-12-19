package app.grappin

import app.grappin.streaming.MatchState
import app.grappin.streaming.SourceCandidate
import app.grappin.streaming.StreamTrack
import app.grappin.streaming.TrackMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The matcher is shared by the Explorer, the charts, playlist imports and pasted links: realistic result lists that must keep ranking as before
 * the shared-text changes (apostrophes, the "Official Video" nod, the long-version penalty that only applies to a title read from a shared text).
 */
class TrackMatcherRegressionTest {
    private var n = 0
    private fun c(title: String, up: String?, sec: Long?, protected: Boolean = false) = SourceCandidate("https://v/${n++}", title, up, sec, isProtected = protected)
    private fun best(t: StreamTrack, list: List<SourceCandidate>) = TrackMatcher.evaluate(t, list)

    private val weeknd = StreamTrack("Blinding Lights", listOf("The Weeknd"), "After Hours", 200_000)
    private val topic = c("Blinding Lights", "The Weeknd - Topic", 200)
    private val officialVideo = c("The Weeknd - Blinding Lights (Official Video)", "TheWeekndVEVO", 263) // intro and outro
    private val officialAudio = c("The Weeknd - Blinding Lights (Official Audio)", "The Weeknd", 201)
    private val variants = listOf(
        c("The Weeknd - Blinding Lights (Remix)", "Remix Hub", 210),
        c("The Weeknd - Blinding Lights (Live)", "Live Music", 230),
        c("Blinding Lights - The Weeknd (Cover)", "Some Singer", 198),
        c("Blinding Lights (Karaoke Version) - The Weeknd", "Sing King", 200),
        c("The Weeknd - Blinding Lights (Instrumental)", "Beats", 200),
        c("The Weeknd - Blinding Lights (Sped Up)", "Speed", 170),
        c("The Weeknd - Blinding Lights (Slowed + Reverb)", "Slow", 260),
    )

    @Test fun topicAudioWinsOverTheMusicVideoWithItsIntro() {
        val m = best(weeknd, variants + listOf(officialVideo, topic, officialAudio))
        assertEquals(MatchState.MATCH, m.state)
        assertEquals(topic.url, m.best!!.candidate.url)
        // Without a duration (a title read from a shared text) the label's audio still comes first: the video's small nod never outweighs it.
        val shared = weeknd.copy(album = null, durationMs = 0, fromShare = true)
        assertEquals(topic.url, best(shared, variants + listOf(officialVideo, topic)).best!!.candidate.url)
        assertTrue(TrackMatcher.score(shared, topic).score > TrackMatcher.score(shared, officialVideo).score)
        // Nor for a title without a duration from elsewhere (a chart).
        val chart = weeknd.copy(album = null, durationMs = 0)
        assertEquals(topic.url, best(chart, variants + listOf(officialVideo, topic)).best!!.candidate.url)
    }

    @Test fun everyVariantRanksBelowTheOriginalUploads() {
        val originals = listOf(topic, officialAudio, officialVideo)
        for (t in listOf(weeknd, weeknd.copy(durationMs = 0), weeknd.copy(durationMs = 0, album = null, fromShare = true))) {
            val lowestOriginal = originals.minOf { TrackMatcher.score(t, it).score }
            for (v in variants) {
                val s = TrackMatcher.score(t, v)
                assertNotEquals(v.title, MatchState.MATCH, s.state)
                assertTrue("${v.title}: ${s.score} vs $lowestOriginal", s.score < lowestOriginal)
            }
        }
    }

    @Test fun officialAudioAndOfficialVideoAreNeitherPunished() {
        val exact = c("The Weeknd - Blinding Lights (Official Video)", "The Weeknd", 200)
        val audio = c("The Weeknd - Blinding Lights (Official Audio)", "The Weeknd", 200)
        val plain = c("The Weeknd - Blinding Lights", "The Weeknd", 200)
        for (x in listOf(exact, audio)) {
            val s = TrackMatcher.score(weeknd, x)
            assertEquals(x.title, MatchState.MATCH, s.state)
            assertTrue(x.title, s.score >= TrackMatcher.score(weeknd, plain).score)
        }
        // "Unofficial video" is not the artist's own.
        val unofficial = c("The Weeknd - Blinding Lights (Unofficial Video)", "Fan", 200)
        assertTrue(TrackMatcher.score(weeknd, unofficial).score < TrackMatcher.score(weeknd, exact).score)
    }

    @Test fun aLongLiveConcertWantedWithItsDurationIsFound() {
        val concert = StreamTrack("Live at Wembley Stadium", listOf("Queen"), "Live at Wembley Stadium", 5_400_000)
        val full = c("Queen - Live at Wembley Stadium 1986 (Full Concert)", "Queen Official", 5402)
        val song = c("Queen - Bohemian Rhapsody (Live at Wembley Stadium)", "Queen Official", 360)
        val m = best(concert, listOf(song, full))
        assertEquals(full.url, m.best!!.candidate.url)
        assertEquals(MatchState.MATCH, m.state)
        // The same without a duration (not from a shared text): the long upload is not held against it.
        val noDur = concert.copy(durationMs = 0)
        assertEquals(TrackMatcher.score(noDur, full.copy(durationSec = 300)).score, TrackMatcher.score(noDur, full).score)
    }

    @Test fun aFullAlbumUploadWhenTheAlbumLengthIsWanted() {
        val album = StreamTrack("Random Access Memories", listOf("Daft Punk"), null, 4_483_000)
        val upload = c("Daft Punk - Random Access Memories (Full Album)", "Daft Punk", 4484)
        assertEquals(MatchState.MATCH, TrackMatcher.score(album, upload).state)
        // A single song read from a shared text: the full-album upload of its album never comes first.
        val song = StreamTrack("Get Lucky", listOf("Daft Punk"), fromShare = true)
        val mix = c("Daft Punk - Get Lucky | Random Access Memories Full Album", "Daft Punk", 4484)
        val audio = c("Daft Punk - Get Lucky (Official Audio) ft. Pharrell Williams, Nile Rodgers", "Daft Punk", 369)
        assertEquals(audio.url, best(song, listOf(mix, audio)).best!!.candidate.url)
    }

    @Test fun nonEnglishAndApostropheTitles() {
        val brel = StreamTrack("Ne me quitte pas", listOf("Jacques Brel"), null, 233_000)
        val orig = c("Jacques Brel - Ne me quitte pas", "Jacques Brel - Topic", 233)
        val live = c("Jacques Brel - Ne me quitte pas (Live Olympia 1966)", "INA Chansons", 250)
        val m = best(brel, listOf(live, orig))
        assertEquals(orig.url, m.best!!.candidate.url)
        assertEquals(MatchState.MATCH, m.state)

        val amour = StreamTrack("L'amour toujours", listOf("Gigi D'Agostino"), null, 241_000)
        for (title in listOf("Gigi D'Agostino - L'Amour Toujours", "Gigi D’Agostino - L’amour toujours", "Gigi DAgostino - Lamour toujours")) {
            assertEquals(title, MatchState.MATCH, TrackMatcher.score(amour, c(title, "Gigi D'Agostino", 241)).state)
        }

        val cjk = StreamTrack("夜曲", listOf("周杰伦"), null, 226_000)
        assertEquals(MatchState.MATCH, TrackMatcher.score(cjk, c("周杰伦 - 夜曲", "周杰伦 - Topic", 226)).state)
        assertEquals(MatchState.NOT_FOUND, TrackMatcher.score(cjk, c("周杰伦 - 晴天", "周杰伦 - Topic", 226)).state)
    }

    @Test fun titlesWithBracketsAndEditions() {
        val sun = StreamTrack("Here Comes The Sun - Remastered 2009", listOf("The Beatles"), "Abbey Road", 185_000)
        val topicSun = c("Here Comes The Sun (Remastered 2009)", "The Beatles - Topic", 186)
        val karaoke = c("The Beatles - Here Comes The Sun [Karaoke]", "Karaoke", 185)
        val m = best(sun, listOf(karaoke, topicSun))
        assertEquals(topicSun.url, m.best!!.candidate.url)
        assertEquals(MatchState.MATCH, m.state)
    }

    @Test fun protectedVersionsAreShownNeverChosen() {
        val prot = c("Blinding Lights", "The Weeknd - Topic", 200, protected = true)
        val free = c("The Weeknd - Blinding Lights (Official Audio)", "The Weeknd", 202)
        val m = best(weeknd, listOf(prot, free))
        assertEquals(free.url, m.best!!.candidate.url)
        assertTrue(m.candidates.any { it.candidate.isProtected })
        assertEquals(MatchState.PROTECTED, best(weeknd, listOf(prot)).state)
    }
}

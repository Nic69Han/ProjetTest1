package app.grappin

import app.grappin.streaming.Podcasts
import app.grappin.streaming.StreamReadException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PodcastsTest {
    private val feed = Podcasts.parseFeed(fixture("podcast_feed.xml"), "https://feeds.example.org/studio-nord.xml")

    @Test fun parsesChannelAndEnclosures() {
        assertEquals("Studio Nord", feed.title)
        assertEquals("https://example.org/cover.jpg", feed.imageUrl)
        // The video and the item without enclosure are skipped.
        assertEquals(3, feed.episodes.size)
        val e = feed.episodes[0]
        assertEquals("#148 · Les ports la nuit", e.title)
        assertEquals("https://cdn.example.org/ep148.mp3?src=feed", e.audioUrl)
        assertEquals(3250L, e.durationSec)
        assertEquals(51_380_224L, e.sizeBytes)
        assertEquals(148, e.number)
        assertEquals("ep-148", e.guid)
        assertEquals("#147 · Écouter la ville", feed.episodes[1].title)
        assertEquals(-1L, feed.episodes[1].sizeBytes)
        assertEquals(2820L, feed.episodes[1].durationSec)
    }

    @Test fun datesAndDurations() {
        assertEquals(1762920000000L, feed.episodes[0].publishedMs)
        assertEquals(1762315200000L, feed.episodes[1].publishedMs)
        assertEquals(3723L, feed.episodes[2].durationSec)
        assertEquals(90L, Podcasts.parseDuration("90"))
        assertEquals(125L, Podcasts.parseDuration("2:05"))
        assertNull(Podcasts.parseDuration("abc"))
        assertNull(Podcasts.parseDate("nonsense"))
        assertNotNull(Podcasts.parseDate("2025-11-12T04:00:00Z"))
    }

    @Test fun notAFeedFails() {
        try { Podcasts.parseFeed("<html><body>hi</body></html>"); fail() } catch (e: StreamReadException) {
            assertEquals(StreamReadException.Reason.UNREADABLE, e.reason)
        }
    }

    @Test fun itunesSearchAndPick() {
        val hits = Podcasts.parseSearch(fixture("itunes_search.json"))
        assertEquals(2, hits.size) // the one without feedUrl is dropped
        assertEquals("https://feeds.example.org/studio-nord.xml", Podcasts.pickHit(hits, "Studio Nord")!!.feedUrl)
        assertEquals("https://feeds.example.org/studio-nord.xml", Podcasts.pickHit(hits, "studio  NORD!")!!.feedUrl)
        assertNull(Podcasts.pickHit(hits, "Something Else Entirely"))
        assertNull(Podcasts.pickHit(emptyList(), "Studio Nord"))
        assertTrue(Podcasts.searchUrl("Studio Nord & co").contains("term=Studio+Nord+%26+co"))
    }

    @Test fun pickEpisodeByTitle() {
        assertEquals("ep-148", Podcasts.pickEpisode(feed.episodes, "#148 · Les ports la nuit")!!.guid)
        assertEquals(feed.episodes[1], Podcasts.pickEpisode(feed.episodes, "Ecouter la ville"))
        assertNull(Podcasts.pickEpisode(feed.episodes, "Totally different title here"))
    }

    @Test fun fileNames() {
        assertEquals("#148 · Les ports la nuit.mp3", Podcasts.fileName(feed.episodes[0]))
        assertEquals("#147 · Écouter la ville.m4a", Podcasts.fileName(feed.episodes[1]))
        assertEquals("a b.mp3", Podcasts.fileName(feed.episodes[0].copy(title = "a/b?")))
    }
}

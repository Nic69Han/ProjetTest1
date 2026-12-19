package app.grappin

import app.grappin.analytics.FeatureProp
import app.grappin.explorer.RadioNow
import app.grappin.journal.Journal
import app.grappin.journal.JournalDetail
import app.grappin.journal.JournalKeys
import app.grappin.housekeeping.Retention
import app.grappin.player.MediaTags
import app.grappin.player.PlaybackFeature
import app.grappin.player.PlaybackFeatures
import app.grappin.player.PlaybackFailure
import app.grappin.player.PlayerMediaItems
import app.grappin.player.PlayerProgress
import app.grappin.player.QueueTrim
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamCacheKeys
import app.grappin.player.StreamNotice
import app.grappin.player.StreamNoticeText
import app.grappin.player.TagText
import app.grappin.player.TrackChoices
import app.grappin.player.TrackOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What moved into `:core` for the player module behaves as before, and the notice / feature enums are mapped completely. */
class PlayerPreparationTest {
    @Test fun everyStreamNoticeHasItsOwnText() {
        val ids = StreamNotice.entries.map { StreamNoticeText.stringRes(it) }
        assertTrue(ids.all { it != 0 })
        assertEquals("two notices share a text", ids.size, ids.toSet().size)
    }

    @Test fun theNoticesAreExactlyTheOnesThePlayerSideEmits() {
        val base = if (File("src/main").isDirectory) "." else "app"
        val player = File(base, "../player/src/main/java/app/grappin/player/PlayerController.kt").readText()
        val controller = File(base, "../core/src/main/java/app/grappin/player/StreamController.kt").readText()
        val used = Regex("""StreamNotice\.(\w+)""").findAll(player + controller).map { it.groupValues[1] }.toSet()
        assertEquals(StreamNotice.entries.map { it.name }.toSet(), used)
        // Neither side names a text of the app any more: the wording is the screen layer's.
        assertTrue(!Regex("""R\.string""").containsMatchIn(player + controller))
    }

    @Test fun theNoticesWithATitleAreThoseWhoseTextTakesAnArgument() {
        assertEquals(
            setOf(StreamNotice.STREAM_FAILED, StreamNotice.STREAM_AUTO_KEPT, StreamNotice.STREAM_KEPT, StreamNotice.STREAM_KEPT_ALREADY),
            StreamNotice.entries.filter { it.hasTitle }.toSet(),
        )
    }

    @Test fun everyPlaybackFeatureHasItsOwnCounter() {
        val props = PlaybackFeature.entries.map { PlaybackFeatures.prop(it) }
        assertEquals(PlaybackFeature.entries.size, props.toSet().size)
        for (f in PlaybackFeature.entries) assertEquals(f.name, PlaybackFeatures.prop(f).name)
        assertEquals(FeatureProp.PLAYER, PlaybackFeatures.prop(PlaybackFeature.PLAYER))
    }

    @Test fun queueTrimKeepsItsRulesThroughRetention() {
        assertEquals(50, QueueTrim.KEEP_BEHIND); assertEquals(100, QueueTrim.TRIM_AT)
        assertEquals(Retention.QUEUE_KEEP_BEHIND, QueueTrim.KEEP_BEHIND); assertEquals(Retention.QUEUE_TRIM_AT, QueueTrim.TRIM_AT)
        for (i in listOf(0, 50, 100, 101, 1000)) assertEquals(Retention.queueTrimCount(i), QueueTrim.count(i))
        assertEquals(0, QueueTrim.count(100)); assertEquals(51, QueueTrim.count(101)); assertEquals(5, QueueTrim.count(30, keepBehind = 25, trimAt = 20))
    }

    @Test fun theStreamCacheKeyIsTheSameFromBothDoors() {
        val plain = ResolvedStream("https://cdn.example/a.mp3")
        assertEquals("grappin:https://x.example/p", StreamCacheKeys.cacheKey("https://x.example/p", plain))
        val tagged = ResolvedStream("https://cdn.example/a", formatTag = "ytdlp:140", mimeType = "audio/mp4")
        assertEquals("grappin:https://x.example/p#ytdlp:140|audio/mp4", StreamCacheKeys.cacheKey("https://x.example/p", tagged))
        assertEquals(StreamCacheKeys.cacheKey("https://x.example/p", tagged), PlayerMediaItems.cacheKey("https://x.example/p", tagged))
        val tagOnly = ResolvedStream("https://cdn.example/a", formatTag = "t")
        assertEquals("grappin:u#t", StreamCacheKeys.cacheKey("u", tagOnly))
    }

    @Test fun tagTextDropsPlaceholders() {
        assertNull(TagText.clean(null)); assertNull(TagText.clean("  ")); assertNull(TagText.clean("<unknown>")); assertNull(TagText.clean(" Unknown Artist "))
        assertEquals("Nick Drake", TagText.clean("  Nick Drake "))
        assertEquals(TagText.clean("N/A"), MediaTags.clean("N/A"))
        assertEquals("Pink Moon", MediaTags.clean("Pink Moon"))
    }

    @Test fun theJournalDetailKeepsOnlyMeaningfulFields() {
        assertEquals(emptyMap<String, String>(), JournalDetail.of())
        val d = JournalDetail.of(code = "X", http = 404, ms = 12, retries = 2, engine = "stream")
        assertEquals("X", d[JournalKeys.CODE]); assertEquals("404", d[JournalKeys.HTTP]); assertEquals("12", d[JournalKeys.DURATION])
        assertEquals("2", d[JournalKeys.RETRIES]); assertEquals("stream", d[JournalKeys.ENGINE])
        assertNull(JournalDetail.of(http = 0)[JournalKeys.HTTP]); assertNull(JournalDetail.of(ms = -1)[JournalKeys.DURATION])
        assertEquals(JournalDetail.of(code = "A", http = 500), Journal.detail(code = "A", http = 500))
    }

    @Test fun thePlaybackErrorLineNamesNoTitleNorAddress() {
        val l = JournalDetail.playbackError(4003, "ERROR_CODE_DECODING_FAILED", true)
        assertEquals("Playback error · decoding failed (4003)", l.message)
        assertEquals("ERR_DECODING_FAILED", l.detail[JournalKeys.CODE]); assertEquals("stream", l.detail[JournalKeys.ENGINE])
        val u = JournalDetail.playbackError(1, null, false)
        assertEquals("Playback error · unknown (1)", u.message); assertEquals("local", u.detail[JournalKeys.ENGINE]); assertEquals("ERR_UNKNOWN", u.detail[JournalKeys.CODE])
    }

    @Test fun theMovedValueClassesKeepTheirDefaults() {
        assertEquals(PlayerProgress(0, 0, 0), PlayerProgress())
        assertEquals(TrackChoices(emptyList(), emptyList(), false), TrackChoices())
        assertNull(TrackOption("a", 0, 1, true).language)
        assertEquals(false, PlaybackFailure("t", null, "r").stream)
        assertEquals("Nick Drake · Pink Moon", RadioNow.line(RadioNow.parse("Nick Drake - Pink Moon")))
        assertNotEquals(null, RadioNow.parse("A - B"))
    }
}

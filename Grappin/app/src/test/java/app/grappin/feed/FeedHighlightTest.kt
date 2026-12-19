package app.grappin.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedHighlightTest {
    @Test fun startsBetweenThirtyFiveAndFortyFivePercent() {
        for (seed in listOf(0L, 1L, 99L, 123456789L, Long.MAX_VALUE, -5L)) {
            val d = 240_000L
            val w = FeedHighlight.of(d, seed)
            assertTrue(w.startMs in (d * 0.35).toLong()..(d * 0.45).toLong() + 1)
            assertEquals(30_000L, w.lengthMs)
            assertTrue(w.endMs <= d)
        }
    }

    @Test fun sameSeedSameWindow() {
        assertEquals(FeedHighlight.of(200_000, 42), FeedHighlight.of(200_000, 42))
    }

    @Test fun unknownLengthStartsAtThirtySeconds() {
        assertEquals(FeedHighlight.Window(30_000, 30_000), FeedHighlight.of(0))
    }

    @Test fun shortSongPlaysWhole() {
        assertEquals(FeedHighlight.Window(0, 34_000), FeedHighlight.of(34_000))
    }

    @Test fun windowIsMovedBackWhenItWouldPassTheEnd() {
        val w = FeedHighlight.of(60_000, 7)
        assertTrue(w.endMs <= 60_000)
    }

    @Test fun fractionAndEnd() {
        val w = FeedHighlight.Window(100_000, 30_000)
        assertEquals(0f, FeedHighlight.fraction(w, 90_000), 0f)
        assertEquals(0.5f, FeedHighlight.fraction(w, 115_000), 0.001f)
        assertEquals(1f, FeedHighlight.fraction(w, 200_000), 0f)
        assertTrue(FeedHighlight.atEnd(w, 130_000))
        assertTrue(!FeedHighlight.atEnd(w, 129_999))
    }
}

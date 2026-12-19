package app.grappin

import app.grappin.engine.media.VideoCodecs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoCodecsTest {
    private val av1 = VideoCodecs.AV1
    private val vp9 = VideoCodecs.VP9
    private val hevc = VideoCodecs.HEVC
    private val avc = VideoCodecs.AVC

    @Test fun limitFollowsBestHardwareCodec() {
        assertNull(VideoCodecs.sortLimit(setOf(av1, vp9, hevc, avc)))
        assertNull(VideoCodecs.sortLimit(setOf(av1)))
        assertEquals("vcodec:vp9", VideoCodecs.sortLimit(setOf(vp9, hevc, avc)))
        assertEquals("vcodec:h265", VideoCodecs.sortLimit(setOf(hevc, avc)))
        assertEquals("vcodec:h265", VideoCodecs.sortLimit(setOf(hevc)))
        assertEquals("vcodec:h264", VideoCodecs.sortLimit(setOf(avc)))
    }

    @Test fun unknownChangesNothing() {
        assertNull(VideoCodecs.sortLimit(emptySet()))
        assertNull(VideoCodecs.sortLimit(setOf("video/other")))
    }

    @Test fun sortValueCombinesResolutionThenCodec() {
        assertEquals("res:1080,vcodec:vp9", VideoCodecs.sortValue(1080, "vcodec:vp9"))
        assertEquals("res,vcodec:vp9", VideoCodecs.sortValue(0, "vcodec:vp9"))
        assertEquals("res:1080", VideoCodecs.sortValue(1080, null))
        assertNull(VideoCodecs.sortValue(0, null))
    }
}

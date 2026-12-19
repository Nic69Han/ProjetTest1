package app.grappin.engine.media

import android.media.MediaCodecList

/** The video formats this phone decodes in hardware. Call from a background thread (the first call lists every codec). */
object HardwareDecoders {
    private val wanted = setOf(VideoCodecs.AV1, VideoCodecs.VP9, VideoCodecs.HEVC, VideoCodecs.AVC)

    private val cached: Set<String> by lazy {
        runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder && it.isHardwareAccelerated && !it.isAlias }
                .flatMap { info -> info.supportedTypes.map { it.lowercase() } }
                .filter { it in wanted }
                .toSet()
        }.getOrDefault(emptySet())
    }

    fun mimeTypes(): Set<String> = cached
}

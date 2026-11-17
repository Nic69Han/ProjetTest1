package app.grappin.engine.media

/** Picks the best video codec a phone decodes in hardware, as a yt-dlp format-sort limit. Pure, unit-tested. */
object VideoCodecs {
    const val AV1 = "video/av01"
    const val VP9 = "video/x-vnd.on2.vp9"
    const val HEVC = "video/hevc"
    const val AVC = "video/avc"

    /**
     * The `vcodec` sort field ("prefer the best codec not ranked above X") for a phone whose hardware decoders are [hardware]
     * (MIME types), or null to keep yt-dlp's default order (AV1 decoded in hardware, or nothing known).
     */
    fun sortLimit(hardware: Set<String>): String? = when {
        hardware.isEmpty() -> null
        AV1 in hardware -> null
        VP9 in hardware -> "vcodec:vp9"
        HEVC in hardware -> "vcodec:h265"
        AVC in hardware -> "vcodec:h264"
        else -> null
    }

    /**
     * The single `-S` value: resolution first (a higher resolution in another codec still beats a lower one in the preferred codec),
     * then the codec limit. Null when neither is set (no `-S` at all).
     */
    fun sortValue(maxHeight: Int, codecLimit: String?): String? {
        val fields = ArrayList<String>(2)
        if (maxHeight > 0) fields += "res:$maxHeight" else if (codecLimit != null) fields += "res"
        if (codecLimit != null) fields += codecLimit
        return fields.joinToString(",").ifEmpty { null }
    }
}

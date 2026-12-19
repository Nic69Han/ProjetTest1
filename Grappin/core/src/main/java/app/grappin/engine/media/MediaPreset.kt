package app.grappin.engine.media

/** What the user can pick per media item in the grabber. */
enum class MediaPreset(val maxHeight: Int, val audioOnly: Boolean) {
    BEST_VIDEO(0, false),
    RES_2160(2160, false),
    RES_1440(1440, false),
    RES_1080(1080, false),
    RES_720(720, false),
    RES_480(480, false),
    AUDIO_MP3(0, true),
    AUDIO_M4A(0, true),
    AUDIO_ORIGINAL(0, true),
    AUDIO_OPUS(0, true),
    CUSTOM(0, false);

    companion object {
        fun parse(name: String?): MediaPreset = entries.firstOrNull { it.name == name } ?: BEST_VIDEO
        fun forHeight(h: Int): MediaPreset = entries.firstOrNull { !it.audioOnly && it.maxHeight == h && it != CUSTOM } ?: BEST_VIDEO
    }
}

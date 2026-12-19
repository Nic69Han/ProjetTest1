package app.grappin.analytics

/** One event as the app emits it: a name and its properties, nothing else. */
data class AnalyticsEvent(val name: String, val props: Map<String, Any> = emptyMap())

/** An event waiting to be sent: stamped when it happened, with the session it belongs to. */
data class QueuedEvent(val timestampMs: Long, val sessionId: String, val event: AnalyticsEvent)

enum class KindProp(val wire: String) {
    VIDEO("video"), AUDIO("audio"), FILE("file"), FTP("ftp"), TORRENT("torrent"), ARCHIVE("archive"), STREAM_LINK("stream_link"), PODCAST("podcast"),
}

/** A coarse category of a well-known public service; never a host name. */
enum class SourceProp(val wire: String) {
    YOUTUBE("youtube"), SOUNDCLOUD("soundcloud"), GENERIC("generic"), FTP("ftp"), SFTP("sftp"),
    SPOTIFY("spotify"), DEEZER("deezer"), SHAZAM("shazam"), BOOMPLAY("boomplay"), OTHER("other"),
}

enum class ErrorClassProp(val wire: String) { NETWORK("network"), DRM("drm"), NOT_FOUND("not_found"), LOGIN("login"), SPACE("space"), OTHER("other") }

enum class FeatureProp(val wire: String) {
    PLAYER("player"), EPUB("epub"), WIDGET("widget"), QS_TILE("qs_tile"), SPACE_PAGE("space_page"),
    FIND_FILES("find_files"), UPDATE_INAPP("update_inapp"), SHARE_APP("share_app"),
    STREAM_PLAY("stream_play"), PLAY_WHILE_DOWNLOADING("play_while_downloading"),
    VIDEO_AUDIO_MODE("video_audio_mode"), HOME_OPENED("home_opened"),
}

/** The eight kinds of the library (the Bibliothèque tiles): the only values of the `category` of a library_category event. */
enum class CategoryProp(val wire: String) {
    MUSIC("music"), VIDEOS("videos"), PHOTOS("photos"), PODCASTS("podcasts"), BOOKS("books"), DOCUMENTS("documents"), ARCHIVES("archives"), OTHERS("others"),
}

/**
 * The only events the app can send, built from closed sets of values (enums): a property cannot carry a link, a file name, a title,
 * a host or an account. [sanitize] re-checks any event against the same schema (events read back from disk go through it too).
 */
object AnalyticsEvents {
    const val APP_STARTED = "app_started"
    const val DOWNLOAD_COMPLETED = "download_completed"
    const val DOWNLOAD_FAILED = "download_failed"
    const val FEATURE_USED = "feature_used"
    const val UPDATE_INSTALLED = "update_installed"
    const val CRASH = "crash"
    const val LIBRARY_CATEGORY = "library_category"

    fun appStarted() = AnalyticsEvent(APP_STARTED)
    fun updateInstalled() = AnalyticsEvent(UPDATE_INSTALLED)
    fun downloadCompleted(kind: KindProp, source: SourceProp) =
        AnalyticsEvent(DOWNLOAD_COMPLETED, mapOf("kind" to kind.wire, "source" to source.wire))
    fun downloadFailed(kind: KindProp, source: SourceProp, error: ErrorClassProp) =
        AnalyticsEvent(DOWNLOAD_FAILED, mapOf("kind" to kind.wire, "source" to source.wire, "errorClass" to error.wire))
    fun featureUsed(feature: FeatureProp) = AnalyticsEvent(FEATURE_USED, mapOf("feature" to feature.wire))
    /** A category page of the library was opened: the kind of the category, nothing about what is in it. */
    fun libraryCategory(category: CategoryProp) = AnalyticsEvent(LIBRARY_CATEGORY, mapOf("category" to category.wire))
    /** [exception] and [where] come from [CrashFormat]: identifiers only, never a message. */
    fun crash(exception: String, where: String) = AnalyticsEvent(CRASH, mapOf("exception" to exception, "where" to where))

    private val identifier = Regex("[A-Za-z0-9_.$<>-]{1,80}")

    private fun oneOf(values: List<String>): (Any) -> Boolean = { v -> v is String && v in values }

    /** event name -> property name -> accepted values. Any other event, property or value is refused. */
    private val schema: Map<String, Map<String, (Any) -> Boolean>> = mapOf(
        APP_STARTED to emptyMap(),
        UPDATE_INSTALLED to emptyMap(),
        DOWNLOAD_COMPLETED to mapOf("kind" to oneOf(KindProp.entries.map { it.wire }), "source" to oneOf(SourceProp.entries.map { it.wire })),
        DOWNLOAD_FAILED to mapOf(
            "kind" to oneOf(KindProp.entries.map { it.wire }), "source" to oneOf(SourceProp.entries.map { it.wire }),
            "errorClass" to oneOf(ErrorClassProp.entries.map { it.wire }),
        ),
        FEATURE_USED to mapOf("feature" to oneOf(FeatureProp.entries.map { it.wire })),
        LIBRARY_CATEGORY to mapOf("category" to oneOf(CategoryProp.entries.map { it.wire })),
        CRASH to mapOf("exception" to { v -> v is String && identifier.matches(v) }, "where" to { v -> v is String && identifier.matches(v) }),
    )

    /** The event if it respects the schema exactly (known name, only known properties, all of them valid), otherwise null. */
    fun sanitize(e: AnalyticsEvent): AnalyticsEvent? {
        val rules = schema[e.name] ?: return null
        if (e.props.keys != rules.keys) return null
        return if (e.props.all { (k, v) -> rules.getValue(k)(v) }) e else null
    }
}

package app.grappin.library

/** Marks the downloads of podcast episodes (set on their `DownloadEntity.mediaKey`): the only reliable "this is a podcast" signal. */
object PodcastKeys {
    const val PREFIX = "podcast:"
    fun keyOf(guid: String?, audioUrl: String): String = PREFIX + (guid?.takeIf { it.isNotBlank() } ?: audioUrl)
    fun isPodcast(mediaKey: String?): Boolean = mediaKey != null && mediaKey.startsWith(PREFIX)
}

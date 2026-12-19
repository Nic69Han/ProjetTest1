package app.grappin.player

/**
 * One stored favourite as the logic sees it: the key ([location]: a file location, or "stream:<address>" for a streamed title), when it was added,
 * and, for a streamed reference, what the Favourites list shows for it. The database row (FavoriteEntity, in the app) is converted to and from this.
 */
data class FavoriteRow(
    val location: String,
    val addedAt: Long = System.currentTimeMillis(),
    val title: String? = null,
    val subtitle: String? = null,
    val thumbnailUrl: String? = null,
    /** "AUDIO" or "VIDEO" for a streamed reference; null for a file. */
    val kind: String? = null,
    val durationMs: Long = 0,
)

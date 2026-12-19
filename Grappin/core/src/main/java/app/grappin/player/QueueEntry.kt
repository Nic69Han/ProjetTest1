package app.grappin.player

/** One row of the queue screen. */
data class QueueEntry(val index: Int, val id: Long, val title: String, val subtitle: String, val isVideo: Boolean, val thumbnailUrl: String?, val stream: Boolean = false, val location: String = "")

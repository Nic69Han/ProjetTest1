package app.grappin.data

/**
 * [WAITING_SPACE] (v11): held back by the free-space guard. Not a failure: the partial data is kept and the download goes back to
 * QUEUED by itself once the space is there (or at once when the user forces it).
 */
enum class DownloadStatus { QUEUED, DOWNLOADING, FINISHING, PAUSED, COMPLETED, FAILED, CANCELED, WAITING_SPACE }

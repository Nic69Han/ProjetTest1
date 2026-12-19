package app.grappin.streaming

import app.grappin.data.DownloadKind

/**
 * What the streaming logic asks the download engine to queue: a plain description of one download, with only the fields the streaming side
 * decides. The app turns it into its stored download (see `DownloadRequest.toEntity`); the streaming code never knows how downloads are kept.
 */
data class DownloadRequest(
    val packageName: String,
    val url: String,
    val fileName: String,
    val mimeType: String? = null,
    val kind: DownloadKind? = null,
    /** MEDIA only: the persisted options as JSON (see `MediaOptionsCodec`). */
    val ytdlpOptions: String? = null,
    val thumbnailUrl: String? = null,
    val mediaKey: String? = null,
    val publishedAt: Long? = null,
    val publishedPrecision: Int = 0,
) {
    val isMedia: Boolean get() = kind == DownloadKind.MEDIA
}

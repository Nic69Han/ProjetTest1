package app.grappin.streaming

import app.grappin.data.DownloadEntity

/** The stored download a streaming [DownloadRequest] becomes (the adapter between the streaming logic and the downloads database). */
fun DownloadRequest.toEntity(): DownloadEntity = DownloadEntity(
    packageName = packageName, url = url, fileName = fileName, mimeType = mimeType, kind = kind, ytdlpOptions = ytdlpOptions,
    thumbnailUrl = thumbnailUrl, mediaKey = mediaKey, publishedAt = publishedAt, publishedPrecision = publishedPrecision,
)

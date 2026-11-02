package com.linkgrabber.app.engine.plugins

import com.linkgrabber.app.R
import com.linkgrabber.app.engine.FileCategory
import com.linkgrabber.app.engine.media.MediaErrorKind
import com.linkgrabber.app.engine.media.MediaException
import com.linkgrabber.app.engine.media.MediaInfo
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl

/**
 * Media module backed by yt-dlp (youtubedl-android). It lists the media found at a URL (a single video/track or
 * a playlist); the actual download is a MEDIA download handled by the engine, not an HTTP transfer.
 * Users are responsible for respecting the terms of the sites and copyright law.
 */
class YtDlpPlugin : SitePlugin {
    override val id = ID
    override val displayName = "Media (yt-dlp)"
    override val descriptionRes = R.string.plugin_ytdlp_desc
    override val triesGenericPages = true

    override fun matches(url: HttpUrl): Boolean = isKnownMediaHost(url.host)

    override suspend fun resolve(url: String, ctx: PluginContext): PluginResult {
        val media = ctx.media ?: return PluginResult.Failed(ctx.strings.get(R.string.ytdlp_unavailable))
        val info = try {
            media.fetchInfo(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: MediaException) {
            return if (e.kind == MediaErrorKind.UNSUPPORTED_URL) PluginResult.NotHandled
            else PluginResult.Failed(e.message ?: "yt-dlp")
        } catch (e: Exception) {
            return PluginResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        return toResult(info, url, ctx)
    }

    companion object {
        const val ID = "ytdlp"
        private val HOST_SUFFIXES = listOf("youtube.com", "youtu.be", "soundcloud.com")

        fun isKnownMediaHost(host: String): Boolean {
            val h = host.lowercase()
            return HOST_SUFFIXES.any { h == it || h.endsWith(".$it") }
        }

        /** Pure mapping of a yt-dlp result to grabber items. */
        fun toResult(info: MediaInfo, url: String, ctx: PluginContext): PluginResult {
            val audioSite = info.extractor?.startsWith("Soundcloud", ignoreCase = true) == true ||
                (info.formats.isNotEmpty() && info.formats.none { it.hasVideo })
            val cat = if (audioSite) FileCategory.AUDIO else FileCategory.VIDEO
            val items = if (info.isPlaylist) {
                info.entries.map { e ->
                    PluginItem(
                        url = e.url, fileName = e.title, category = cat,
                        media = PluginMedia(e.title, e.uploader, e.durationSec, e.thumbnail),
                    )
                }
            } else listOf(
                PluginItem(
                    url = info.webpageUrl?.takeIf { it.startsWith("http") } ?: url, fileName = info.title,
                    category = cat,
                    media = PluginMedia(info.title, info.uploader, info.durationSec, info.thumbnail, info.maxHeight),
                )
            )
            if (items.isEmpty()) return PluginResult.Failed(ctx.strings.get(R.string.ytdlp_empty_playlist))
            val note = if (info.isPlaylist && items.size >= com.linkgrabber.app.engine.media.YtDlpManager.MAX_PLAYLIST_ENTRIES)
                ctx.strings.get(R.string.ytdlp_playlist_truncated, items.size) else null
            return PluginResult.Found(info.title, items, note)
        }
    }
}

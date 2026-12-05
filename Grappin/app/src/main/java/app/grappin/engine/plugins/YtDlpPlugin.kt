package app.grappin.engine.plugins

import app.grappin.R
import app.grappin.dupes.MediaKeys
import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaErrorKind
import app.grappin.engine.media.MediaException
import app.grappin.engine.media.MediaInfo
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Media module backed by yt-dlp (youtubedl-android). It lists the media found at a URL (a single video/track or
 * a playlist); the actual download is a MEDIA download handled by the engine, not an HTTP transfer.
 * Users are responsible for respecting the terms of the sites and copyright law.
 */
class YtDlpPlugin : SitePlugin {
    override val id = ID
    override val displayName = "Media"
    override val descriptionRes = R.string.plugin_ytdlp_desc
    override val triesGenericPages = true

    override fun matches(url: HttpUrl): Boolean = isKnownMediaHost(url.host)

    override suspend fun resolve(url: String, ctx: PluginContext): PluginResult {
        val media = ctx.media ?: return PluginResult.Failed(ctx.strings.get(R.string.ytdlp_unavailable))
        val target = expandShortLink(url, ctx)
        val info = try {
            media.fetchInfo(target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: MediaException) {
            if (e.kind == MediaErrorKind.UNSUPPORTED_URL || !isKnownMediaHostUrl(url)) return PluginResult.NotHandled
            app.grappin.journal.JournalEvents.linkFailed(url, e.message)
            return PluginResult.Failed(friendlyError(e.message, ctx), signInOffer(MediaErrorText.classify(e.message), url, ctx.accounts))
        } catch (e: Exception) {
            // On an ordinary web page the media lookup is only a first try: any failure there just means "no media
            // here", so the normal page analysis takes over without a failure note.
            return if (!isKnownMediaHostUrl(url)) PluginResult.NotHandled else PluginResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        return toResult(info, url, ctx)
    }

    /**
     * SoundCloud share links (on.soundcloud.com/...) only redirect to the real page; the media engine does not recognise
     * them and falls back to its generic page reader. Follow the redirect first so the SoundCloud reader (and the signed-in
     * account's cookies) are used, and drop the share tracking query.
     */
    private suspend fun expandShortLink(url: String, ctx: PluginContext): String {
        val u = url.toHttpUrlOrNull() ?: return url
        if (u.host.lowercase() != "on.soundcloud.com") return url
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val req = okhttp3.Request.Builder().url(u).header("User-Agent", BROWSER_UA).head().build()
                ctx.client.newCall(req).execute().use { r ->
                    val final = r.request.url
                    if (final.host.lowercase().endsWith("soundcloud.com") && final.host.lowercase() != "on.soundcloud.com")
                        final.newBuilder().query(null).fragment(null).build().toString()
                    else url
                }
            }.getOrDefault(url)
        }
    }

    /** Replaces the engine's terse errors ("[generic] id: Unable to download webpage: HTTP Error 404...") with plain words. */
    private fun friendlyError(message: String?, ctx: PluginContext): String = when (MediaErrorText.classify(message)) {
        MediaErrorText.Kind.NOT_FOUND -> ctx.strings.get(R.string.media_err_not_found)
        MediaErrorText.Kind.FORBIDDEN -> ctx.strings.get(R.string.media_err_forbidden)
        MediaErrorText.Kind.LOGIN -> ctx.strings.get(R.string.media_err_login)
        MediaErrorText.Kind.DRM -> ctx.strings.get(R.string.media_err_drm)
        MediaErrorText.Kind.OTHER -> MediaErrorText.stripPrefix(message ?: "media lookup failed")
    }

    companion object {
        const val ID = "ytdlp"
        private const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"
        private val HOST_SUFFIXES = listOf("youtube.com", "youtu.be", "soundcloud.com", "dailymotion.com", "dai.ly")

        /** True when [url] is on a site the media module claims directly (YouTube, SoundCloud, Dailymotion); false for other pages. */
        fun isKnownMediaHostUrl(url: String): Boolean =
            url.toHttpUrlOrNull()?.host?.let { isKnownMediaHost(it) } ?: false

        fun isKnownMediaHost(host: String): Boolean {
            val h = host.lowercase()
            return HOST_SUFFIXES.any { h == it || h.endsWith(".$it") }
        }

        /**
         * "Not found" and "login required" on a site that has a sign-in (SoundCloud, YouTube) while the user has no account for
         * it: the note then offers to sign in (for YouTube: to import cookies, Google blocks in-app sign-in).
         */
        fun signInOffer(kind: MediaErrorText.Kind, url: String, accounts: app.grappin.accounts.AccountAccess?): app.grappin.accounts.SignInOffer? {
            if (kind != MediaErrorText.Kind.NOT_FOUND && kind != MediaErrorText.Kind.LOGIN) return null
            val host = url.toHttpUrlOrNull()?.host ?: return null
            if (accounts?.hasAccount(host) == true) return null
            return app.grappin.accounts.Sites.offerFor(host)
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
                        media = PluginMedia(e.title, e.uploader, e.durationSec, e.thumbnail, key = MediaKeys.resolve(e.extractor, e.id, e.url), publishedAt = e.publishedAt),
                    )
                }
            } else listOf(
                PluginItem(
                    url = info.webpageUrl?.takeIf { it.startsWith("http") } ?: url, fileName = info.title,
                    category = cat,
                    media = PluginMedia(info.title, info.uploader, info.durationSec, info.thumbnail, info.maxHeight, MediaKeys.resolve(info.extractor, info.id, info.webpageUrl ?: url), info.stream, info.audioStream, info.publishedAt),
                )
            )
            if (items.isEmpty()) return PluginResult.Failed(ctx.strings.get(R.string.ytdlp_empty_playlist))
            val note = if (info.isPlaylist && items.size >= app.grappin.engine.media.YtDlpManager.MAX_PLAYLIST_ENTRIES)
                ctx.strings.get(R.string.ytdlp_playlist_truncated, items.size) else null
            return PluginResult.Found(info.title, items, note)
        }
    }
}

/** Pure helpers turning engine error text into something a user can act on. */
object MediaErrorText {
    enum class Kind { NOT_FOUND, FORBIDDEN, LOGIN, DRM, OTHER }

    fun classify(message: String?): Kind {
        val m = message ?: return Kind.OTHER
        return when {
            app.grappin.engine.media.YtDlpErrors.isDrm(m) -> Kind.DRM
            Regex("""HTTP Error 404|\b404:? Not Found""", RegexOption.IGNORE_CASE).containsMatchIn(m) -> Kind.NOT_FOUND
            Regex("""sign in|log ?in|private|members.only|account""", RegexOption.IGNORE_CASE).containsMatchIn(m) -> Kind.LOGIN
            Regex("""HTTP Error 403|\b403:? Forbidden""", RegexOption.IGNORE_CASE).containsMatchIn(m) -> Kind.FORBIDDEN
            else -> Kind.OTHER
        }
    }

    /** Drops the "[extractor] id:" prefix and the trailing "(caused by ...)" detail. */
    fun stripPrefix(message: String): String =
        message.replace(Regex("""^\s*(ERROR:\s*)?\[[^\]]+]\s*([^:\s]+:\s*)?"""), "")
            .replace(Regex("""\s*\(caused by .*\)\s*$"""), "")
            .trim().ifEmpty { message.trim() }
}

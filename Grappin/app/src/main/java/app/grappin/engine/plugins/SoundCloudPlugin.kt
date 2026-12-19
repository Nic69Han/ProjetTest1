package app.grappin.engine.plugins

import app.grappin.R
import app.grappin.engine.FileCategory
import app.grappin.engine.plugins.SoundCloudParser.PageKind
import app.grappin.engine.plugins.SoundCloudParser.Resolved
import app.grappin.engine.plugins.SoundCloudParser.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONException
import java.io.IOException

/**
 * SoundCloud module. Legitimate downloads only: a track is fetched solely when the artist enabled
 * downloads (`downloadable == true`), through the official `/tracks/{id}/download` endpoint, which
 * returns the artist-provided original file. Streams (progressive / HLS / encrypted) are never touched.
 */
class SoundCloudPlugin : SitePlugin {
    override val id = "soundcloud"
    override val displayName = "SoundCloud"
    override val descriptionRes = R.string.plugin_soundcloud_desc
    override val options = listOf(
        PluginOption("clientId", R.string.plugin_soundcloud_client_id, R.string.plugin_soundcloud_client_id_hint),
        PluginOption("oauthToken", R.string.plugin_soundcloud_token, R.string.plugin_soundcloud_token_hint),
    )

    private val hosts = setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com", "on.soundcloud.com")

    @Volatile private var cachedClientId: String? = null
    private val idLock = Mutex()

    override fun matches(url: HttpUrl) = url.host.lowercase() in hosts

    private open class PluginException(message: String) : Exception(message)
    /** 401/403 that a client-id refresh cannot fix (login or token needed). */
    private class AuthException(message: String) : PluginException(message)

    override suspend fun resolve(url: String, ctx: PluginContext): PluginResult = withContext(Dispatchers.IO) {
        try {
            doResolve(url, ctx)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthException) {
            // Private / personal content: without an account the note offers to sign in.
            val signedIn = ctx.accounts?.hasAccount("soundcloud.com") == true
            PluginResult.Failed(e.message ?: "error", if (signedIn) null else app.grappin.accounts.Sites.offerFor("soundcloud.com"))
        } catch (e: PluginException) {
            PluginResult.Failed(e.message ?: "error")
        } catch (e: IOException) {
            PluginResult.Failed(e.message ?: e.javaClass.simpleName)
        } catch (e: JSONException) {
            PluginResult.Failed(e.message ?: "Invalid response")
        }
    }

    private suspend fun doResolve(url: String, ctx: PluginContext): PluginResult {
        var page = url.toHttpUrlOrNull() ?: return PluginResult.Failed("Invalid URL")
        if (page.host.lowercase() == "on.soundcloud.com") page = followShortLink(page, ctx)
        // Normalise: desktop host, no tracking query / fragment.
        page = page.newBuilder().host("soundcloud.com").query(null).fragment(null).build()

        val kind = SoundCloudParser.pageKind(page)
        if (kind == PageKind.UNSUPPORTED) return PluginResult.Unsupported(ctx.strings.get(R.string.plugin_soundcloud_page_unsupported))

        val resolveBody = apiGet(ctx, "resolve", mapOf("url" to page.toString()))
        val title: String
        val tracks: List<Track>
        var note: String? = null
        when (val r = SoundCloudParser.parseResolved(resolveBody)) {
            is Resolved.Single -> {
                tracks = listOf(r.track)
                title = SoundCloudParser.buildFileName(r.track.artist, r.track.title, null)
            }
            is Resolved.Playlist -> {
                val missing = SoundCloudParser.missingIds(r.refs)
                val fetched = ArrayList<Track>()
                for (batch in missing.chunked(50)) {
                    fetched += SoundCloudParser.parseTrackArray(apiGet(ctx, "tracks", mapOf("ids" to batch.joinToString(","))))
                }
                tracks = SoundCloudParser.mergeTracks(r.refs, fetched)
                title = r.title.ifBlank { "SoundCloud" }
            }
            is Resolved.User -> {
                if (kind != PageKind.USER_TRACKS) return PluginResult.Unsupported(ctx.strings.get(R.string.plugin_soundcloud_page_unsupported))
                val all = ArrayList<Track>()
                var next: HttpUrl? = null
                var pages = 0
                do {
                    val body = if (next == null) {
                        apiGet(ctx, "users/${r.id}/tracks", mapOf("limit" to "50", "linked_partitioning" to "1"))
                    } else apiGetUrl(ctx, next)
                    val (batch, nextHref) = SoundCloudParser.parseTrackPage(body)
                    all += batch
                    next = nextHref?.toHttpUrlOrNull()?.takeIf { it.host == API_HOST }
                    pages++
                } while (next != null && pages < MAX_PAGES)
                if (next != null) note = ctx.strings.get(R.string.plugin_soundcloud_truncated, all.size)
                tracks = all
                title = r.username.ifBlank { "SoundCloud" }
            }
            is Resolved.Other -> return PluginResult.Unsupported(ctx.strings.get(R.string.plugin_soundcloud_page_unsupported))
        }
        if (tracks.isEmpty()) return PluginResult.Failed(ctx.strings.get(R.string.plugin_soundcloud_empty))

        val gate = DownloadGate()
        val items = tracks.map { toItem(it, ctx, gate) }
        return PluginResult.Found(title, items, note)
    }

    /** Remembers an account-wide refusal so a playlist does not repeat the same failing call for every track. */
    private class DownloadGate { var blockedReason: String? = null }

    private suspend fun toItem(t: Track, ctx: PluginContext, gate: DownloadGate): PluginItem {
        val fallbackUrl = t.permalinkUrl ?: "https://api.soundcloud.com/tracks/${t.id}"
        if (!t.canDownload) {
            // No stream extraction of any kind: the item is only listed, unchecked and not startable.
            return PluginItem(
                url = fallbackUrl, fileName = SoundCloudParser.buildFileName(t.artist, t.title, null),
                category = FileCategory.AUDIO, downloadable = false,
                note = ctx.strings.get(R.string.plugin_soundcloud_not_downloadable),
            )
        }
        gate.blockedReason?.let {
            return PluginItem(
                url = fallbackUrl, fileName = SoundCloudParser.buildFileName(t.artist, t.title, null),
                category = FileCategory.AUDIO, downloadable = false, error = it, note = it,
            )
        }
        return try {
            val redirect = SoundCloudParser.parseRedirectUri(apiGet(ctx, "tracks/${t.id}/download", emptyMap(), refreshOnAuthError = false))
                ?: throw PluginException(ctx.strings.get(R.string.plugin_soundcloud_download_failed, 0))
            PluginItem(
                url = redirect,
                fileName = SoundCloudParser.buildFileName(t.artist, t.title, SoundCloudParser.fileExtension(redirect, t.originalFormat)),
                category = FileCategory.AUDIO,
                key = "soundcloud:${t.id}",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthException) {
            gate.blockedReason = e.message
            PluginItem(
                url = fallbackUrl, fileName = SoundCloudParser.buildFileName(t.artist, t.title, null),
                category = FileCategory.AUDIO, downloadable = false, error = e.message, note = e.message,
            )
        } catch (e: Exception) {
            PluginItem(
                url = fallbackUrl, fileName = SoundCloudParser.buildFileName(t.artist, t.title, null),
                category = FileCategory.AUDIO, downloadable = false, error = e.message,
                note = e.message ?: ctx.strings.get(R.string.plugin_soundcloud_download_failed, 0),
            )
        }
    }

    // ---- network

    private fun followShortLink(short: HttpUrl, ctx: PluginContext): HttpUrl {
        val req = Request.Builder().url(short).header("User-Agent", BROWSER_UA).get().build()
        ctx.client.newCall(req).execute().use { r ->
            val final = r.request.url
            if (final.host.lowercase() == "on.soundcloud.com" || !final.host.lowercase().endsWith("soundcloud.com")) {
                throw PluginException(ctx.strings.get(R.string.plugin_soundcloud_http, r.code))
            }
            return final
        }
    }

    private suspend fun clientId(ctx: PluginContext, forceRefresh: Boolean): String {
        ctx.options["clientId"]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return idLock.withLock {
            if (!forceRefresh) cachedClientId?.let { return@withLock it }
            val found = discoverClientId(ctx) ?: throw PluginException(ctx.strings.get(R.string.plugin_soundcloud_no_client_id))
            cachedClientId = found
            found
        }
    }

    private fun get(ctx: PluginContext, url: String, ua: String = BROWSER_UA): String {
        val req = Request.Builder().url(url).header("User-Agent", ua).get().build()
        ctx.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body?.string().orEmpty()
        }
    }

    private fun discoverClientId(ctx: PluginContext): String? {
        val html = get(ctx, "https://soundcloud.com/")
        SoundCloudParser.extractClientId(html)?.let { return it }
        // The id lives in one of the web-app bundles, usually one of the last ones.
        for (js in SoundCloudParser.extractAssetUrls(html).asReversed().take(12)) {
            val text = runCatching { get(ctx, js) }.getOrNull() ?: continue
            SoundCloudParser.extractClientId(text)?.let { return it }
        }
        return null
    }

    private suspend fun apiGet(ctx: PluginContext, path: String, params: Map<String, String>, refreshOnAuthError: Boolean = true): String {
        val b = API_BASE.newBuilder().addPathSegments(path)
        params.forEach { (k, v) -> b.addQueryParameter(k, v) }
        return apiGetUrl(ctx, b.build(), refreshOnAuthError)
    }

    /** GET with client_id; on 401/403 the auto-discovered id is refreshed once and the call retried. */
    private suspend fun apiGetUrl(ctx: PluginContext, base: HttpUrl, refreshOnAuthError: Boolean = true): String {
        val userId = ctx.options["clientId"]?.isNotBlank() == true
        // The token typed in the module settings wins; otherwise the one of the signed-in account (its oauth_token cookie).
        val token = ctx.options["oauthToken"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: ctx.accounts?.cookieValue("soundcloud.com", "oauth_token")?.trim()?.takeIf { it.isNotEmpty() }
        var refreshed = false
        var id = clientId(ctx, false)
        while (true) {
            val req = Request.Builder()
                .url(base.newBuilder().setQueryParameter("client_id", id).build())
                .header("User-Agent", BROWSER_UA).header("Accept", "application/json")
                .apply { if (token != null) header("Authorization", "OAuth $token") }.get().build()
            val (code, body) = ctx.client.newCall(req).execute().use { it.code to it.body?.string().orEmpty() }
            when {
                code in 200..299 -> return body
                (code == 401 || code == 403) && !userId && !refreshed && refreshOnAuthError -> {
                    refreshed = true
                    id = clientId(ctx, true)
                }
                (code == 401 || code == 403) && !refreshOnAuthError ->
                    throw AuthException(ctx.strings.get(if (token != null) R.string.plugin_soundcloud_token_rejected else R.string.plugin_soundcloud_login_required))
                // A personal mix or a private set is "not found" for anyone who is not signed in.
                code == 404 && token == null && refreshOnAuthError -> throw AuthException(ctx.strings.get(R.string.plugin_soundcloud_not_found_signin))
                (code == 401 || code == 403) && userId -> throw PluginException(ctx.strings.get(R.string.plugin_soundcloud_client_rejected))
                else -> throw PluginException(ctx.strings.get(R.string.plugin_soundcloud_http, code))
            }
        }
    }

    private companion object {
        const val API_HOST = "api-v2.soundcloud.com"
        val API_BASE = "https://$API_HOST/".toHttpUrl()
        const val MAX_PAGES = 10
        /** Desktop UA on purpose: a mobile UA is redirected to m.soundcloud.com, which has no web-app bundles. */
        const val BROWSER_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    }
}

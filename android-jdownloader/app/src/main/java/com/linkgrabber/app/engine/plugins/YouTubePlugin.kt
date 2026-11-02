package com.linkgrabber.app.engine.plugins

import com.linkgrabber.app.R
import okhttp3.HttpUrl

/** Deliberately minimal: YouTube forbids third-party downloads, so this only explains why. */
class YouTubePlugin : SitePlugin {
    override val id = "youtube"
    override val displayName = "YouTube"
    override val descriptionRes = R.string.plugin_youtube_desc

    override fun matches(url: HttpUrl): Boolean {
        val h = url.host.lowercase()
        return h == "youtu.be" || h == "youtube.com" || h.endsWith(".youtube.com")
    }

    override suspend fun resolve(url: String, ctx: PluginContext): PluginResult =
        PluginResult.Unsupported(ctx.strings.get(R.string.plugin_youtube_unsupported))
}

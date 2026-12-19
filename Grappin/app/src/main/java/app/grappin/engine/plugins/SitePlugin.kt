package app.grappin.engine.plugins

import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaBackend
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/**
 * A per-site "host module". To add one: implement this interface in one class and add an instance to
 * [PluginRegistry.plugins]. Modules must only return files the site itself offers for download.
 */
interface SitePlugin {
    /** Stable identifier, used to persist the enable toggle and the module options. */
    val id: String
    val displayName: String
    /** Optional string resource describing the module in the settings screen (0 = none). */
    val descriptionRes: Int get() = 0
    /** Optional text settings shown under the module in the settings screen. */
    val options: List<PluginOption> get() = emptyList()
    /**
     * True: besides the hosts in [matches], the module may also be tried on any other web page, but only after the
     * direct-file check found an HTML page (see MainViewModel). [PluginResult.NotHandled] then continues with the
     * generic page analysis.
     */
    val triesGenericPages: Boolean get() = false

    fun matches(url: HttpUrl): Boolean
    suspend fun resolve(url: String, ctx: PluginContext): PluginResult
}

/** A text setting of a module; stored under "<plugin id>.<key>". */
data class PluginOption(val key: String, val labelRes: Int, val hintRes: Int = 0)

/** Looks up localized strings without tying plugins to an Android Context (keeps them unit-testable). */
fun interface PluginStrings {
    fun get(id: Int, vararg args: Any): String
}

class PluginContext(
    val client: OkHttpClient,
    /** The module's own options, keyed by [PluginOption.key]. */
    val options: Map<String, String>,
    val strings: PluginStrings,
    /** yt-dlp access for media modules (null in unit tests). */
    val media: MediaBackend? = null,
    /** Signed-in sites (null in unit tests / when the user has none). */
    val accounts: app.grappin.accounts.AccountAccess? = null,
)

data class PluginItem(
    val url: String,
    val fileName: String,
    /** -1 = unknown; the grabber then probes the URL. */
    val size: Long = -1,
    val category: FileCategory = FileCategory.OTHER,
    val note: String? = null,
    val error: String? = null,
    /** Extra request headers needed to download [url]. */
    val headers: Map<String, String> = emptyMap(),
    /** False: shown in the grabber (unchecked) but cannot be started; [note] says why. */
    val downloadable: Boolean = true,
    /** Set for yt-dlp media: the item is downloaded by yt-dlp, [url] is the page to hand to it. */
    val media: PluginMedia? = null,
    /** Stable id of the item inside the module ("<module>:<id>"): when [url] expires the same item is found again by it. Null = none. */
    val key: String? = null,
)

data class PluginMedia(
    val title: String,
    val uploader: String? = null,
    val durationSec: Long? = null,
    val thumbnail: String? = null,
    /** Highest video height offered by the site, when known. */
    val maxHeight: Int? = null,
    /** "<extractor>:<id>" of the media (see MediaKeys), to recognise it behind another URL. */
    val key: String? = null,
    /** Playable addresses found when the page was read (picture + sound, sound only), for "play now". */
    val stream: app.grappin.player.ResolvedStream? = null,
    val audioStream: app.grappin.player.ResolvedStream? = null,
    /** When the media was published, when the site says (kept with the download: see DownloadEntity.publishedAt). */
    val publishedAt: app.grappin.library.PublishedDate? = null,
)

sealed interface PluginResult {
    data class Found(val title: String, val items: List<PluginItem>, val note: String? = null) : PluginResult
    /** The site does not allow downloading this; [reason] is shown to the user and no generic fallback is tried. */
    data class Unsupported(val reason: String) : PluginResult
    /** The module does not know this page (e.g. yt-dlp "Unsupported URL"): silently continue with the generic path. */
    data object NotHandled : PluginResult
    /** The module failed; the grabber falls back to the generic path and shows [error]. */
    data class Failed(val error: String, val signIn: app.grappin.accounts.SignInOffer? = null) : PluginResult
}

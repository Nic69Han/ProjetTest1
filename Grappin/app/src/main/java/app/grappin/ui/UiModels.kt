package app.grappin.ui

import app.grappin.backup.BackupData
import app.grappin.dupes.DupInfo
import app.grappin.dupes.DupMatch
import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaPreset
import app.grappin.engine.plugins.PluginMedia
import app.grappin.player.LibraryItem
import app.grappin.rules.LinkSource
import app.grappin.rules.RuleHit
import app.grappin.util.Format
import app.grappin.util.Priority
import kotlinx.coroutines.flow.first

data class GrabItem(
    val id: Long,
    val url: String,
    val fileName: String,
    val size: Long = -1,
    val mimeType: String? = null,
    val resolving: Boolean = true,
    val online: Boolean = false,
    val acceptRanges: Boolean = false,
    val error: String? = null,
    val category: FileCategory = FileCategory.OTHER,
    val checked: Boolean = true,
    /** True while the page behind this link is being analysed. */
    val analyzing: Boolean = false,
    val note: String? = null,
    /** Set with a failure note on a site that has a sign-in: the row offers "Sign in to <site>" and "Retry". */
    val signIn: app.grappin.accounts.SignInOffer? = null,
    /** Extra request headers required by the source (site module). */
    val headers: Map<String, String> = emptyMap(),
    /** False for items a site module lists but that cannot be downloaded (always unchecked). */
    val downloadable: Boolean = true,
    /** Set for yt-dlp media items (downloaded by yt-dlp, not over plain HTTP). */
    val media: PluginMedia? = null,
    val preset: MediaPreset = MediaPreset.BEST_VIDEO,
    /** yt-dlp format selector used when [preset] is CUSTOM. */
    val customFormat: String = "",
    /** Hash announced by the server / page, as "algo:hex". */
    val checksum: String? = null,
    /** Media format chosen in the add sheet for the media found behind this link. */
    val presetOverride: MediaPreset? = null,
    /** "Analyse pages" choice made in the add sheet (null = the global setting). */
    val deepOverride: Boolean? = null,
    /** Where the link came from (rules can depend on it). */
    val source: LinkSource = LinkSource.PASTED,
    /** Title of the page / playlist the link was found on. */
    val pageTitle: String? = null,
    /** True once the filters had their say on this item (they run when the item has been resolved). */
    val evaluated: Boolean = false,
    /** Hidden by a link filter; kept so the user can restore it. */
    val filtered: Boolean = false,
    /** Name of the filter that ignored it. */
    val filteredBy: String? = null,
    /** Restored by the user: the filters do not look at it again. */
    val filterExempt: Boolean = false,
    // ---- set by automatic rules (null = not touched)
    val priority: Priority? = null,
    val folder: String? = null,
    val archivePassword: String? = null,
    val autoExtract: Boolean? = null,
    val autoStart: Boolean? = null,
    /** The name the link had before a rename rule. */
    val originalName: String? = null,
    /** The rules whose values this item carries (drives the "rule" chip). */
    val ruleHits: List<RuleHit> = emptyList(),
    /** Set when the link duplicates a download that is pending, running or finished (drives the badge). */
    val dup: DupInfo? = null,
    /** True once the duplicate check had its say on this item (it may uncheck the item the first time only). */
    val dupChecked: Boolean = false,
    /** FTP / SFTP folder links: the file's folder below the linked folder ("sub/dir"), kept as sub-folders of the package. */
    val relDir: String? = null,
    /** The page (or site-module link) this file was found on, and its id inside it: lets the download renew an expired link. */
    val sourceUrl: String? = null,
    val sourceKey: String? = null,
)

/** The question shown while a batch with duplicates waits to be started (one duplicate at a time). */
data class DupPrompt(val fileName: String, val matches: List<DupMatch>, val remaining: Int, val canOverwrite: Boolean)

data class GrabPackage(val id: Long, val name: String, val items: List<GrabItem>, val userNamed: Boolean = false)

/** State of the import dialog: a file was read and can be imported, or it was rejected with a message. */
sealed interface ImportState {
    data class Preview(val data: BackupData) : ImportState
    data class Failed(val message: String) : ImportState
}

data class PlaylistView(
    val id: Long, val name: String, val locations: List<String>, val items: List<app.grappin.player.LibraryItem?>,
    /** Set for a playlist made from a streaming link: its source and cover (its [items] mix files and streamed titles). */
    val streaming: app.grappin.player.StreamingInfo? = null,
)

/**
 * The two tabs of the navigation bar (the "+" between them is not a tab: it opens the add-links sheet). The analysed links awaiting
 * review, the Settings and the photo viewer are full-screen pages ([Screen]), not tabs.
 */
enum class Tab { DOWNLOADS, LIBRARY }

/** A full-screen page opened above the tabs. Editors carry the id of the rule being edited (null = a new one). */
sealed interface Screen {
    data object Filters : Screen
    data class FilterEditor(val id: String?) : Screen
    data object Rules : Screen
    data object Stats : Screen
    /** The Space page: phone gauge, suggestions, threshold (the review and trash sheets open on it). */
    data object Space : Screen
    /** The analysed links awaiting "Download N files". */
    data object Review : Screen
    data class RuleEditor(val id: String?) : Screen
    data class Playlist(val id: Long) : Screen
    /** An album or an artist of the music on the phone, by its group key (see [app.grappin.player.LibraryGroup]). */
    data class Album(val key: String) : Screen
    data class Artist(val key: String) : Screen
    /** The favourites and the recent plays: read-only variants of the playlist page. */
    data object Favorites : Screen
    data object Recents : Screen
    /** The in-app browser used to sign in to a site; [label] is the name shown in the title. */
    data class SignIn(val startUrl: String, val label: String) : Screen
    /** Settings: the home page and its sub-pages (see [MainViewModel.settingsStack]), reached from the round button of the headers. */
    data object Settings : Screen
    /** The photo viewer over the photos [keys] (their locations), opened on [start]. */
    data class PhotoViewer(val keys: List<String>, val start: Int) : Screen
    /** "Découvrir": the charts, the live radios and the free books. */
    data object Charts : Screen
    data object Radio : Screen
    data object FreeBooks : Screen
    /** "Fais découvrir Grappin": the QR code and the share buttons. */
    data object Invite : Screen
    /** The Explorer: search over the whole web catalogue and the library, and the genres. */
    data object Search : Screen
    /** The search over everything in the library only (the "Sur ton téléphone" section's "see all"). */
    data object LibrarySearch : Screen
    /** Moments: the suggested films and the ones already made. */
    data object Moments : Screen
    /** "Flux": the full-screen vertical feed of short videos, song extracts and memories. */
    data object Feed : Screen
    data object Adult : Screen
    /** The debug journal of beta builds (opened from the About page). */
    data object Journal : Screen
    /** The page of a free reading (an audiobook) of the Explorer: cover, readers, chapters, keep. */
    data class Audiobook(val id: String) : Screen
    /** The page of a text book of the Explorer: "Read" (a temporary copy) and "Keep". */
    data class BookPage(val book: app.grappin.explorer.ExplorerResult) : Screen
    /** The temporary space: the copies of books opened without downloading, to keep or delete. */
    data object TempSpace : Screen
}

/** One site found in a cookies.txt file, with the number of cookies it has. */
data class ImportSite(val key: String, val label: String, val domains: List<String>, val count: Int)

/** State of the cookies.txt import dialog. */
sealed interface CookieImportState {
    data class Preview(val sites: List<ImportSite>, val cookies: List<app.grappin.accounts.StoredCookie>, val skipped: Int) : CookieImportState
    data class Failed(val message: String) : CookieImportState
}

/** Format choice of the add-links sheet. */
enum class MediaMode { VIDEO, AUDIO, CUSTOM }

/** Light haptic cues requested by the view model (the UI performs them). */
enum class Haptic { ADD, START, DONE }

/** A page whose window is kept out of every picture of the screen is in the stack: no picture-in-picture window then. */
fun List<Screen>.hasPrivatePage(): Boolean = any { it is Screen.Adult }

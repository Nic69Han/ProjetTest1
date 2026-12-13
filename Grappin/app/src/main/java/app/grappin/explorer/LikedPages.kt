package app.grappin.explorer

import androidx.compose.runtime.Immutable
import app.grappin.data.LikedPageEntity
import app.grappin.dupes.UrlNormalizer

/** What a liked page is: a playlist or an album (opened as a list of titles), an artist, or a podcast show. */
enum class LikedKind {
    PLAYLIST, ALBUM, ARTIST, SHOW;

    /** An artist or a show: followed ("Suivre"), drawn round. A playlist and an album are liked (the heart), drawn square. */
    val isChannel: Boolean get() = this == ARTIST || this == SHOW
}

/** The three tabs of the Favourites screen: the titles are the existing list; the playlists (with the albums) and the channels (artists and shows) are the liked pages. */
enum class LikedTab { TITLES, PLAYLISTS, CHANNELS }

/**
 * A liked page: only its reference. [refKey] is the one key of the page whichever screen it was liked from; [source] and [address] are what the Explorer
 * opens it with again; the rest is what the grid shows while nothing is read (nothing is downloaded, and nothing is asked for the grid).
 */
@Immutable
data class LikedRef(
    val refKey: String,
    val kind: LikedKind,
    val source: String,
    val address: String,
    val title: String,
    val subtitle: String? = null,
    val coverUrl: String? = null,
    val count: Int = 0,
    val feedUrl: String? = null,
    val addedAt: Long = 0,
)

/**
 * The liked pages, pure and unit-tested: result -> reference, reference -> what opens the page again, the optimistic toggle, the order and the
 * grouping of the Favourites screen. A title, a video, a book or a radio is not a page: its heart is the existing one (see [app.grappin.player.Favorites]).
 */
object LikedPages {
    /** The internal source recorded for a podcast show (a show has no [ExplorerSource]). */
    const val SHOW_SOURCE = "PODCAST"

    private fun keyOf(kind: LikedKind, address: String): String = kind.name + "|" + if (kind == LikedKind.SHOW) address.trim() else pageAddress(address)

    private val YT_HOST = Regex("""^https?://(?:www\.|m\.|music\.)?youtube\.com(?:[/?#]|$)""", RegexOption.IGNORE_CASE)
    private val YT_LIST = Regex("""[?&]list=([A-Za-z0-9_-]+)""")

    /**
     * The comparable form of a page's address. A YouTube list is its list id whatever the link it was reached by ("watch?v=…&list=…&index=3" is the
     * list, not its first video, which [UrlNormalizer] alone would keep); anything else is the canonical link.
     */
    internal fun pageAddress(address: String): String {
        val a = address.trim()
        if (YT_HOST.containsMatchIn(a)) YT_LIST.find(a.substringBefore('#'))?.let { return "https://www.youtube.com/playlist?list=" + it.groupValues[1] }
        return UrlNormalizer.normalize(a)
    }

    /**
     * The id a show is known by: a show first met in the Deezer directory keeps its Deezer id once its page has found it in the other directory
     * (the page shows the found one, with a new id), so the heart of its row and the "Suivi" of its page are one.
     */
    private fun showKeyId(show: PodcastShow): String = show.deezerId?.let { "d$it" } ?: show.id.trim()

    /**
     * The reference of an Explorer result, null when the result is not a page that can be liked: only playlists, albums and artists, with a title, and an
     * address on the official hosts of its source that the page reads from (the same rules as opening it).
     */
    fun refOf(r: ExplorerResult, now: Long = 0): LikedRef? {
        val kind = when (r.type) {
            ResultType.PLAYLIST -> LikedKind.PLAYLIST
            ResultType.ALBUM -> LikedKind.ALBUM
            ResultType.ARTIST -> LikedKind.ARTIST
            else -> return null
        }
        if (r.title.isBlank() || ExplorerUrls.pasteUrl(r) == null) return null
        if (kind != LikedKind.ARTIST && ExplorerListSources.kindOf(r) == null) return null
        val url = r.url.trim()
        return LikedRef(keyOf(kind, url), kind, r.source.name, url, r.title.trim(), r.subtitle?.trim()?.takeIf { it.isNotEmpty() }, r.coverUrl?.takeIf { it.isNotBlank() }, r.trackCount?.coerceAtLeast(0) ?: 0, null, now)
    }

    /**
     * The reference of the page of a list, with what the page knows once it has read the list (its own title, owner, cover and number of titles) in
     * place of what the tapped result said; the key stays the one of the result, so the heart of the row and the heart of the page are one.
     */
    fun refOf(page: ExplorerListPage, now: Long = 0): LikedRef? =
        refOf(page.result.copy(title = page.title.ifBlank { page.result.title }, subtitle = page.owner, coverUrl = page.coverUrl, trackCount = if (page.loaded) page.count else page.result.trackCount), now)

    /** The reference of a podcast show (null for one with no id or no name). */
    fun refOf(show: PodcastShow, now: Long = 0): LikedRef? {
        if (show.id.isBlank() || show.title.isBlank()) return null
        return LikedRef(
            keyOf(LikedKind.SHOW, showKeyId(show)), LikedKind.SHOW, SHOW_SOURCE, show.id.trim(), show.title.trim(), show.producer?.trim()?.takeIf { it.isNotEmpty() },
            show.coverUrl?.takeIf { it.isNotBlank() }, show.episodes?.coerceAtLeast(0) ?: 0, show.feedUrl?.takeIf { it.isNotBlank() }, now,
        )
    }

    /** The result that opens the page of a playlist, an album or an artist again (null for a show, or when the source is not known any more). */
    fun resultOf(ref: LikedRef): ExplorerResult? {
        val type = when (ref.kind) {
            LikedKind.PLAYLIST -> ResultType.PLAYLIST
            LikedKind.ALBUM -> ResultType.ALBUM
            LikedKind.ARTIST -> ResultType.ARTIST
            LikedKind.SHOW -> return null
        }
        val source = ExplorerSource.entries.firstOrNull { it.name == ref.source } ?: return null
        val r = ExplorerResult(type, ref.title, ref.address, source, ref.subtitle, trackCount = ref.count.takeIf { it > 0 }, coverUrl = ref.coverUrl)
        // The same rules as liking it: an address this version would not open (a host no longer accepted) is not opened on an empty page.
        return r.takeIf { refOf(it) != null }
    }

    /** The show that opens the page of a podcast show again (null for the other kinds). */
    fun showOf(ref: LikedRef): PodcastShow? {
        if (ref.kind != LikedKind.SHOW) return null
        val id = ref.address
        if (id.isBlank() || ref.title.isBlank()) return null
        // The Deezer id is the address of a show liked from its Deezer row, or the key of one liked from its page once found in the other directory.
        val keyId = ref.refKey.substringAfter('|', "")
        val deezerId = (id.takeIf { it.startsWith("d") } ?: keyId.takeIf { it.startsWith("d") })?.drop(1)?.toLongOrNull()
        return PodcastShow(
            id, ref.title, ref.subtitle, ref.count.takeIf { it > 0 }, ref.coverUrl, ref.feedUrl,
            appleId = id.takeIf { it.startsWith("a") }?.drop(1)?.toLongOrNull(), deezerId = deezerId,
        )
    }

    fun toEntity(ref: LikedRef): LikedPageEntity =
        LikedPageEntity(ref.refKey, ref.kind.name, ref.source, ref.address, ref.title, ref.subtitle, ref.coverUrl, ref.count, ref.feedUrl, ref.addedAt)

    /** A stored row as a reference; null for a row of a kind this version does not know (a database written by a later one). */
    fun fromEntity(e: LikedPageEntity): LikedRef? {
        val kind = LikedKind.entries.firstOrNull { it.name == e.kind } ?: return null
        return LikedRef(e.refKey, kind, e.source, e.address, e.title, e.subtitle, e.coverUrl, e.itemCount, e.feedUrl, e.addedAt)
    }

    /** True when [ref]'s heart (its "Suivi") is on. */
    fun isLiked(keys: Set<String>, ref: LikedRef): Boolean = ref.refKey in keys

    /** What a tap does: [ref] is added when it is not liked, removed when it is. [visible] is what the screens show now (the stored keys with the taps not written yet). */
    data class Toggle(val ref: LikedRef, val on: Boolean)

    fun toggle(ref: LikedRef, visible: Set<String>): Toggle = Toggle(ref, ref.refKey !in visible)

    /** "Remove": only ever removes (a second tap on a page already removed does nothing, it never likes it again). Null when [ref] is not liked. */
    fun remove(ref: LikedRef, visible: Set<String>): Toggle? = if (ref.refKey in visible) Toggle(ref, false) else null

    /** Newest like first; the same date by key, so the order never jumps. */
    fun sorted(list: List<LikedRef>): List<LikedRef> = list.sortedWith(compareByDescending<LikedRef> { it.addedAt }.thenBy { it.refKey })

    fun tabOf(kind: LikedKind): LikedTab = if (kind.isChannel) LikedTab.CHANNELS else LikedTab.PLAYLISTS

    /** The pages of a tab ([LikedTab.TITLES] has none: its list is the titles'), already sorted. */
    fun inTab(list: List<LikedRef>, tab: LikedTab): List<LikedRef> = if (tab == LikedTab.TITLES) emptyList() else sorted(list.filter { tabOf(it.kind) == tab })

    /** The row of the home page: the newest liked pages, at most [max]; empty (so no row) when nothing is liked. */
    fun forHome(list: List<LikedRef>, max: Int = HOME_MAX): List<LikedRef> = sorted(list).take(max)

    /** The tab the Favourites screen opens on when the person comes from the home row: the one of the newest liked page. */
    fun tabFor(list: List<LikedRef>): LikedTab = sorted(list).firstOrNull()?.let { tabOf(it.kind) } ?: LikedTab.TITLES

    const val HOME_MAX = 12
}

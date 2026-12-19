package app.grappin.ui

import app.grappin.R
import app.grappin.explorer.LikedKind
import app.grappin.explorer.LikedPages
import app.grappin.explorer.LikedRef
import app.grappin.explorer.LikedTab
import app.grappin.player.Favorites
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The liked pages (playlists, albums, artists, podcast shows): their hearts, their lists for the Favourites screen and the home page, and the taps.
 * It keeps references only (see [LikedPages]); the lists are read from the database off the main thread and shared by every screen. A tap flips
 * its heart at once (the keys include it before the write) and is written in the order of the taps. Nothing is sent anywhere.
 */
class LikedController internal constructor(private val env: UiEnv) {
    private val scope = env.scope
    private val dao = env.c.db.playerDao()

    /** Every liked page, newest first. A small table: it is read from the start, so that a heart is right the first time it is drawn. */
    val rows: StateFlow<List<LikedRef>> = dao.observeLikedPages()
        .map { l -> LikedPages.sorted(l.mapNotNull(LikedPages::fromEntity)) }
        .distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Taps the database has not confirmed yet (true: liked, false: unliked): the heart flips at once, before the write. */
    private val pending = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** The writes, one at a time in the order of the taps (a quick on / off ends off in the database too). */
    private val writes = Dispatchers.IO.limitedParallelism(1)
    /** Room runs a suspending write on its own executor (the coroutine lets go of [writes] while it waits): the lock keeps the taps' order to the end. */
    private val writeLock = Mutex()

    private val storedKeys: StateFlow<Set<String>> = rows.map { l -> l.mapTo(LinkedHashSet()) { it.refKey } as Set<String> }
        .distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** The key of every liked page, for every heart of the app (the rows, the pages, the follow buttons). */
    val keys: StateFlow<Set<String>> = combine(storedKeys, pending) { stored, p -> Favorites.withPending(stored, p) }
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** The playlists and albums, newest first. */
    val playlists: StateFlow<List<LikedRef>> = rows.map { LikedPages.inTab(it, LikedTab.PLAYLISTS) }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, LikedPages.inTab(rows.value, LikedTab.PLAYLISTS))
    /** The artists and the shows, newest first. */
    val channels: StateFlow<List<LikedRef>> = rows.map { LikedPages.inTab(it, LikedTab.CHANNELS) }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, LikedPages.inTab(rows.value, LikedTab.CHANNELS))
    /** The row of the home page: the newest few; empty while nothing is liked (the row is not shown). */
    val home: StateFlow<List<LikedRef>> = rows.map { LikedPages.forHome(it) }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, LikedPages.forHome(rows.value))

    init {
        // A tap the stored state already shows is confirmed: it is not kept as pending.
        scope.launch { storedKeys.collect { stored -> pending.update { Favorites.settle(it, stored) } } }
    }

    /** The heart or the follow button of [ref]: liked when it is not, unliked when it is. Read from the sources, so that a second tap right after the first sees it. */
    fun toggle(ref: LikedRef) = change(ref, remove = false)

    /** "Remove" of the Favourites screen: removes at once (optimistic) and never likes again, whatever the number of taps. */
    fun remove(ref: LikedRef) = change(ref, remove = true)

    private fun change(ref: LikedRef, remove: Boolean) {
        val visible = Favorites.withPending(rows.value.mapTo(HashSet()) { it.refKey }, pending.value)
        val stamped = ref.copy(addedAt = System.currentTimeMillis())
        val t = (if (remove) LikedPages.remove(stamped, visible) else LikedPages.toggle(stamped, visible)) ?: return
        pending.update { it + (t.ref.refKey to t.on) }
        if (t.on) env.messages.tryEmit(addedMessage(t.ref))
        scope.launch(writes) {
            try {
                writeLock.withLock {
                if (t.on) {
                    val r = t.ref
                    dao.addLikedPage(r.refKey, r.kind.name, r.source, r.address, r.title, r.subtitle, r.coverUrl, r.count, r.feedUrl, r.addedAt)
                } else dao.removeLikedPage(t.ref.refKey)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The write failed: the heart goes back to what is stored, unless a later tap already changed it again.
                pending.update { m -> if (m[t.ref.refKey] == t.on) m - t.ref.refKey else m }
            }
        }
    }

    private fun addedMessage(ref: LikedRef): String = when (ref.kind) {
        LikedKind.PLAYLIST -> env.str(R.string.liked_added_playlist)
        LikedKind.ALBUM -> env.str(R.string.liked_added_album)
        LikedKind.ARTIST, LikedKind.SHOW -> env.str(R.string.liked_followed, ref.title)
    }

    // The tab the Favourites screen opens on when it is opened from the home row (read once).
    private var requestedTab: LikedTab? = null
    fun requestTab(tab: LikedTab?) { requestedTab = tab }
    fun takeRequestedTab(): LikedTab? = requestedTab.also { requestedTab = null }

    /**
     * The tab the Favourites screen shows. Kept here, not in the screen: a page opened from the grid covers the screen (it leaves the composition),
     * and back must find the tab it was opened from. Set again each time the screen is opened afresh ([enterFavorites]).
     */
    val tab = MutableStateFlow(LikedTab.TITLES)
    fun setTab(t: LikedTab) { tab.value = t }
    /** The Favourites screen is opened (not returned to): the tab asked by the home row, else the titles. */
    fun enterFavorites() { tab.value = takeRequestedTab() ?: LikedTab.TITLES }
}

package app.grappin.ui

import androidx.media3.common.Player
import app.grappin.player.FavoriteEntry
import app.grappin.player.LibraryItem
import app.grappin.player.LibraryView
import app.grappin.player.QueueEntry
import app.grappin.player.ResumeInfo
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerProgress
import app.grappin.player.PlayerState
import app.grappin.player.SleepOption
import app.grappin.player.StreamDownload
import app.grappin.player.SleepTimer
import app.grappin.player.TrackChoices
import app.grappin.player.TrackOption
import app.grappin.data.PlaybackStateEntity
import kotlinx.coroutines.flow.StateFlow

/**
 * What the Player tab, the mini-player and the full player need from the app: state to observe and actions to call.
 * [VmPlayerHost] backs it with the [MainViewModel]; the screenshot tests back it with static data. Actions do nothing by default.
 */
interface PlayerHost {
    val playerState: StateFlow<PlayerState>
    val playerProgress: StateFlow<PlayerProgress>
    val playerSleep: StateFlow<SleepTimer>
    val playerTracks: StateFlow<TrackChoices>
    val playerPrefs: StateFlow<PlayerPrefs>
    val playerSurface: StateFlow<Player?>
    val libraryView: StateFlow<LibraryView>
    val librarySearch: StateFlow<String>
    val continueVideo: StateFlow<ResumeInfo?>
    val resumeAudio: StateFlow<ResumeInfo?>
    val recents: StateFlow<List<LibraryItem>>
    val favoriteLocations: StateFlow<Set<String>>
    val favoriteItems: StateFlow<List<FavoriteEntry>>
    val playerQueue: StateFlow<List<QueueEntry>>
    val playlists: StateFlow<List<PlaylistView>>
    val positions: StateFlow<Map<String, PlaybackStateEntity>>
    /** The download that runs for the streamed item now playing (drives the two-level bar); null when there is none. */
    val playerDownload: StateFlow<StreamDownload?> get() = NO_DOWNLOAD
    /** Player ids of the podcast episodes of the library (the music player then shows the 15 s / 30 s skip buttons). */
    val podcastIds: StateFlow<Set<Long>> get() = NO_IDS
    /** Counts the items the player could not play: the open row of a list shows "Cannot play, Retry" when it grows after the row opened. */
    val playerFailureSeq: StateFlow<Int> get() = NO_FAILURES

    /** The lyrics of the item now playing (the "Lyrics" view of the music player); nothing found by default. [durationMs] is the player's. */
    suspend fun loadLyrics(st: PlayerState, durationMs: Long): app.grappin.lyrics.LyricsResult = app.grappin.lyrics.LyricsResult.NotFound

    /** "Aussi dans ta bibliothèque": what the library holds that goes with [locations] (one file, or the files of an album / an artist); nothing by default. */
    fun relatedTo(locations: List<String>): kotlinx.coroutines.flow.Flow<List<app.grappin.library.Related>> = kotlinx.coroutines.flow.flowOf(emptyList())
    /** Plays or opens a suggestion. */
    fun openRelated(ctx: android.content.Context, r: app.grappin.library.Related) {}

    fun updatePlayerPrefs(f: (PlayerPrefs) -> PlayerPrefs) {}
    fun playerToggle() {}
    /** "Retry" of a row that could not play. */
    fun playerRetry() {}
    fun playerNext() {}
    fun playerPrevious() {}
    /** Moves to the queue entry [index] without changing whether it plays (the swipeable cover of the music player). */
    fun playerSeekToIndex(index: Int) {}
    fun playerSeekTo(ms: Long) {}
    fun playerSkip(deltaMs: Long) {}
    fun playerSetSpeed(s: Float) {}
    /** The speed of a long press on the picture (double while held): not remembered. */
    fun playerHoldSpeed(s: Float) {}
    /** The chapters of the item now playing (what the source declares or the file holds); empty when it has none. Blocking work: called off the main thread. */
    fun loadChapters(st: PlayerState, durationMs: Long): List<app.grappin.player.Chapter> = emptyList()
    fun playerCycleRepeat() {}
    fun playerToggleShuffle() {}
    fun playerSetSleep(o: SleepOption) {}
    fun playerStop() {}
    /** "Keep": downloads the streamed item now playing. */
    fun playerKeep() {}
    fun selectSubtitle(o: TrackOption?) {}
    fun selectAudioTrack(o: TrackOption) {}
    fun openQueue() {}
    fun expandPlayer() {}
    fun open(s: Screen) {}
    fun playLibraryItem(id: Long, startOver: Boolean = false) {}
    fun playAll(shuffle: Boolean) {}
    fun playItems(items: List<LibraryItem?>) {}
    /** The heart of [location] (a file, or a streamed title with its [ref]); toggles, persists, and every heart of that title follows. */
    fun toggleFavorite(location: String, ref: app.grappin.player.FavoriteRef? = null) {}
    /** The live station now playing: true when it is a favourite radio, false when not, null when the item is not a known station (a station is liked, a live track has no address to keep). */
    val liveFavorite: StateFlow<Boolean?> get() = NO_FLAG
    fun toggleLiveFavorite() {}
    fun removeFavorite(location: String) {}
    fun playNext(item: LibraryItem) {}
    fun addToQueue(item: LibraryItem) {}
    /** "Supprimer": asks for confirmation, then deletes the file and everything that refers to it. */
    fun askDelete(item: LibraryItem) {}
    fun addToPlaylist(id: Long, locations: List<String>) {}
    fun createPlaylist(name: String, first: List<String> = emptyList()) {}
    /** The "+" of the player: the item playing now goes in the playlist [id] (the sheet says "Added to <name>"). */
    fun addPlayingToPlaylist(id: Long) {}
    fun addPlayingToNewPlaylist(name: String) {}
    fun setLibrarySearch(q: String) {}
    /** Rescans Download/Grappin after the media permission was given (files left by an earlier install). */
    fun findExistingFiles() {}
    /** The person picked the Download/Grappin folder (books and documents of an earlier install) / whether that access is there. */
    fun onTreePicked(uri: android.net.Uri) {}
    val treeGranted: kotlinx.coroutines.flow.StateFlow<Boolean> get() = NO_TREE

    // ---- audiobooks (the chapter now playing is a book's: see PlayerState.audiobook)
    /** The bookmarks of a book. */
    fun audiobookBookmarks(bookId: String): kotlinx.coroutines.flow.Flow<List<app.grappin.data.AudioBookmarkEntity>> = kotlinx.coroutines.flow.flowOf(emptyList())
    fun audiobookAddBookmark() {}
    fun audiobookDeleteBookmark(id: Long) {}
    fun audiobookGoTo(bm: app.grappin.data.AudioBookmarkEntity) {}
    /** The book that was just started again where it was left (its player says "resumed where you left off"). */
    val audiobookResumedId: StateFlow<String?> get() = NO_RESUMED
    /** The books that are whole on the phone (their "Keep" is done). */
    val audiobookKeptIds: StateFlow<Set<String>> get() = NO_IDS_STR
    /** The ±30 s buttons: across the chapters of the book. */
    fun playerSkipBook(deltaMs: Long) {}
    /** A tap on a chapter of the book's list: it plays from its start. */
    fun playerJumpTo(index: Int) {}
}

private val NO_RESUMED: StateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null)
private val NO_IDS_STR: StateFlow<Set<String>> = kotlinx.coroutines.flow.MutableStateFlow(emptySet())

private val NO_DOWNLOAD: StateFlow<StreamDownload?> = kotlinx.coroutines.flow.MutableStateFlow(null)
private val NO_FLAG: StateFlow<Boolean?> = kotlinx.coroutines.flow.MutableStateFlow(false)
private val NO_IDS: StateFlow<Set<Long>> = kotlinx.coroutines.flow.MutableStateFlow(emptySet())
private val NO_FAILURES: StateFlow<Int> = kotlinx.coroutines.flow.MutableStateFlow(0)
private val NO_TREE: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)

/** The real thing: every call goes to the view model. */
class VmPlayerHost(private val vm: MainViewModel) : PlayerHost {
    override val playerState get() = vm.playerState
    override val playerProgress get() = vm.playerProgress
    override val playerSleep get() = vm.playerSleep
    override val playerTracks get() = vm.playerTracks
    override val playerPrefs get() = vm.playerPrefs
    override val playerSurface get() = vm.playerSurface
    override val libraryView get() = vm.libraryView
    override val librarySearch get() = vm.librarySearch
    override val continueVideo get() = vm.continueVideo
    override val resumeAudio get() = vm.resumeAudio
    override val recents get() = vm.recents
    override val favoriteLocations get() = vm.favoriteLocations
    override val favoriteItems get() = vm.favoriteItems
    override val playerQueue get() = vm.playerQueue
    override val playlists get() = vm.playlists
    override val positions get() = vm.positions
    override val playerDownload get() = vm.playerDownload
    override val podcastIds get() = vm.podcastIds
    override val playerFailureSeq get() = vm.playerFailureSeq

    override suspend fun loadLyrics(st: PlayerState, durationMs: Long) = vm.loadLyrics(st, durationMs)
    override fun relatedTo(locations: List<String>) = vm.relatedTo(locations)
    override fun openRelated(ctx: android.content.Context, r: app.grappin.library.Related) = vm.openRelated(ctx, r)
    override fun updatePlayerPrefs(f: (PlayerPrefs) -> PlayerPrefs) { vm.updatePlayerPrefs(f) }
    override fun playerToggle() = vm.playerToggle()
    override fun playerRetry() = vm.playerRetry()
    override fun playerNext() = vm.playerNext()
    override fun playerPrevious() = vm.playerPrevious()
    override fun playerSeekToIndex(index: Int) = vm.playerSeekToIndex(index)
    override fun playerSeekTo(ms: Long) = vm.playerSeekTo(ms)
    override fun playerSkip(deltaMs: Long) = vm.playerSkip(deltaMs)
    override fun playerSetSpeed(s: Float) = vm.playerSetSpeed(s)
    override fun playerHoldSpeed(s: Float) = vm.playerHoldSpeed(s)
    override fun loadChapters(st: PlayerState, durationMs: Long) = app.grappin.player.VideoChapterLoader.load(st.sourceUrl, st.location, durationMs)
    override fun playerCycleRepeat() = vm.playerCycleRepeat()
    override fun playerToggleShuffle() = vm.playerToggleShuffle()
    override fun playerSetSleep(o: SleepOption) = vm.playerSetSleep(o)
    override fun playerStop() = vm.playerStop()
    override fun playerKeep() = vm.playerKeep()
    override fun selectSubtitle(o: TrackOption?) = vm.selectSubtitle(o)
    override fun selectAudioTrack(o: TrackOption) = vm.selectAudioTrack(o)
    override fun openQueue() = vm.openQueue()
    override fun expandPlayer() = vm.expandPlayer()
    override fun open(s: Screen) = vm.open(s)
    override fun playLibraryItem(id: Long, startOver: Boolean) = vm.playLibraryItem(id, startOver)
    override fun playAll(shuffle: Boolean) = vm.playAll(shuffle)
    override fun playItems(items: List<LibraryItem?>) = vm.playItems(items)
    override fun toggleFavorite(location: String, ref: app.grappin.player.FavoriteRef?) = vm.toggleFavorite(location, ref)
    override val liveFavorite get() = vm.liveFavorite
    override fun toggleLiveFavorite() = vm.toggleLiveFavorite()
    override fun removeFavorite(location: String) = vm.removeFavorite(location)
    override fun playNext(item: LibraryItem) = vm.playNext(item)
    override fun addToQueue(item: LibraryItem) = vm.addToQueue(item)
    override fun askDelete(item: LibraryItem) = vm.askDelete(item.location)
    override fun addToPlaylist(id: Long, locations: List<String>) = vm.addToPlaylist(id, locations)
    override fun createPlaylist(name: String, first: List<String>) = vm.createPlaylist(name, first)
    override fun addPlayingToPlaylist(id: Long) = vm.addPlayingToPlaylist(id)
    override fun addPlayingToNewPlaylist(name: String) = vm.addPlayingToNewPlaylist(name)
    override fun setLibrarySearch(q: String) = vm.setLibrarySearch(q)
    override fun findExistingFiles() = vm.findExistingFiles()
    override fun onTreePicked(uri: android.net.Uri) = vm.onTreePicked(uri)
    override val treeGranted: kotlinx.coroutines.flow.StateFlow<Boolean> get() = vm.treeGranted
    override fun audiobookBookmarks(bookId: String) = vm.audiobooks.bookmarks(bookId)
    override fun audiobookAddBookmark() = vm.audiobooks.addBookmark()
    override fun audiobookDeleteBookmark(id: Long) = vm.audiobooks.deleteBookmark(id)
    override fun audiobookGoTo(bm: app.grappin.data.AudioBookmarkEntity) = vm.audiobooks.goTo(bm)
    override val audiobookResumedId get() = vm.audiobooks.resumedId
    override val audiobookKeptIds get() = vm.audiobooks.keptIds
    override fun playerSkipBook(deltaMs: Long) = vm.playerSkipBook(deltaMs)
    override fun playerJumpTo(index: Int) = vm.jumpToQueueItem(index)
}

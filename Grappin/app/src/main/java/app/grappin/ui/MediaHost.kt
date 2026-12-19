package app.grappin.ui

import app.grappin.player.LibraryItem
import app.grappin.player.MusicGroups
import app.grappin.player.VideoSections
import kotlinx.coroutines.flow.StateFlow

/** What the media pages (Music, Videos, Lists, albums, artists, streaming playlists) need on top of the player: groups, sections, and playlist actions. */
interface MediaHost : PlayerHost {
    /** What the phone scan added and left out (the summary line under the lists). */
    val phoneResult: StateFlow<app.grappin.phone.PhoneScanResult> get() = NO_PHONE
    val musicGroups: StateFlow<MusicGroups>
    val videoSections: StateFlow<VideoSections>

    /** "Flow": all the music, shuffled. */
    fun playFlow() {}
    /** Plays [items] in order from [startId] (or the first), or shuffled. [from]: the name of the album, artist or series ("Playing from"). */
    fun playList(items: List<LibraryItem?>, shuffle: Boolean = false, startId: Long? = null, from: String = "") {}
    /** Plays a playlist that mixes files and streamed titles, from [startLocation] or shuffled. */
    fun playPlaylist(id: Long, startLocation: String? = null, shuffle: Boolean = false) {}
    /** "Keep all": downloads the streamed titles of a streaming playlist. */
    fun keepPlaylist(id: Long) {}
    fun renamePlaylist(id: Long, name: String) {}
    fun deletePlaylist(id: Long) {}
    fun back() {}
}

private val NO_PHONE: StateFlow<app.grappin.phone.PhoneScanResult> = kotlinx.coroutines.flow.MutableStateFlow(app.grappin.phone.PhoneScanResult.EMPTY)

/** The real thing: every call goes to the view model. */
class VmMediaHost(private val vm: MainViewModel, base: PlayerHost = VmPlayerHost(vm)) : MediaHost, PlayerHost by base {
    override val phoneResult get() = vm.phoneResult
    override val musicGroups get() = vm.musicGroups
    override val videoSections get() = vm.videoSections
    override fun playFlow() = vm.playFlow()
    override fun playList(items: List<LibraryItem?>, shuffle: Boolean, startId: Long?, from: String) = vm.playItems(items, shuffle, startId, from)
    override fun playPlaylist(id: Long, startLocation: String?, shuffle: Boolean) = vm.playPlaylist(id, startLocation, shuffle)
    override fun keepPlaylist(id: Long) = vm.keepPlaylist(id)
    override fun renamePlaylist(id: Long, name: String) = vm.renamePlaylist(id, name)
    override fun deletePlaylist(id: Long) = vm.deletePlaylist(id)
    override fun back() = vm.back()
}

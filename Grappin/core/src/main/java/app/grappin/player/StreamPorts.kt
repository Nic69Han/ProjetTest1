package app.grappin.player

import kotlinx.coroutines.flow.Flow

/**
 * Port: keeps what is streamed and turns "keep" (by hand or automatic) into a normal download. The app implements it over its database and its
 * download queue; the core only knows these four questions.
 */
interface StreamKeepPort {
    /** An item started to play from the network: remembered (title, address, what keeping it takes). */
    suspend fun noteStarted(item: QueueItem)

    /** Queues the normal download of the streamed item at [url]. False when there is nothing to keep (unknown item) or it is already queued. */
    suspend fun keep(url: String): Boolean

    /** The item at [url] reached its end by streaming. True when this made it be kept on the phone by itself ([autoKeep]: the person allowed it). */
    suspend fun noteCompleted(url: String, autoKeep: Boolean): Boolean

    /** True when the item at [url] was kept (by hand or by itself). */
    suspend fun isKept(url: String): Boolean
}

/** Port: what the player needs to know of the connection (the app implements it over the system's connectivity). */
interface NetworkState {
    /** True when there is a connection to the internet; with [wifiOnly], only a Wi-Fi or Ethernet one counts. */
    fun isAllowed(wifiOnly: Boolean): Boolean

    /** True on a connection that is not billed by the amount (a metered hotspot is not). */
    fun isUnmetered(): Boolean
}

/** A download of an address that is complete and playable from the phone: [item] is the entry to play instead of the stream. */
data class FinishedDownload(val url: String, val item: QueueItem)

/** Port: how the downloads of the app relate to what is streamed (the app implements it over its download list, without leaking its rows). */
interface DownloadLinkPort {
    /** The running (or queued) download of the address [url] follows, with its share and speed; null when there is none. */
    fun activeDownload(url: Flow<String?>): Flow<StreamDownload?>

    /** The playable finished downloads by address; a new map each time the list of downloads changes. */
    val finished: Flow<Map<String, FinishedDownload>>
}

/** Port: where the place reached in a file is kept (the app implements it over its database). Calls are blocking-free but may take time: call them off the main thread. */
interface PlaybackPositionStore {
    suspend fun save(location: String, positionMs: Long, durationMs: Long, atMs: Long)
}

/** Port: what the player counts or notes about itself (anonymous counters when the person agreed, and short lines of the journal; never a title or an address). */
interface PlaybackTelemetry {
    fun feature(f: PlaybackFeature)

    /** A next item was warmed ahead of time; [outcome] names how it went. */
    fun preloaded(outcome: String, ms: Long)

    /** The next item made its first sound or picture after [ms]; [warmed]: it had been preloaded. */
    fun nextItemPlaying(warmed: Boolean, ms: Long)

    /** The player failed on an item ([stream]: it was played from the network); only the codes are noted, never a title or an address. */
    fun playbackError(errorCode: Int, errorCodeName: String?, stream: Boolean)
}

/** Something the person should hear about a stream, or answer. */
sealed interface StreamEvent {
    /** A short message; the screen layer picks the wording of [notice] in the person's language. [arg] is the title for the notices that have one. */
    data class Info(val notice: StreamNotice, val arg: String? = null) : StreamEvent

    /** On mobile data with "Wi-Fi only": ask once. */
    data object AskMobile : StreamEvent
}

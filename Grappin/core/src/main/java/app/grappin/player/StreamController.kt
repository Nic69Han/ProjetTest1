package app.grappin.player

import kotlinx.coroutines.CancellationException

/**
 * The rules of playing from the network, without any adapter: whether the connection allows it, the address of an item, keeping it, and what the
 * person is told. Everything it needs from outside goes through a port ([StreamAddressResolver], [StreamKeepPort], [NetworkState]); the screen
 * layer's side of the messages is [StreamNotice]. Behaviour is the one the player had before this was extracted.
 */
class StreamController(
    private val resolver: StreamAddressResolver,
    private val keeper: StreamKeepPort,
    private val network: NetworkState,
    /** "Wi-Fi only" streaming, read each time (the person can change it at any moment). */
    private val wifiOnly: () -> Boolean,
    /** Whether a title played to the end twice is kept by itself. */
    private val autoKeep: () -> Boolean,
    /** Where messages and the mobile data question go. */
    private val notify: (StreamEvent) -> Unit,
) {
    /** The person agreed to stream with mobile data (this run). */
    @Volatile var mobileApproved = false
        private set

    /** What the gate in front of a stream says: play, ask about mobile data (once), or the device is offline. */
    fun gate(): GateDecision = StreamGate.decide(network.isAllowed(false), network.isAllowed(true), wifiOnly(), mobileApproved)

    /** The answer "yes" to "Stream with mobile data?": streaming goes on with mobile data from now on. */
    fun approveMobile() { mobileApproved = true }

    /** The same rules as streaming for warming the next item: some network, and mobile data only when "Wi-Fi only" is off (a metered hotspot is mobile data for a warm-up). */
    fun preloadPermitted(): Boolean = PreloadPolicy.networkOk(network.isAllowed(false), network.isAllowed(true) && network.isUnmetered(), wifiOnly())

    /**
     * The address to play of a stream queue item; null (with the reason told) when it cannot play. Never streams a protected media.
     * [fresh]: the known address was refused, ask for a new one.
     */
    suspend fun resolve(item: QueueItem, fresh: Boolean = false): ResolvedStream? {
        val spec = item.stream ?: return null
        return try {
            resolver.resolve(spec, item.kind == MediaKind.AUDIO, fresh)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProtectedStreamException) {
            notify(StreamEvent.Info(StreamNotice.PROTECTED_MEDIA)); null
        } catch (e: Exception) {
            notify(StreamEvent.Info(StreamNotice.STREAM_FAILED, item.title)); null
        }
    }

    /** A streamed item started to play: remembered, unless it is a live stream or a chapter of a book (never kept by itself). */
    suspend fun noteStarted(item: QueueItem) {
        if (item.stream?.live == true || item.audiobook != null) return
        runCatching { keeper.noteStarted(item) }
    }

    /** A streamed item reached its end: counted, and kept by itself the second time within a week (the person is told). */
    suspend fun noteCompleted(item: QueueItem) {
        if (item.stream?.live == true || item.audiobook != null) return
        val url = item.stream?.url ?: return
        val kept = runCatching { keeper.noteCompleted(url, autoKeep()) }.getOrDefault(false)
        if (kept) notify(StreamEvent.Info(StreamNotice.STREAM_AUTO_KEPT, item.title))
    }

    /**
     * "Keep": queues the normal download of the streamed [item]. [onResult]: the caller shows its own confirmation (true when the title was queued or
     * is already kept, never on a failure; no message from here then).
     */
    suspend fun keep(item: QueueItem, onResult: ((Boolean) -> Unit)? = null) {
        if (item.stream?.live == true) return
        val url = item.stream?.url ?: return
        val started = runCatching { keeper.keep(url) }.getOrDefault(false)
        if (onResult != null) onResult(started || runCatching { keeper.isKept(url) }.getOrDefault(false))
        else notify(StreamEvent.Info(if (started) StreamNotice.STREAM_KEPT else StreamNotice.STREAM_KEPT_ALREADY, item.title))
    }
}

/** Where the player stopped in a file. A streamed address has no saved place (it is a stream, not a file). */
class PlaybackPositions(private val store: PlaybackPositionStore, private val now: () -> Long = System::currentTimeMillis) {
    /** Writes the place reached in [location]; a failure of the store is ignored (the next write tries again). */
    suspend fun persist(location: String, positionMs: Long, durationMs: Long) {
        if (location.isEmpty() || StreamLocations.isStream(location)) return
        runCatching { store.save(location, positionMs.coerceAtLeast(0), durationMs.coerceAtLeast(0), now()) }
    }
}

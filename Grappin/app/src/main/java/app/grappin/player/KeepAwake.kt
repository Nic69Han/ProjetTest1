package app.grappin.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/**
 * Keeping the screen on while a video is watched. Pure decision ([wantsAwake]), the pause delay ([holdFlow]) and a reference-counted holder of
 * the window flag ([ScreenAwake]) so that no exit path leaves the flag set. Audio, the book reader and the "audio when the screen is off" mode never hold it.
 */
object KeepAwake {
    /** After a pause the screen may sleep again once this time has passed (a short pause to answer a message does not dim it). */
    const val PAUSE_GRACE_MS = 60_000L

    data class Inputs(
        /** Settings > Player > "Keep the screen on during videos". */
        val enabled: Boolean,
        /** The current item is a video. */
        val isVideo: Boolean,
        /** The user wants it to play (play pressed, possibly still buffering). */
        val playWhenReady: Boolean,
        /** The queue played to its end. */
        val ended: Boolean,
        /** The video track is switched off ("audio when the screen is off"). */
        val audioMode: Boolean,
    )

    /** True while the video is really being watched: playing or buffering to play, with the picture on. */
    fun wantsAwake(i: Inputs): Boolean = i.enabled && i.isVideo && i.playWhenReady && !i.ended && !i.audioMode

    /**
     * The vertical feed holds the screen on while it is on screen and something plays (a video, a song with its lyrics, a photo with its music): it is a
     * page to look at, whatever the kind of the card. Same setting as the videos' ("Keep the screen on").
     */
    fun feedWants(enabled: Boolean, visible: Boolean, playWhenReady: Boolean, ended: Boolean = false): Boolean = enabled && visible && playWhenReady && !ended

    /** The book reader lets the screen sleep after this long without a touch or a page turn (a forgotten phone still sleeps). */
    const val READER_IDLE_MS = 10 * 60_000L

    /** The reader holds the screen while a book is shown on a visible reader, unless the setting is off or it reads aloud with the screen off. */
    fun readerWants(enabled: Boolean, bookShown: Boolean, readAloudScreenOff: Boolean = false): Boolean = enabled && bookShown && !readAloudScreenOff

    /** true at every [interactions] (touch, key, page turn), false after [idleMs] without one; the next interaction arms it again. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun idleFlow(interactions: Flow<Unit>, idleMs: Long = READER_IDLE_MS): Flow<Boolean> =
        interactions.transformLatest { emit(true); delay(idleMs); emit(false) }.distinctUntilChanged()

    /**
     * The flag to hold over time: set at once while [wanting], released [graceMs] after it stops (a pause, the end). A new "wanting" within
     * the delay keeps it. Never held when the setting is off (it is part of [wanting]).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun holdFlow(wanting: Flow<Boolean>, graceMs: Long = PAUSE_GRACE_MS): Flow<Boolean> =
        wanting.distinctUntilChanged().transformLatest { w ->
            if (w) emit(true) else { delay(graceMs); emit(false) }
        }.distinctUntilChanged()
}

/** Where the "keep the screen on" flag is set (the window of the activity). */
fun interface AwakeSink { fun set(on: Boolean) }

/**
 * Reference-counted holder: every video surface that wants the screen on takes a hold and gives it back (when it stops, leaves the composition,
 * the app stops). The flag is set with the first hold and cleared with the last one. Main thread.
 */
class ScreenAwake(private val sink: () -> AwakeSink?) {
    private var count = 0
    private var applied: AwakeSink? = null
    private var generation = 0

    val holds: Int get() = count

    /** Takes one hold; returns the function that gives it back (calling it twice gives back once). */
    fun acquire(): () -> Unit {
        count++
        if (count == 1) { applied = sink(); applied?.set(true) }
        var released = false
        val gen = generation
        return { if (!released) { released = true; if (gen == generation) release() } }
    }

    private fun release() {
        if (count > 0) count--
        if (count == 0) { applied?.set(false); applied = null }
    }

    /** The activity goes away or stops: every hold is dropped and the flag cleared. */
    fun releaseAll() { generation++; count = 0; applied?.set(false); applied = null }

    companion object {
        /** The one holder of the app (its sink is the main activity's window). */
        val app = ScreenAwake { current }
        @Volatile var current: AwakeSink? = null
    }
}

package app.grappin.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Video to audio when the screen is off": while a video plays and nobody can see it (screen off, device locked, app in the background
 * without a picture-in-picture window), the video track is switched off and playback goes on as sound only, from the same position.
 * This is the pure decision; [VideoAudioModeCoordinator] applies it to the player.
 */
object VideoAudioMode {
    /** What is known when the decision is made. */
    data class Inputs(
        /** Settings > Player > "Keep playing as audio when the screen is off". */
        val enabled: Boolean,
        /** The current item is a video (local or streamed). */
        val isVideo: Boolean,
        /** The user wants it to play (play pressed; a pause by the user clears it). */
        val playWhenReady: Boolean,
        /** The screen is on (interactive). */
        val screenOn: Boolean,
        /** The app's activity is started (on screen, or in its picture-in-picture window). */
        val appVisible: Boolean,
        /** The video lives in the picture-in-picture window. */
        val inPip: Boolean,
    )

    /** Nobody can look at the video: the screen is off, or the app is gone from the screen and its picture-in-picture window is not up. */
    fun videoHidden(i: Inputs): Boolean = !i.screenOn || (!i.appVisible && !i.inPip)

    /**
     * Whether the player should be in audio mode. [current] is the mode now: once in, it is kept as long as the video stays hidden
     * (a pause does not bring the picture back, it would only wake the decoder); entering needs a video that is meant to play.
     */
    fun decide(current: Boolean, i: Inputs): Boolean {
        val hold = i.enabled && i.isVideo && videoHidden(i)
        return if (current) hold else hold && i.playWhenReady
    }

    /**
     * The app left the screen (Activity.onStop): should a playing video pause? Never for a picture-in-picture window. With "keep playing
     * as audio on screen off" on, a locked screen does not pause it (it goes on as audio). Otherwise the older "keep playing audio in
     * background" setting decides, as before.
     */
    fun pauseOnLeave(backgroundVideoAudio: Boolean, audioOnScreenOff: Boolean, screenOn: Boolean, inPip: Boolean): Boolean {
        if (inPip) return false
        if (!screenOn && audioOnScreenOff) return false
        return !backgroundVideoAudio
    }

    /** How long the video must stay hidden before the switch: an activity re-created by a rotation is "gone" for an instant. */
    const val ENTER_DELAY_MS = 350L
}

/** Facts about the UI the player service cannot see by itself (the service lives in the same process as the activity). */
object VideoAudioSignals {
    private val _inPip = MutableStateFlow(false)
    /** The main activity is in its picture-in-picture window. */
    val inPip: StateFlow<Boolean> = _inPip.asStateFlow()
    fun setInPip(v: Boolean) { _inPip.value = v }

    private val _audioMode = MutableStateFlow(false)
    /** The video track is switched off (audio when the screen is off): the screen needs no keeping on. */
    val audioMode: StateFlow<Boolean> = _audioMode.asStateFlow()
    fun setAudioMode(v: Boolean) { _audioMode.value = v }
}

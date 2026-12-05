package app.grappin.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which on-screen video surface shows the picture now: the player page / picture-in-picture (a [main][Owner.main] owner) or the small one of a
 * mini-player. Only the holder attaches its view to the player, so one surface is attached at a time: a main owner always takes the slot (the
 * mini one is told to let go, its view detaches, then the page attaches), a mini owner only takes a free slot, and a surface that goes away gives
 * its slot back. Each surface on screen has its own [Owner]: two mini-players (one under a page, one over it) or two pages overlapping during a
 * change never let each other's release free a slot still in use. When the newest main owner goes, the previous main one still on screen gets the
 * slot back. The same slot decides who may hold the screen on, so two surfaces never hold it at once. Main thread.
 */
class VideoSurfaceSlots {
    /** One video surface on screen; compared by identity. */
    class Owner(val main: Boolean)

    private val mains = ArrayList<Owner>()
    private val _holder = MutableStateFlow<Owner?>(null)
    val holder: StateFlow<Owner?> = _holder.asStateFlow()

    /** Takes the slot; false (nothing changes) when [owner] is a mini surface and another one has it. */
    fun acquire(owner: Owner): Boolean {
        val now = _holder.value
        return when {
            owner.main -> { mains.remove(owner); mains.add(owner); _holder.value = owner; true }
            now === owner -> true
            now == null -> { _holder.value = owner; true }
            else -> false
        }
    }

    /** Gives the slot back (to the previous main surface still on screen, if any); a surface that does not hold it changes nothing else. */
    fun release(owner: Owner) {
        if (owner.main) mains.remove(owner)
        if (_holder.value === owner) _holder.value = mains.lastOrNull()
    }

    /** [owner] is the surface attached to the player right now (the only one allowed to keep the screen on). */
    fun holds(owner: Owner): Boolean = _holder.value === owner

    companion object {
        /** The one slot of the app. */
        val app = VideoSurfaceSlots()
    }
}

/** What the leading picture of the mini-player is: the cover, a still of the video, or the video itself. */
object MiniThumb {
    enum class Kind { COVER, VIDEO_STILL, VIDEO_LIVE }

    data class Inputs(
        /** The current item has a video track. */
        val isVideo: Boolean,
        /** A live station (audio): never a video surface. */
        val live: Boolean,
        /** Weak phone (LOW tier): a still, not a second decoder surface. */
        val lowTier: Boolean,
        /** "Audio when the screen is off": the video track is switched off. */
        val audioMode: Boolean,
        /** The item is still being prepared, or has ended. */
        val preparingOrEnded: Boolean,
        /** The picture-in-picture window shows the video. */
        val inPip: Boolean,
        /** The mini surface may take the slot (no other surface holds it). */
        val slotFree: Boolean,
        /** This mini-player is visible (not covered by a page that shows its own mini-player). */
        val visible: Boolean = true,
    )

    fun kind(i: Inputs): Kind = when {
        !i.isVideo || i.live -> Kind.COVER
        !i.visible || i.lowTier || i.audioMode || i.preparingOrEnded || i.inPip || !i.slotFree -> Kind.VIDEO_STILL
        else -> Kind.VIDEO_LIVE
    }

    /** The video badge shows on every video item, playing or not. */
    fun badge(i: Inputs): Boolean = i.isVideo && !i.live

    /** The cover stays over the live surface until its first frame is drawn on it (no black flash, nor a black still when paused). */
    fun coverOverSurface(firstFrameDrawn: Boolean): Boolean = !firstFrameDrawn
}

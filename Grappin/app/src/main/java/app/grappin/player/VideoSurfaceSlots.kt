package app.grappin.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which on-screen video surface shows the picture now. There are three kinds of owner, by priority: a page (the full player, picture-in-picture or the feed, which ranks with the pages),
 * the open row of a list (the one inline surface), then a mini-player. Only the holder attaches its view to the player, so one surface is attached
 * at a time: a page always takes the slot (the others are told to let go, their view detaches, then the page attaches), the inline surface takes it
 * from a mini-player but never from a page (it waits, and gets it back when the last page goes), a mini owner only takes a free slot, and a surface
 * that goes away gives its slot back. Each surface on screen has its own [Owner]: two mini-players (one under a page, one over it) or two pages
 * overlapping during a change never let each other's release free a slot still in use. When the newest page goes, the previous page still on screen
 * gets the slot back, else the inline surface, else the mini-player asks again. The same slot decides who may hold the screen on, so two surfaces
 * never hold it at once. Main thread.
 */
class VideoSurfaceSlots {
    /** [FEED] is the vertical feed: a full-screen page of its own, so it ranks with the pages (see [Owner.page]). */
    enum class Kind { PAGE, FEED, INLINE, MINI }

    /** One video surface on screen; compared by identity. */
    class Owner(val kind: Kind) {
        constructor(main: Boolean) : this(if (main) Kind.PAGE else Kind.MINI)

        /** A page (full player, picture-in-picture). */
        val main: Boolean get() = kind == Kind.PAGE

        /** Takes the slot like a page: the full player, the picture-in-picture window and the feed. */
        val page: Boolean get() = kind == Kind.PAGE || kind == Kind.FEED

        /** The open row of a list. */
        val inline: Boolean get() = kind == Kind.INLINE

        companion object { fun inline() = Owner(Kind.INLINE); fun feed() = Owner(Kind.FEED) }
    }

    private val mains = ArrayList<Owner>()
    private var inlineOwner: Owner? = null
    private val _holder = MutableStateFlow<Owner?>(null)
    val holder: StateFlow<Owner?> = _holder.asStateFlow()

    /** Takes the slot; false (nothing changes, but an inline surface keeps waiting for it) when a surface of a higher priority has it. */
    fun acquire(owner: Owner): Boolean {
        val now = _holder.value
        return when (owner.kind) {
            Kind.PAGE, Kind.FEED -> { mains.remove(owner); mains.add(owner); _holder.value = owner; true }
            Kind.INLINE -> {
                // Only one inline surface exists: a new one replaces the old one (the old one is going away).
                inlineOwner = owner
                if (mains.isEmpty()) { _holder.value = owner; true } else false
            }
            Kind.MINI -> when {
                now === owner -> true
                now == null -> { _holder.value = owner; true }
                else -> false
            }
        }
    }

    /** Gives the slot back (to the previous page still on screen, else the inline surface, if any); a surface that does not hold it changes nothing else. */
    fun release(owner: Owner) {
        if (owner.page) mains.remove(owner)
        if (inlineOwner === owner) inlineOwner = null
        if (_holder.value === owner) _holder.value = mains.lastOrNull() ?: inlineOwner
        else if (owner.page && _holder.value == null) _holder.value = mains.lastOrNull() ?: inlineOwner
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

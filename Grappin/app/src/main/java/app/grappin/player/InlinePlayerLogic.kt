package app.grappin.player

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged

/** What the open row of a list shows for the current item. */
enum class InlineKind {
    /** A picture 16:9 at the full width of the row. */
    VIDEO,
    /** A large square cover, a bar and the transport buttons. */
    MUSIC,
    /** An audiobook chapter or a live radio: the row stays as it is. */
    NONE,
}

/** What the open row of a list is made of, and the states of its picture. Pure, unit-tested. */
object InlinePlayer {
    /** The open row is for videos and songs / episodes; a book chapter and a radio (live audio) keep today's behaviour. */
    fun kindOf(isVideo: Boolean, live: Boolean, audiobook: Boolean): InlineKind = when {
        audiobook -> InlineKind.NONE
        isVideo -> InlineKind.VIDEO
        live -> InlineKind.NONE
        else -> InlineKind.MUSIC
    }

    enum class Frame {
        /** The live video surface. */
        LIVE_VIDEO,
        /** A still image and a ▶ (weak phone), or the cover of a song. */
        STILL,
    }

    /** A weak phone never gets a second decoder surface nor a height animation: a still and a ▶. */
    fun frame(kind: InlineKind, lowTier: Boolean, audioMode: Boolean, inPip: Boolean): Frame = when {
        kind != InlineKind.VIDEO -> Frame.STILL
        lowTier || audioMode || inPip -> Frame.STILL
        else -> Frame.LIVE_VIDEO
    }

    /** The height of the row eases open on a phone that is not weak, unless the system's animations are off. */
    fun animates(lowTier: Boolean, animationsOn: Boolean): Boolean = !lowTier && animationsOn

    enum class Overlay { NONE, BUFFERING, ERROR }

    /**
     * What covers the picture: the failure (with "Retry") wins, then a spinner while the item is being found or fills its buffer.
     * [waiting]: tapped, and the player does not have the item yet.
     */
    fun overlay(failed: Boolean, waiting: Boolean, buffering: Boolean, playWhenReady: Boolean, playing: Boolean): Overlay = when {
        failed -> Overlay.ERROR
        waiting -> Overlay.BUFFERING
        buffering && playWhenReady && !playing -> Overlay.BUFFERING
        else -> Overlay.NONE
    }

    /** True when the row shows the "Live" badge and no progress bar. */
    fun showsProgress(live: Boolean, durationMs: Long): Boolean = !live && durationMs > 0

    /** The cover of a song is 60 % of the width of the row, never more than [maxDp] (a tablet). */
    const val COVER_FRACTION = 0.6f
    const val COVER_MAX_DP = 280
}

/** The tap on a ▶ (or on a row): does it open the row? Pure; the tap itself keeps its meaning (see ExplorerTap). */
object InlineTap {
    /** A tap that starts the item, or resumes it, opens its row; a tap that pauses it, or that waits for the sound, does not. */
    fun opens(starts: Boolean, resumes: Boolean): Boolean = starts || resumes
}

/**
 * The row that is open in the lists of the app (one at a time, app-wide) and what happens to it. [open] is the identity of the row (the screen's
 * name and the row's key); the other fields say how the player and the person acted since the opening.
 */
data class OpenRowState(
    val open: String? = null,
    /** Tapped, and the player does not have this item yet: whatever else plays meanwhile does not close the row. */
    val awaiting: Boolean = false,
    /** The ⏮ / ⏭ of the open row was pressed: the row of the list that becomes the current item takes the opening. */
    val following: Boolean = false,
    /** The player failed on this item: the row stays open with "Retry". */
    val failed: Boolean = false,
    /** The item of the open row is the current item of the player. */
    val current: Boolean = false,
)

/**
 * The rules of the open row, one transition per event. The open row is the row whose item is the current item of the player, opened by a tap on
 * its ▶. Only one is open: opening another one replaces it. The row closes when: the person closes it, playback stops, the current item changes
 * by any other means than the ⏮ / ⏭ of the open row (a queue moving on, another app), the item cannot be played for good (a chapter, a radio),
 * or the screen is left. ⏮ / ⏭ on the open row move the opening to the next row of the same list (when there is one).
 */
object OpenRows {
    /** How long a tapped item may wait for the player (or the next row after a ⏮ / ⏭) before the row gives up. */
    const val AWAIT_MS = 20_000L

    /** The ▶ of [key] was tapped. */
    fun tapped(key: String): OpenRowState = OpenRowState(open = key, awaiting = true)

    fun collapsed(): OpenRowState = OpenRowState()

    /** ⏮ / ⏭ of the open row. */
    fun skipped(s: OpenRowState): OpenRowState = if (s.open == null) s else s.copy(following = true)

    /** The player failed while this row waits for its item or shows it. */
    fun failed(s: OpenRowState): OpenRowState = if (s.open == null) s else s.copy(failed = true)

    /** "Retry" on the failed row: waits for the item again (unless it is still the current item, which is simply loaded again). */
    fun retried(s: OpenRowState): OpenRowState = if (s.open == null) s else s.copy(failed = false, awaiting = !s.current)

    /**
     * A failure of the player belongs to the open row only when the row's item is the current one, or was at the previous look (the player
     * skips a broken item at once): a failure of whatever played before the tapped item arrives never shows "Cannot play" on the row.
     */
    fun failureIsMine(failures: Int, base: Int, current: Boolean, wasCurrent: Boolean): Boolean = failures > base && (current || wasCurrent)

    /** While the row's item is not the current one, the count of failures it compares with follows the player's. */
    fun failureBase(failures: Int, base: Int, current: Boolean, wasCurrent: Boolean): Int = if (!current && !wasCurrent) failures else base

    /** The screen [scope] of the row [id] ("scope|key"). */
    fun scopeOf(id: String): String = id.substringBefore('|')

    /** The item of the row [key] is the current item of the player ([expandable]: it is a video or a song, not a chapter or a radio). */
    fun rowCurrent(s: OpenRowState, key: String, expandable: Boolean): OpenRowState = when {
        s.open == null -> s
        key == s.open -> if (expandable) s.copy(awaiting = false, following = false, current = true) else collapsed()
        // Only a row of the same list takes the opening after a ⏮ / ⏭ (another list on screen with the same item does not).
        s.following && expandable && scopeOf(key) == scopeOf(s.open) -> OpenRowState(open = key, current = true)
        else -> s
    }

    /** The item of the row [key] is no longer the current item (or nothing plays any more). */
    fun rowNotCurrent(s: OpenRowState, key: String): OpenRowState {
        if (s.open != key) return s
        return if (s.awaiting || s.following || s.failed) s.copy(current = false) else collapsed()
    }

    /** Nothing was found for the tapped item (or for the next row after a ⏮ / ⏭) in time: the row closes, unless it shows a failure. */
    fun expired(s: OpenRowState): OpenRowState = when {
        s.open != null && !s.current && !s.failed && (s.awaiting || s.following) -> collapsed()
        // A ⏮ that restarted the same item: the "following" of the row ends, a later move of the queue does not carry the opening.
        s.current && s.following -> s.copy(following = false)
        else -> s
    }

    /** The screen [scope] is left: its open row closes (a row of another screen stays). */
    fun left(s: OpenRowState, scope: String): OpenRowState = if (s.open != null && scopeOf(s.open) == scope) collapsed() else s

    /** The row of [scope] is open (any key of that screen). */
    fun isOpen(s: OpenRowState, key: String): Boolean = s.open == key
}

/**
 * The mini-player hides while the open row is on screen and appears when it leaves. [rowVisible] is the raw "the open row is on screen" signal of
 * the list; it is held for [HOLD_MS] before the mini-player reacts, so a row grazing the edge of the screen (or a fast scroll) never makes it blink.
 */
object InlineMiniRule {
    const val HOLD_MS = 150L

    /**
     * True when the row shows enough of itself inside the part of the screen the list can use: about half of it, with a margin either way
     * ([wasVisible]: it becomes visible past [ENTER] and stays so down to [LEAVE]), so a row resting on the threshold never makes the
     * mini-player come and go.
     */
    fun rowVisible(top: Float, bottom: Float, viewTop: Float, viewBottom: Float, wasVisible: Boolean = false): Boolean {
        val h = bottom - top
        if (h <= 0f) return false
        val inside = (minOf(bottom, viewBottom) - maxOf(top, viewTop)).coerceAtLeast(0f)
        return inside / h >= if (wasVisible) LEAVE else ENTER
    }

    /** The mini-player is hidden when the open row is visible. */
    fun hidesMini(openRowVisible: Boolean): Boolean = openRowVisible

    @OptIn(FlowPreview::class)
    fun hideFlow(rowVisible: Flow<Boolean>, holdMs: Long = HOLD_MS): Flow<Boolean> =
        rowVisible.distinctUntilChanged().debounce(holdMs).distinctUntilChanged()

    const val ENTER = 0.6f
    const val LEAVE = 0.4f
}

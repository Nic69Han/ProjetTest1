package app.grappin.library

/**
 * The multi-selection of the library (long press on a cover): which items are ticked, by their stable id (the file's location).
 * Immutable, so it can be kept by rememberSaveable ([LibrarySelection.encode] / [LibrarySelection.decode]) and compared in tests.
 */
data class SelectionState(
    val ids: Set<String> = emptySet(),
    /** The mode is on: taps tick items instead of opening them. */
    val active: Boolean = false,
) {
    val count: Int get() = ids.size
    operator fun contains(id: String): Boolean = id in ids
}

/** How much of a group (an album, an artist, a series) is ticked. */
enum class GroupMark { NONE, SOME, ALL }

/** The rules of the selection mode. Pure, unit-tested. */
object LibrarySelection {
    val EMPTY = SelectionState()

    /**
     * A long press on an item (or on a group's cover: [group] is then every id of the group). Outside the mode it enters it with the
     * group ticked; inside it works like a tap.
     */
    fun longPress(s: SelectionState, group: Collection<String>): SelectionState =
        if (group.isEmpty()) s else if (!s.active) SelectionState(LinkedHashSet(group), active = true) else toggle(s, group)

    /**
     * A tap in the mode: a group fully ticked is unticked, otherwise it is ticked entirely. The mode ends when nothing is left ticked
     * (nothing to act on).
     */
    fun toggle(s: SelectionState, group: Collection<String>): SelectionState {
        if (group.isEmpty() || !s.active) return s
        val next = LinkedHashSet(s.ids)
        if (group.all { it in s.ids }) next.removeAll(group.toSet()) else next.addAll(group)
        return if (next.isEmpty()) EMPTY else SelectionState(next, active = true)
    }

    /** "Tout": ticks every visible id; when they are all ticked already it unticks them (the second tap undoes the first). */
    fun selectAll(s: SelectionState, visible: Collection<String>): SelectionState {
        if (visible.isEmpty()) return s
        val next = LinkedHashSet(s.ids)
        if (visible.all { it in s.ids }) next.removeAll(visible.toSet()) else next.addAll(visible)
        return if (next.isEmpty()) EMPTY else SelectionState(next, active = true)
    }

    fun mark(s: SelectionState, group: Collection<String>): GroupMark {
        if (group.isEmpty() || !s.active) return GroupMark.NONE
        val n = group.count { it in s.ids }
        return when (n) { 0 -> GroupMark.NONE; group.size -> GroupMark.ALL; else -> GroupMark.SOME }
    }

    /** The ids that are no longer in the library (deleted, hidden) leave the selection; the mode ends when none is left. */
    fun prune(s: SelectionState, existing: Set<String>): SelectionState {
        if (!s.active) return s
        val keep = s.ids.filterTo(LinkedHashSet()) { it in existing }
        return when {
            keep.size == s.ids.size -> s
            keep.isEmpty() -> EMPTY
            else -> SelectionState(keep, active = true)
        }
    }

    /**
     * The most ids the saved state carries: Android sends it through a Binder transaction (about 1 MB for everything), and "Tout" on a big
     * photo library would go far beyond. A bigger selection is kept in memory only (see [fitsSavedState]).
     */
    const val MAX_SAVED_IDS = 400

    fun fitsSavedState(s: SelectionState): Boolean = s.ids.size <= MAX_SAVED_IDS

    /** The saveable form: a flag then the ids. */
    fun encode(s: SelectionState): ArrayList<String> = ArrayList<String>(s.ids.size + 1).apply { add(if (s.active) "1" else "0"); addAll(s.ids) }

    fun decode(raw: List<String>?): SelectionState {
        if (raw.isNullOrEmpty()) return EMPTY
        val ids = raw.drop(1).toCollection(LinkedHashSet())
        return if (raw[0] == "1" && ids.isNotEmpty()) SelectionState(ids, active = true) else EMPTY
    }
}

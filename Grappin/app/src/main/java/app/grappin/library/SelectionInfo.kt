package app.grappin.library

import app.grappin.phone.Origin

/** What the bars of the selection mode need to know about the ticked items: how many, how big, who can be shared or put in a playlist. */
data class SelectionInfo(
    val count: Int = 0,
    /** Files saved by Grappin / files of the phone among the ticked ones. */
    val grappin: Int = 0,
    val phone: Int = 0,
    /** Total of the sizes that are known. */
    val bytes: Long = 0,
    val shareable: List<LibraryEntry> = emptyList(),
    /** Sounds and videos: what "Playlist" can take. */
    val playlistable: List<String> = emptyList(),
    /** The one ticked file, when exactly one is ticked and the library knows it. */
    val single: LibraryEntry? = null,
) {
    companion object { val EMPTY = SelectionInfo() }
}

/** The totals of a selection, worked out off the main thread by the screen. Pure, unit-tested. */
object SelectionTotals {
    fun of(ids: Collection<String>, byLocation: Map<String, LibraryEntry>): SelectionInfo {
        val found = ids.mapNotNull { byLocation[it] }
        return SelectionInfo(
            count = ids.size,
            grappin = found.count { it.origin == Origin.GRAPPIN },
            phone = found.count { it.origin == Origin.PHONE },
            bytes = found.sumOf { it.sizeBytes.coerceAtLeast(0) },
            shareable = found.filter { it.location.isNotBlank() },
            playlistable = found.filter { it.isPlayable }.map { it.location },
            single = if (ids.size == 1) found.singleOrNull() else null,
        )
    }
}

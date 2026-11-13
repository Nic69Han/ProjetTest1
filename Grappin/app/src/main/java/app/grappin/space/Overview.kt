package app.grappin.space

import app.grappin.engine.FileCategory

/** The four kinds of the "Grappin uses" list. */
enum class SpaceType { VIDEO, AUDIO, ARCHIVE, OTHER }

/** What the phone gauge shows. [grappinBytes] is the sum of the finished files still on the phone, from the sizes in the database (no disk walk). */
data class SpaceOverview(val totalBytes: Long, val freeBytes: Long, val grappinBytes: Long, val byType: Map<SpaceType, Long>) {
    /** What the other apps and the system use: what is neither free nor Grappin's. */
    val othersBytes: Long get() = if (totalBytes <= 0) 0L else (totalBytes - freeBytes - grappinBytes).coerceAtLeast(0L)
    /** Shares of the gauge (0..1) of Grappin and the others, never more than 1 together. */
    val grappinFraction: Float get() = fraction(grappinBytes)
    val othersFraction: Float get() = fraction(othersBytes).coerceAtMost(1f - grappinFraction)

    private fun fraction(v: Long): Float = if (totalBytes <= 0) 0f else (v.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
}

object SpaceOverviews {
    fun typeOf(c: FileCategory): SpaceType = when (c) {
        FileCategory.VIDEO -> SpaceType.VIDEO
        FileCategory.AUDIO -> SpaceType.AUDIO
        FileCategory.ARCHIVE -> SpaceType.ARCHIVE
        else -> SpaceType.OTHER
    }

    fun of(files: List<SpaceFile>, totalBytes: Long, freeBytes: Long): SpaceOverview {
        val byType = SpaceType.entries.associateWith { t -> files.filter { typeOf(it.category) == t }.sumOf { it.sizeBytes.coerceAtLeast(0) } }
        return SpaceOverview(totalBytes, freeBytes, byType.values.sum(), byType)
    }
}

/** What the Space page draws: the gauge, the suggestions and the two settings it edits. */
data class SpaceUiState(val overview: SpaceOverview, val suggestions: SpaceSuggestions, val keepFreeGb: Int, val autoFree: Boolean)

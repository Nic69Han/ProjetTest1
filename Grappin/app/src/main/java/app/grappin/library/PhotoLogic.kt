package app.grappin.library

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A stretch of time in the photo grid: the current week, then one block per month. */
sealed interface PhotoPeriod {
    data object ThisWeek : PhotoPeriod
    data class Month(val year: Int, val month: Int) : PhotoPeriod
}

data class PhotoSection(val period: PhotoPeriod, val photos: List<LibraryEntry>)

/** An album: the photos of one source folder. */
data class PhotoAlbum(val name: String, val photos: List<LibraryEntry>) { val cover: LibraryEntry get() = photos.first() }

/** Albums and periods of the Photos page. Pure, unit-tested. */
object PhotoLogic {
    const val DEFAULT_ALBUM = "Grappin"

    /** One album per source folder, the biggest first, then by name; the photos of an album are newest first. */
    fun albums(photos: List<LibraryEntry>): List<PhotoAlbum> =
        photos.groupBy { it.folder.ifBlank { DEFAULT_ALBUM } }
            .map { (name, list) -> PhotoAlbum(name, list.sortedByDescending { it.addedAt }) }
            .sortedWith(compareByDescending<PhotoAlbum> { it.photos.size }.thenBy { it.name.lowercase() })

    /** Newest first: this week (the last seven days), then the months. */
    fun sections(photos: List<LibraryEntry>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<PhotoSection> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val weekStart = today.minusDays(6)
        val buckets = LinkedHashMap<PhotoPeriod, MutableList<LibraryEntry>>()
        for (p in photos.sortedByDescending { it.addedAt }) {
            val day: LocalDate = Instant.ofEpochMilli(p.addedAt).atZone(zone).toLocalDate()
            val period: PhotoPeriod = if (!day.isBefore(weekStart)) PhotoPeriod.ThisWeek else PhotoPeriod.Month(day.year, day.monthValue)
            buckets.getOrPut(period) { mutableListOf() }.add(p)
        }
        return buckets.map { (k, v) -> PhotoSection(k, v) }
    }
}

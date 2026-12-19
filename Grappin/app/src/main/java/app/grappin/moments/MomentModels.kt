package app.grappin.moments

import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.phone.Origin

/** A photo or a clip that can go into a film. Plain data: everything the selection needs, nothing that is read from the file. */
data class MomentItem(
    /** content:// URI or absolute path of the file (the identity used everywhere in the library). */
    val location: String,
    val name: String,
    val video: Boolean,
    /** When it was taken (the phone's own date) or, for a file Grappin saved, when it arrived: epoch millis. */
    val takenAt: Long,
    /** Short side in pixels, 0 when unknown. */
    val shortSide: Int,
    val sizeBytes: Long,
    /** Length of a clip, 0 for a photo (or when unknown). */
    val durationMs: Long,
    val origin: Origin,
    /** The folder / group the file sits in ("Camera", "Screenshots"...). */
    val folder: String,
) {
    val photo: Boolean get() = !video
}

/** Why a set of photos and clips is offered as a film. */
enum class MomentKind {
    /** About a year ago today: the one that comes first. */
    YEAR_AGO,
    /** Three to seven days in a row with plenty of photos. */
    TRIP,
    /** Two or three days in a row that include a Saturday or a Sunday. */
    WEEKEND,
    /** One day with a good number of photos and clips. */
    DAY,
}

/** A suggested film: the photos and clips of one day, one weekend or one trip. [startDay] / [endDay] are local ISO dates (yyyy-MM-dd). */
data class Moment(
    val kind: MomentKind,
    val startDay: String,
    val endDay: String,
    val startMs: Long,
    val endMs: Long,
    /** Oldest first. */
    val items: List<MomentItem>,
) {
    /** Stable while the same days are covered, whatever is added to them: used to remember a created film or a dismissed suggestion. */
    val id: String get() = "$startDay..$endDay"
    val photoCount: Int get() = items.count { it.photo }
    val videoCount: Int get() = items.count { it.video }
    val dayCount: Int get() = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse(startDay), java.time.LocalDate.parse(endDay)).toInt() + 1
}

/** What the library holds that can go into a film. Pure, unit-tested. */
object MomentSources {
    /** A clip needs to be at least this long to give a clip segment. */
    const val MIN_CLIP_MS = 3_000L

    /**
     * The library entries that count as personal photos and clips: photos (Grappin's or the phone's, whatever the Sources settings let in) and
     * the videos of the phone. A video downloaded from the web is not a memory, and a film of Moments is not material for another film.
     * Screenshots, stickers and files with no date are left out.
     */
    fun items(entries: List<LibraryEntry>): List<MomentItem> = entries.mapNotNull(::itemOf)

    fun itemOf(e: LibraryEntry): MomentItem? {
        val video = when (e.type) { LibraryType.VIDEOS -> true; LibraryType.PHOTOS -> false; else -> return null }
        if (e.addedAt <= 0) return null
        if (video && e.origin != Origin.PHONE) return null
        if (e.folder == MomentsFolder.NAME) return null
        if (app.grappin.phone.PhoneRules.isScreenshot(e.folder, e.fileName) || app.grappin.phone.PhoneRules.isSticker(e.folder, e.fileName)) return null
        if (e.fileName.startsWith(".")) return null
        return MomentItem(e.location, e.fileName, video, e.addedAt, e.height, e.sizeBytes, e.durationMs, e.origin, e.folder)
    }
}

/** Where the films are kept: Download/Grappin/Moments (a type folder of the layout, see DownloadLayout). */
object MomentsFolder {
    const val NAME = app.grappin.engine.LayoutFolders.MOMENTS
    const val MIME = "video/mp4"

    /** A film of Moments, as the library lists it: a video of Grappin in the Moments group. */
    fun isFilm(e: LibraryEntry): Boolean = e.type == LibraryType.VIDEOS && e.origin == Origin.GRAPPIN && e.folder == NAME
}

package app.grappin.phone

/** Where a library file comes from: saved by Grappin (Download/Grappin) or already on the phone (found through MediaStore). */
enum class Origin { GRAPPIN, PHONE }

/** The "Tout / Grappin / Téléphone" chips of the library pages. */
enum class OriginFilter {
    ALL, GRAPPIN, PHONE;

    fun matches(origin: Origin): Boolean = when (this) {
        ALL -> true
        GRAPPIN -> origin == Origin.GRAPPIN
        PHONE -> origin == Origin.PHONE
    }
}

/** The three kinds of files the phone scan can add. */
enum class PhoneKind { AUDIO, VIDEO, IMAGE }

/**
 * Settings > Bibliothèque > Sources: which kinds of media of the whole phone join the library, the thresholds that keep out the noise
 * (ringtones, thumbnails...) and the folders the person included or excluded by hand. The defaults are the ones of the product spec:
 * music and videos on, photos off.
 */
data class PhoneSources(
    val music: Boolean = true,
    val videos: Boolean = true,
    val photos: Boolean = false,
    val minMusicSeconds: Int = 60,
    val minMusicKb: Int = 500,
    val minVideoSeconds: Int = 10,
    val minPhotoKb: Int = 50,
    val minPhotoPx: Int = 400,
    /** Screen recordings are kept out of the videos unless this is on. */
    val screenRecordings: Boolean = false,
    /** Screenshots are kept out of the photos unless this is on. */
    val screenshots: Boolean = false,
    /** Folder key (see [PhoneRules.folderKey]) -> true: included by hand, false: excluded by hand. A folder that is not here follows the default rules. */
    val folders: Map<String, Boolean> = emptyMap(),
    /** Files of the phone the person took out of Grappin by hand ("Retirer de Grappin seulement"): their MediaStore addresses. The files themselves are untouched. */
    val hidden: Set<String> = emptySet(),
) {
    val any: Boolean get() = music || videos || photos

    fun enabled(kind: PhoneKind): Boolean = when (kind) { PhoneKind.AUDIO -> music; PhoneKind.VIDEO -> videos; PhoneKind.IMAGE -> photos }

    /** The same settings with every threshold and option back to its default; the sources switches and the folder choices stay. */
    fun withDefaultFilters(): PhoneSources {
        val d = PhoneSources()
        return copy(
            minMusicSeconds = d.minMusicSeconds, minMusicKb = d.minMusicKb, minVideoSeconds = d.minVideoSeconds, minPhotoKb = d.minPhotoKb,
            minPhotoPx = d.minPhotoPx, screenRecordings = d.screenRecordings, screenshots = d.screenshots,
        )
    }

    /** Values that are in range (what is stored can come from an older or damaged file). */
    fun sanitized(): PhoneSources = copy(
        minMusicSeconds = minMusicSeconds.coerceIn(0, 3600), minMusicKb = minMusicKb.coerceIn(0, 100_000),
        minVideoSeconds = minVideoSeconds.coerceIn(0, 3600), minPhotoKb = minPhotoKb.coerceIn(0, 100_000), minPhotoPx = minPhotoPx.coerceIn(0, 10_000),
    )

    /**
     * These files of the phone leave the library (the files stay where they are). The list never drops a file hidden earlier (it would
     * come back without a word): once [MAX_HIDDEN] is reached, the new ones are not added (see [hiddenFits]).
     */
    fun withHidden(locations: Collection<String>): PhoneSources = copy(hidden = hidden + hiddenFits(locations))

    /** Of [locations], the ones [withHidden] takes: already hidden, or new ones while there is room in the list. */
    fun hiddenFits(locations: Collection<String>): List<String> {
        val clean = locations.filter { it.isNotBlank() }.distinct()
        val room = (MAX_HIDDEN - hidden.size).coerceAtLeast(0)
        val (already, fresh) = clean.partition { it in hidden }
        return already + fresh.take(room)
    }

    /** Every hidden file is back in the library (when it still passes the filters). */
    fun withoutHidden(): PhoneSources = copy(hidden = emptySet())

    /** The folder with its choice set; [included] null puts it back on the default rules. */
    fun withFolder(key: String, included: Boolean?): PhoneSources =
        copy(folders = if (included == null) folders - key else folders + (key to included))

    companion object {
        /** The list of hidden files is bounded so that a settings file never grows for ever. */
        const val MAX_HIDDEN = 5000
        val MUSIC_SECONDS = listOf(0, 30, 60, 120, 180)
        val MUSIC_KB = listOf(0, 200, 500, 1000, 2000)
        val VIDEO_SECONDS = listOf(0, 5, 10, 30, 60)
        val PHOTO_KB = listOf(0, 20, 50, 100, 200)
        val PHOTO_PX = listOf(0, 200, 400, 800, 1200)

        /** "+Name" / "-Name" per folder: the storage form of [folders] (a string set of the settings file). */
        fun encodeFolders(m: Map<String, Boolean>): Set<String> = m.mapTo(LinkedHashSet()) { (k, v) -> (if (v) "+" else "-") + k }

        fun decodeFolders(s: Collection<String>?): Map<String, Boolean> {
            val out = LinkedHashMap<String, Boolean>()
            for (e in s.orEmpty()) {
                if (e.length < 2) continue
                when (e[0]) { '+' -> out[e.substring(1)] = true; '-' -> out[e.substring(1)] = false }
            }
            return out
        }
    }
}

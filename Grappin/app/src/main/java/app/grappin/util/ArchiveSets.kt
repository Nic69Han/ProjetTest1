package app.grappin.util

enum class ArchiveFormat { ZIP, SEVEN_Z, RAR }

/** Where a file sits inside an archive volume set. [index] orders the volumes (lowest = first volume). */
data class ArchivePart(val format: ArchiveFormat, val base: String, val index: Int, val multipart: Boolean) {
    /** Sets are keyed by format and lower-cased base name. */
    val key: String get() = "${format.name}|${base.lowercase()}"
}

/** A download taking part in set detection. */
data class SetMember(val id: Long, val name: String, val completed: Boolean)

data class ArchiveSet(val format: ArchiveFormat, val base: String, val parts: List<Pair<SetMember, ArchivePart>>) {
    val first: SetMember get() = parts.first().first
    val multipart: Boolean get() = parts.size > 1 || parts.first().second.multipart
}

enum class SetState { READY, WAITING, MISSING_PARTS }

object ArchiveSets {
    private val RAR_PART = Regex("""^(.+)\.part0*(\d+)\.rar$""", RegexOption.IGNORE_CASE)
    private val RAR_OLD = Regex("""^(.+)\.r(\d{2,3})$""", RegexOption.IGNORE_CASE)
    private val RAR = Regex("""^(.+)\.rar$""", RegexOption.IGNORE_CASE)
    private val SEVENZ_VOL = Regex("""^(.+)\.7z\.(\d{3})$""", RegexOption.IGNORE_CASE)
    private val SEVENZ = Regex("""^(.+)\.7z$""", RegexOption.IGNORE_CASE)
    private val ZIP_VOL = Regex("""^(.+)\.zip\.(\d{3})$""", RegexOption.IGNORE_CASE)
    private val ZIP = Regex("""^(.+)\.zip$""", RegexOption.IGNORE_CASE)

    /** Classifies a file name, or returns null when it is not an archive (or a volume of one). */
    fun parse(name: String): ArchivePart? {
        RAR_PART.find(name)?.let { return ArchivePart(ArchiveFormat.RAR, it.groupValues[1], it.groupValues[2].toInt(), true) }
        RAR_OLD.find(name)?.let { return ArchivePart(ArchiveFormat.RAR, it.groupValues[1], it.groupValues[2].toInt() + 1, true) }
        RAR.find(name)?.let { return ArchivePart(ArchiveFormat.RAR, it.groupValues[1], 0, false) }
        SEVENZ_VOL.find(name)?.let { return ArchivePart(ArchiveFormat.SEVEN_Z, it.groupValues[1], it.groupValues[2].toInt(), true) }
        SEVENZ.find(name)?.let { return ArchivePart(ArchiveFormat.SEVEN_Z, it.groupValues[1], 0, false) }
        ZIP_VOL.find(name)?.let { return ArchivePart(ArchiveFormat.ZIP, it.groupValues[1], it.groupValues[2].toInt(), true) }
        ZIP.find(name)?.let { return ArchivePart(ArchiveFormat.ZIP, it.groupValues[1], 0, false) }
        return null
    }

    fun isArchive(name: String) = parse(name) != null

    /** Groups archive files by volume set; each set's parts are sorted by volume index. */
    fun group(members: List<SetMember>): List<ArchiveSet> =
        members.mapNotNull { m -> parse(m.name)?.let { m to it } }
            .groupBy { it.second.key }
            .values
            .map { list ->
                val sorted = list.sortedBy { it.second.index }
                ArchiveSet(sorted.first().second.format, sorted.first().second.base, sorted)
            }

    /**
     * READY when every volume is completed and the numbering is contiguous from the first volume;
     * WAITING while a volume is still being downloaded; MISSING_PARTS when a volume number is absent.
     */
    fun state(set: ArchiveSet): SetState {
        val idx = set.parts.map { it.second.index }
        val firstExpected = when {
            // name.rar + name.r00 ... : volumes 0 (rar), 1 (r00), 2 ...; name.part1.rar ...: 1, 2, ...; name.7z.001: 1, 2, ...
            set.parts.any { it.second.multipart } && set.format == ArchiveFormat.RAR && idx.min() == 0 -> 0
            set.parts.any { it.second.multipart } -> 1
            else -> idx.min()
        }
        val contiguous = idx.sorted() == (firstExpected until firstExpected + idx.size).toList() && idx.distinct().size == idx.size
        if (set.parts.any { it.second.multipart } && !contiguous) {
            return if (set.parts.any { !it.first.completed }) SetState.WAITING else SetState.MISSING_PARTS
        }
        return if (set.parts.all { it.first.completed }) SetState.READY else SetState.WAITING
    }

    /** The set that contains the download [id], if it is an archive volume. */
    fun setOf(members: List<SetMember>, id: Long): ArchiveSet? =
        group(members).firstOrNull { s -> s.parts.any { it.first.id == id } }
}

/** Password candidates for an archive: package password first, then the global list; blank and duplicates dropped. */
object ArchivePasswords {
    fun parseList(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }

    fun candidates(packagePassword: String?, globalList: List<String>): List<String> =
        (listOfNotNull(packagePassword?.trim()) + globalList.map { it.trim() })
            .filter { it.isNotEmpty() }
            .distinct()
}

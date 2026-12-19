package app.grappin.phone

import app.grappin.player.ScanRow

/** One MediaStore row of the phone (Audio, Video or Images collection) with what the filters need. */
data class PhoneRow(
    val id: Long,
    val kind: PhoneKind,
    val name: String,
    val mime: String?,
    val relativePath: String,
    val sizeBytes: Long,
    /** 0 when MediaStore does not know it. */
    val durationMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val addedSeconds: Long = 0,
    val modifiedSeconds: Long = 0,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val uri: String = "",
    val isMusic: Boolean = false,
    val isPodcast: Boolean = false,
    val isRingtone: Boolean = false,
    val isNotification: Boolean = false,
    val isAlarm: Boolean = false,
    /** IS_RECORDING (Android 12+): a voice note or a call recording. */
    val isRecording: Boolean = false,
    val isAudiobook: Boolean = false,
    /** The year of an audio file (0: unknown). */
    val year: Int = 0,
    /** When a video or a photo was taken (epoch millis; 0: unknown). */
    val takenMs: Long = 0,
) {
    val shortSide: Int get() = if (width > 0 && height > 0) minOf(width, height) else 0

    fun toScanRow(): ScanRow = ScanRow(
        id = id, name = name, mime = mime, relativePath = relativePath, addedSeconds = addedSeconds, durationMs = durationMs, sizeBytes = sizeBytes,
        modifiedSeconds = modifiedSeconds, artist = artist, album = album, albumArtist = albumArtist, uri = uri, height = shortSide, owned = false,
        origin = Origin.PHONE, podcast = kind == PhoneKind.AUDIO && (isPodcast || isAudiobook), year = year, takenMs = if (kind == PhoneKind.VIDEO) takenMs else 0,
    )
}

/** Why a file of the phone is not in the library. */
enum class SkipReason { NOT_MUSIC, SYSTEM_SOUND, RECORDING, TOO_SHORT, TOO_SMALL, LOW_RESOLUTION, SCREEN_RECORDING, SCREENSHOT, STICKER, SYSTEM_FOLDER, GRAPPIN_FOLDER, EXCLUDED_FOLDER }

/** One folder of the Sources page: what it would add, and whether it is in. */
data class FolderStat(
    val key: String,
    val music: Int = 0,
    val videos: Int = 0,
    val photos: Int = 0,
    /** In the library (the person's choice, else the default rules). */
    val included: Boolean = true,
    /** Left out by the default rules (chat apps, recorders): what "exclu" means when the person made no choice. */
    val defaultExcluded: Boolean = false,
) {
    val total: Int get() = music + videos + photos
}

/** What a phone scan found: the rows to add, how many files were left out, and the folders that would add something. */
data class PhoneScanResult(
    val rows: List<ScanRow> = emptyList(),
    val ignored: Int = 0,
    val folders: List<FolderStat> = emptyList(),
    val music: Int = 0,
    val videos: Int = 0,
    val photos: Int = 0,
    /** Kinds that are on but cannot be read: the media permission is missing. */
    val needsPermission: Set<PhoneKind> = emptySet(),
) {
    val added: Int get() = rows.size

    companion object { val EMPTY = PhoneScanResult() }
}

/** The filters of the phone scan. Pure, unit-tested: every rule of the spec has a test. */
object PhoneFilter {
    /**
     * Why [r] is left out by the file rules (kind, flags, thresholds, system paths), or null when it passes. The folder choice of the
     * person is not looked at here (see [included]): the Sources page counts what a folder WOULD add.
     */
    fun skipReason(r: PhoneRow, s: PhoneSources): SkipReason? {
        if (PhoneRules.isGrappinFolder(r.relativePath)) return SkipReason.GRAPPIN_FOLDER
        if (PhoneRules.alwaysExcluded(r.relativePath)) return SkipReason.SYSTEM_FOLDER
        return when (r.kind) {
            PhoneKind.AUDIO -> when {
                r.isRingtone || r.isNotification || r.isAlarm -> SkipReason.SYSTEM_SOUND
                r.isRecording -> SkipReason.RECORDING
                !(r.isMusic || r.isPodcast || r.isAudiobook) -> SkipReason.NOT_MUSIC
                r.durationMs > 0 && r.durationMs < s.minMusicSeconds * 1000L -> SkipReason.TOO_SHORT
                r.sizeBytes < s.minMusicKb * 1024L -> SkipReason.TOO_SMALL
                else -> null
            }
            PhoneKind.VIDEO -> when {
                !s.screenRecordings && PhoneRules.isScreenRecording(r.relativePath, r.name) -> SkipReason.SCREEN_RECORDING
                r.durationMs > 0 && r.durationMs < s.minVideoSeconds * 1000L -> SkipReason.TOO_SHORT
                else -> null
            }
            PhoneKind.IMAGE -> when {
                PhoneRules.isSticker(r.relativePath, r.name) -> SkipReason.STICKER
                !s.screenshots && PhoneRules.isScreenshot(r.relativePath, r.name) -> SkipReason.SCREENSHOT
                r.sizeBytes < s.minPhotoKb * 1024L -> SkipReason.TOO_SMALL
                r.shortSide > 0 && r.shortSide < s.minPhotoPx -> SkipReason.LOW_RESOLUTION
                else -> null
            }
        }
    }

    /** Whether the folder of [r] is in: the person's choice for its folder, else not a default-excluded folder (chat apps, recorders). */
    fun included(r: PhoneRow, s: PhoneSources): Boolean =
        s.folders[PhoneRules.folderKey(r.relativePath)] ?: !PhoneRules.defaultExcluded(r.relativePath, r.kind)
}

/** The pure part of the phone scan: rows in, [PhoneScanResult] out. */
object PhoneScanLogic {
    fun evaluate(rows: Iterable<PhoneRow>, s: PhoneSources, needsPermission: Set<PhoneKind> = emptySet()): PhoneScanResult {
        val kept = ArrayList<ScanRow>()
        var ignored = 0
        var music = 0; var videos = 0; var photos = 0
        class Acc { var m = 0; var v = 0; var p = 0; var allDefaultExcluded = true }
        val folders = HashMap<String, Acc>()
        for (r in rows) {
            if (!s.enabled(r.kind)) continue
            if (PhoneRules.isGrappinFolder(r.relativePath)) continue // the Grappin library, not the phone
            if (r.uri in s.hidden) continue // taken out of Grappin by hand: neither listed nor counted
            if (PhoneFilter.skipReason(r, s) != null) { ignored++; continue }
            val key = PhoneRules.folderKey(r.relativePath)
            val acc = folders.getOrPut(key) { Acc() }
            when (r.kind) { PhoneKind.AUDIO -> acc.m++; PhoneKind.VIDEO -> acc.v++; PhoneKind.IMAGE -> acc.p++ }
            if (!PhoneRules.defaultExcluded(r.relativePath, r.kind)) acc.allDefaultExcluded = false
            if (!PhoneFilter.included(r, s)) { ignored++; continue }
            kept += r.toScanRow()
            when (r.kind) { PhoneKind.AUDIO -> music++; PhoneKind.VIDEO -> videos++; PhoneKind.IMAGE -> photos++ }
        }
        val stats = folders.map { (k, a) ->
            val default = a.allDefaultExcluded
            FolderStat(k, a.m, a.v, a.p, included = s.folders[k] ?: !default, defaultExcluded = default)
        }.sortedWith(compareByDescending<FolderStat> { it.included }.thenByDescending { it.total }.thenBy { it.key.lowercase() })
        return PhoneScanResult(kept, ignored, stats, music, videos, photos, needsPermission)
    }

    /**
     * The Grappin rows and the phone rows as one list. A phone row that is a Grappin row too (same MediaStore id, or a path under
     * Download/Grappin) is dropped, so a file is listed once and Grappin keeps it.
     */
    fun merge(grappin: List<ScanRow>, phone: List<ScanRow>): List<ScanRow> {
        if (phone.isEmpty()) return grappin
        val ids = grappin.mapTo(HashSet(grappin.size * 2)) { it.id }
        val uris = grappin.mapTo(HashSet(grappin.size * 2)) { it.uri }
        return grappin + phone.filter { !PhoneRules.isGrappinFolder(it.relativePath) && it.id !in ids && it.uri !in uris }
    }

    /** The text of the summary line: files added and files left out. */
    fun summaryNumbers(r: PhoneScanResult): Pair<Int, Int> = r.added to r.ignored
}

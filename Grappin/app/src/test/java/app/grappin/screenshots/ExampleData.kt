package app.grappin.screenshots

import app.grappin.data.AppSettings
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.data.DownloadStatus
import app.grappin.data.Integrity
import app.grappin.data.PackageEntity
import app.grappin.data.PlaybackStateEntity
import app.grappin.engine.FileCategory
import app.grappin.engine.MediaProgress
import app.grappin.engine.media.MediaPreset
import app.grappin.engine.plugins.PluginMedia
import app.grappin.player.LibraryItem
import app.grappin.player.MediaKind
import app.grappin.stats.Bucket
import app.grappin.stats.DayStat
import app.grappin.stats.FileMarker
import app.grappin.stats.SessionData
import app.grappin.ui.DoneSort
import app.grappin.ui.DownloadsLogic
import app.grappin.ui.DownloadsView
import app.grappin.ui.DoneIndex
import app.grappin.ui.GrabItem
import app.grappin.ui.GrabPackage
import app.grappin.ui.StatusFilter
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sin

/** Static, invented example content for the marketing screenshots: no network, no database, no real titles or brands. */
object ExampleData {
    private const val MB = 1_000_000L
    private const val GB = 1_000_000_000L
    private val now = System.currentTimeMillis()

    // ------------------------------------------------------------------ Links tab

    private fun file(id: Long, name: String, size: Long, cat: FileCategory, mime: String, checked: Boolean = true) = GrabItem(
        id = id, url = "https://files.example.org/$name", fileName = name, size = size, mimeType = mime,
        resolving = false, online = true, acceptRanges = true, category = cat, checked = checked, evaluated = true,
    )

    val grabPackages = listOf(
        GrabPackage(
            id = 1, name = "Northwind Studio: Summer Release", userNamed = true,
            items = listOf(
                GrabItem(
                    id = 10, url = "https://video.example.org/watch/ocean-timelapse", fileName = "Ocean Timelapse 4K.mp4", size = -1,
                    resolving = false, online = true, category = FileCategory.VIDEO, checked = true, evaluated = true,
                    media = PluginMedia(title = "Ocean Timelapse 4K", uploader = "Northwind Studio", durationSec = 372, thumbnail = "art:ocean", maxHeight = 2160),
                    preset = MediaPreset.RES_1080,
                ),
                file(11, "Weekend Mix.mp3", 142 * MB, FileCategory.AUDIO, "audio/mpeg"),
                file(12, "Project Archive.zip", 412 * MB, FileCategory.ARCHIVE, "application/zip"),
                file(13, "Holiday Photos.7z", 1_130 * MB, FileCategory.ARCHIVE, "application/x-7z-compressed"),
                file(14, "Linux Install.iso", 4_480 * MB, FileCategory.OTHER, "application/x-iso9660-image", checked = false),
                file(15, "Release Notes.pdf", 2_300_000L, FileCategory.DOCUMENT, "application/pdf"),
            ),
        ),
    )

    // ------------------------------------------------------------------ Downloads tab

    private val zone = ZoneId.systemDefault()
    private val startOfToday = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()
    private const val HOUR = 3_600_000L

    private fun active(id: Long, pkg: String, name: String, total: Long, percent: Int, pos: Long, mime: String, status: DownloadStatus = DownloadStatus.DOWNLOADING) = DownloadEntity(
        id = id, packageName = pkg, url = "https://files.example.org/$name", fileName = name, mimeType = mime,
        totalBytes = total, downloadedBytes = total * percent / 100, acceptRanges = true, chunkCount = 1,
        status = status, kind = DownloadKind.FILE, position = pos, createdAt = now - 600_000,
    )

    private fun done(id: Long, pkg: String, name: String, total: Long, mime: String, completedAt: Long, integrity: String? = null) = DownloadEntity(
        id = id, packageName = pkg, url = "https://files.example.org/$name", fileName = name, mimeType = mime,
        totalBytes = total, downloadedBytes = total, acceptRanges = true, status = DownloadStatus.COMPLETED,
        savedUri = "content://example/$name", kind = DownloadKind.FILE, createdAt = completedAt - 60_000, completedAt = completedAt, integrity = integrity,
    )

    /** Five downloads in progress (three running, one paused, one failed) and a few finished ones over three days. */
    val downloads = listOf(
        active(1, "Studio Assets", "Ocean Timelapse 4K.mp4", 1_932 * MB, 64, 0, "video/mp4"),
        active(2, "Studio Assets", "Project Archive.zip", 412 * MB, 87, 1, "application/zip"),
        active(3, "Studio Assets", "Linux Install.iso", 4_480 * MB, 23, 2, "application/x-iso9660-image"),
        active(4, "Lumen Sessions", "Ambient Study 02.mp3", 54 * MB, 41, 0, "audio/mpeg", DownloadStatus.PAUSED),
        active(5, "Lumen Sessions", "Studio Session 12.mp3", 96 * MB, 0, 1, "audio/mpeg", DownloadStatus.FAILED).copy(error = "Link not found on the site"),
        done(10, "Lumen Sessions", "Weekend Mix.mp3", 142 * MB, "audio/mpeg", now - 4 * 60_000L),
        done(11, "Studio Assets", "Harbour at Dawn.mp4", 612 * MB, "video/mp4", now - 35 * 60_000L),
        done(12, "Studio Assets", "Release Notes.pdf", 2_300_000L, "application/pdf", now - 50 * 60_000L, Integrity.VERIFIED),
        done(13, "Studio Assets", "Holiday Photos.7z", 1_130 * MB, "application/x-7z-compressed", startOfToday - 2 * HOUR),
        done(14, "Lumen Sessions", "Ambient Study 01.mp3", 48 * MB, "audio/mpeg", startOfToday - 4 * HOUR),
        done(15, "Studio Assets", "Brand Guidelines.pdf", 8 * MB, "application/pdf", startOfToday - 30 * HOUR),
        done(16, "Lumen Sessions", "Rain on Glass.mp3", 36 * MB, "audio/mpeg", startOfToday - 31 * HOUR),
        done(17, "Studio Assets", "Source Files.zip", 224 * MB, "application/zip", startOfToday - 52 * HOUR),
    )

    val packageRows = listOf(PackageEntity("Studio Assets", position = 0), PackageEntity("Lumen Sessions", position = 1))
    val speeds = mapOf(1L to 6_400_000L, 2L to 3_200_000L, 3L to 8_100_000L)
    val mediaProgress: Map<Long, MediaProgress> = emptyMap()

    /** The lists the screen draws, built by the real logic (same as the view model's pipeline, but synchronously). */
    fun downloadsView(
        rows: List<DownloadEntity> = downloads, query: String = "", status: StatusFilter = StatusFilter.ALL,
        type: FileCategory? = null, sort: DoneSort = DoneSort.NEWEST,
    ) = DownloadsView(
        DownloadsLogic.inProgressView(rows.filter { it.status != DownloadStatus.COMPLETED }, packageRows, query, status),
        DownloadsLogic.doneView(DoneIndex(rows.filter { it.status == DownloadStatus.COMPLETED }), query, type, sort, LocalDate.now(), zone),
    )

    // ------------------------------------------------------------------ Player tab

    private fun track(
        id: Long, title: String, pkg: String, kind: MediaKind, durSec: Long, art: String, ageMin: Long, artist: String? = null, album: String? = null,
    ) = LibraryItem(
        id = id, location = "content://example/$id", title = title, fileName = title + if (kind == MediaKind.VIDEO) ".mp4" else ".mp3",
        packageName = pkg, kind = kind, thumbnailUrl = "art:$art", addedAt = now - ageMin * 60_000L, durationMs = durSec * 1000,
        artist = artist, album = album,
    )

    val library = listOf(
        track(4, "Weekend Mix", "Lumen Sessions", MediaKind.AUDIO, 3494, "mix", 4, "Mira Vale", "Late Drive"),
        track(5, "Ocean Timelapse 4K", "Northwind Studio", MediaKind.VIDEO, 372, "ocean", 35),
        track(6, "Ambient Study 01", "Lumen Sessions", MediaKind.AUDIO, 1268, "aurora", 60 * 3, "Solenne", "Ambient Study"),
        track(7, "Coastline Sketch", "Northwind Studio", MediaKind.VIDEO, 541, "dunes", 60 * 5),
        track(8, "Studio Session 12", "Lumen Sessions", MediaKind.AUDIO, 2415, "grid", 60 * 26, "Solenne", "Studio Sessions"),
        track(9, "Field Recording: Harbor", "Lumen Sessions", MediaKind.AUDIO, 786, "peaks", 60 * 30),
        track(10, "Drone Footage Reel", "Northwind Studio", MediaKind.VIDEO, 224, "peaks", 60 * 50),
    )
    val positions = mapOf(
        library[1].location to PlaybackStateEntity(library[1].location, positionMs = 246_000, durationMs = library[1].durationMs, playedAt = now - 3_600_000L),
        library[6].location to PlaybackStateEntity(library[6].location, positionMs = 27_000, durationMs = library[6].durationMs, playedAt = now - 3 * 86_400_000L),
        library[2].location to PlaybackStateEntity(library[2].location, positionMs = 612_000, durationMs = library[2].durationMs, playedAt = now - 86_400_000L),
        library[4].location to PlaybackStateEntity(library[4].location, positionMs = 1_480_000, durationMs = library[4].durationMs, playedAt = now - 2 * 86_400_000L),
    )
    val playlist = listOf(library[0], library[2], library[4], library[5])
    val favorites = listOf(library[0], library[2], library[5])

    // ------------------------------------------------------------------ Settings

    val settings = AppSettings(chunks = 4, wifiOnly = true, autoExtract = true, ytdlpAutoUpdate = true, lastBackupAt = now - 3 * 86_400_000L)

    // ------------------------------------------------------------------ Statistics

    private val hosts = listOf("cdn.northwind-studio.example", "media.lumen-sessions.example", "mirror.example.org")
    private val dayVolumeMb = listOf(2_100L, 0L, 3_400L, 860L, 5_200L, 1_700L, 4_300L) // oldest first, last 7 days

    val dayStats: List<DayStat> = buildList {
        val today = LocalDate.now()
        for (back in 0..29) {
            val volume = (if (back < 7) dayVolumeMb[6 - back] else (900L + (back * 631L) % 3_900L)) * MB
            if (volume == 0L) continue
            val day = today.minusDays(back.toLong()).toString()
            val split = listOf(0.52, 0.31, 0.17)
            hosts.forEachIndexed { i, h ->
                add(DayStat(day, h, bytes = (volume * split[i]).toLong(), completed = 2 + (back + i) % 4, failed = if ((back + i) % 9 == 0) 1 else 0))
            }
            add(DayStat(day, "", activeSeconds = volume / (7 * MB)))
        }
    }

    /** One finished session: a ramp-up, a steady stretch, a dip, a second climb to the peak and a tail; four files finish on the way. */
    private fun session(id: Long, startHour: Int, daysAgo: Long, minutes: Int, scale: Double, markers: List<FileMarker>): SessionData {
        val span = 6
        val n = minutes * 60 / span
        val buckets = (0 until n).map { i ->
            val t = i.toDouble() / n
            val shape = when {
                t < 0.08 -> t / 0.08
                t < 0.45 -> 0.62 + 0.08 * sin(t * 40)
                t < 0.56 -> 0.28 + 0.05 * sin(t * 60)
                t < 0.88 -> 0.78 + 0.22 * sin((t - 0.56) * 9) + 0.05 * sin(t * 70)
                else -> 0.78 * (1 - (t - 0.88) / 0.12) + 0.04
            }
            val avg = (shape.coerceAtLeast(0.02) * scale * 14 * MB).toLong()
            Bucket(span, avg * span, (avg * 1.22).toLong())
        }
        val start = LocalDate.now().minusDays(daysAgo).atTime(startHour, 42).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val total = buckets.sumOf { it.bytes }
        val seconds = (n * span).toLong()
        return SessionData(
            id = id, startMs = start, endMs = start + seconds * 1000, totalBytes = total, filesCompleted = markers.size, filesFailed = 0,
            peakSpeed = buckets.maxOf { it.peak }, avgSpeed = total / seconds, buckets = buckets, files = markers, pauses = emptyList(), limits = emptyList(),
        )
    }

    val sessions = listOf(
        session(
            3, startHour = 18, daysAgo = 0, minutes = 22, scale = 1.0,
            markers = listOf(
                FileMarker(300, "Project Archive.zip", 412 * MB), FileMarker(640, "Weekend Mix.mp3", 142 * MB),
                FileMarker(905, "Holiday Photos.7z", 1_130 * MB), FileMarker(1_240, "Ocean Timelapse 4K.mp4", 1_932 * MB),
            ),
        ),
        session(2, startHour = 21, daysAgo = 1, minutes = 14, scale = 0.7, markers = listOf(FileMarker(420, "Linux Install.iso", 4_480 * MB))),
        session(1, startHour = 8, daysAgo = 3, minutes = 9, scale = 0.45, markers = listOf(FileMarker(300, "Release Notes.pdf", 2 * MB), FileMarker(520, "Studio Session 12.mp3", 96 * MB))),
    )
}

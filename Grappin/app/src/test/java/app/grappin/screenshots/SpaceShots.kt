package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.data.DownloadStatus
import app.grappin.data.RemovedReason
import app.grappin.engine.FileCategory
import app.grappin.space.LinkCheck
import app.grappin.space.SpaceFile
import app.grappin.space.SpaceOverview
import app.grappin.space.SpaceOverviews
import app.grappin.space.SpaceUiState
import app.grappin.space.SuggestionBuilder
import app.grappin.space.WaitingSummary
import app.grappin.ui.DoneSort
import app.grappin.ui.DownloadsActions
import app.grappin.ui.DownloadsContent
import app.grappin.ui.DownloadsUi
import app.grappin.ui.RedownloadBody
import app.grappin.ui.ReviewBody
import app.grappin.ui.Segment
import app.grappin.ui.SpaceContent
import app.grappin.ui.grappin
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test
import java.util.Locale

/**
 * Screenshots of the storage management, light and dark (plus one French): the Space page, the review before the trash, the Done list
 * with a pinned file and files that are no longer on the phone, the re-download sheet, and In progress with the "Not enough space" card
 * and the auto-free snackbar. Drawn from the real composables with invented data; not copied to marketing/screens.
 */
class SpaceShots {
    private val MB = 1024L * 1024
    private val GB = 1024L * MB
    private val day = 24L * 3600 * 1000
    private val now = System.currentTimeMillis()

    private fun config(dark: Boolean, locale: String = "en", height: Int = 2400) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = height, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun shot(dark: Boolean, tab: Int?, locale: String = "en", height: Int = 2400, content: @Composable () -> Unit) {
        rule.unsafeUpdateConfig(config(dark, locale, height))
        val previous = Locale.getDefault()
        // Sizes are formatted with the default locale (French counts in Ko / Mo / Go).
        if (locale != "en") Locale.setDefault(Locale.forLanguageTag(locale))
        try { rule.snapshot { ShotFrame(dark, tab, downloadsBadge = 3, content = content) } } finally { Locale.setDefault(previous) }
    }

    // ------------------------------------------------------------------ data

    private fun sf(id: Long, name: String, size: Long, finished: Boolean = false, extracted: Boolean = false, completedAt: Long = now - 20 * day, url: String = "https://files.example.org/$id", playedAt: Long? = null) =
        SpaceFile(id, "content://example/$id", name, size, FileCategory.classify(name), completedAt, null, playedAt, finished, extracted, false, false, false, false, url, null, false, "Studio Assets")

    private val spaceFiles: List<SpaceFile> = buildList {
        // 9 files watched or listened to the end: 3.1 GB
        listOf("Ocean Timelapse 4K.mp4" to 1840, "Harbour at Dawn.mp4" to 612, "Weekend Mix.mp3" to 135, "Northern Valleys.mp4" to 402, "Coastline Sketch.mp4" to 55, "Field Recording Harbor.mp3" to 40, "Ambient Study 01.mp3" to 48, "Rain on Glass.mp3" to 36, "Lecture 04.mp4" to 7)
            .forEachIndexed { i, (n, mb) ->
                add(sf(100L + i, n, mb * MB, finished = true, playedAt = now - (if (n.startsWith("Weekend")) 1 else 10 + i * 4) * day, completedAt = now - 40 * day))
            }
        // 4 extracted archives: 2.2 GB
        listOf("Project Archive.zip" to 700, "Holiday Photos.7z" to 1130, "Source Files.zip" to 224, "Fonts.rar" to 146).forEachIndexed { i, (n, mb) -> add(sf(200L + i, n, mb * MB, extracted = true)) }
        // 6 files not opened for months: 1.4 GB
        listOf("Linux Install.iso" to 600, "Manual.pdf" to 30, "Brand Guidelines.pdf" to 8, "Backup 2025.zip" to 450, "Tutorial.mp4" to 200, "Notes.txt" to 1).forEachIndexed { i, (n, mb) -> add(sf(300L + i, n, mb * MB, completedAt = now - 130 * day - i * day)) }
        // 2 duplicates (the newest copy of each stays): 0.6 GB
        add(sf(400, "Release Reel.mp4", 300 * MB, completedAt = now - 50 * day, url = "https://files.example.org/reel"))
        add(sf(401, "Release Reel.mp4", 300 * MB, completedAt = now - 5 * day, url = "https://files.example.org/reel"))
        add(sf(402, "Soundtrack.mp3", 300 * MB, completedAt = now - 60 * day, url = "https://files.example.org/ost"))
        add(sf(403, "Soundtrack.mp3", 300 * MB, completedAt = now - 8 * day, url = "https://files.example.org/ost"))
    }

    private val spaceState: SpaceUiState = run {
        val suggestions = SuggestionBuilder.build(spaceFiles, now)
        val overview = SpaceOverview(128 * GB, 6_800L * MB + 6 * GB, 18_800L * MB, SpaceOverviews.of(spaceFiles, 1, 1).byType.mapValues { it.value * 6 })
        SpaceUiState(SpaceOverview(128 * GB, 6 * GB + 800 * MB, 18 * GB + 400 * MB, mapOf(
            app.grappin.space.SpaceType.VIDEO to 12 * GB + 100 * MB, app.grappin.space.SpaceType.AUDIO to 2 * GB + 600 * MB,
            app.grappin.space.SpaceType.ARCHIVE to 3 * GB + 300 * MB, app.grappin.space.SpaceType.OTHER to 400 * MB,
        )), suggestions, keepFreeGb = 2, autoFree = false).also { check(overview.totalBytes > 0) }
    }

    private fun row(id: Long, name: String, size: Long, status: DownloadStatus = DownloadStatus.COMPLETED, percent: Int = 0, completedAt: Long = now - 3 * day, pkg: String = "Studio Assets", pinned: Boolean = false,
                    removedAt: Long? = null, reason: String? = null, url: String = "https://northwind.example/files/$name") = DownloadEntity(
        id = id, packageName = pkg, url = url, fileName = name, mimeType = null, totalBytes = size, downloadedBytes = if (status == DownloadStatus.COMPLETED) size else size * percent / 100,
        acceptRanges = true, chunkCount = 1, status = status, savedUri = if (status == DownloadStatus.COMPLETED) "content://example/$id" else null, kind = DownloadKind.FILE,
        position = id, createdAt = completedAt - 60_000, completedAt = if (status == DownloadStatus.COMPLETED) completedAt else null, pinned = pinned, removedAt = removedAt, removedReason = reason,
    )

    private val doneRows = listOf(
        row(1, "Concert Live 2026.mp4", 2_400L * MB, pinned = true, completedAt = now - 2 * 3_600_000L),
        row(2, "Ocean Timelapse 4K.mp4", 1_840L * MB, removedAt = now - 2 * day, reason = RemovedReason.TRASHED, completedAt = now - 3 * 3_600_000L),
        row(3, "Project Archive.zip", 393L * MB, removedAt = now - day, reason = RemovedReason.MISSING, completedAt = now - 4 * 3_600_000L),
        row(4, "Weekend Mix.mp3", 135L * MB, completedAt = now - 5 * 3_600_000L),
        row(5, "Release Notes.pdf", 2_300_000L, completedAt = now - 6 * 3_600_000L),
    )

    private val guardRows = listOf(
        row(11, "Ambient Study 03.mp3", 96L * MB, DownloadStatus.DOWNLOADING, 58, pkg = "Lumen Sessions"),
        row(12, "Linux Install.iso", 4_300L * MB, DownloadStatus.WAITING_SPACE, 0, pkg = "Studio Assets"),
        row(13, "Harbour Drone 8K.mp4", 1_740L * MB, DownloadStatus.WAITING_SPACE, 41, pkg = "Studio Assets"),
    )

    // ------------------------------------------------------------------ Space page
    private fun space(dark: Boolean, locale: String = "en") = shot(dark, tab = null, locale = locale, height = 3600) {
        SpaceContent(spaceState, onBack = {}, onReview = {}, onKeepFreeGb = {}, onAutoFree = {})
    }
    @Test fun space_light() = space(false)
    @Test fun space_dark() = space(true)
    @Test fun space_fr_light() = space(false, "fr")
    @Test fun space_fr_dark() = space(true, "fr")

    // ------------------------------------------------------------------ Review before the trash
    @Composable private fun SheetFrame(content: @Composable () -> Unit) {
        val g = grappin
        Box(Modifier.fillMaxSize().background(g.ground)) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(g.card).padding(top = 10.dp)) {
                Box(Modifier.align(Alignment.CenterHorizontally).width(40.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(g.muted.copy(alpha = 0.5f)))
                content()
            }
        }
    }

    private fun review(dark: Boolean) = shot(dark, tab = null) {
        val list = spaceState.suggestions.pick(app.grappin.space.SuggestionKind.WATCHED)
        val checked = SuggestionBuilder.defaultSelection(list, now)
        SheetFrame {
            ReviewBody(
                title = stringResource(R.string.space_s_watched), list = list.take(5), checked = checked, now = now, enabled = true,
                onToggle = {}, onConfirm = {}, onCancel = {},
            )
        }
    }
    @Test fun review_light() = review(false)
    @Test fun review_dark() = review(true)

    // ------------------------------------------------------------------ Done: pinned and missing rows
    private fun done(dark: Boolean) = shot(dark, tab = 0) {
        DownloadsContent(
            ExampleData.downloadsView(doneRows, sort = DoneSort.NEWEST), DownloadsUi(segment = Segment.DONE), emptyMap(), waiting = false, mediaProgress = emptyMap(),
            playingId = null, playerPlaying = false, settings = ExampleData.settings, pendingLinks = 0, clip = null, lastSession = null, servers = emptyList(),
            actions = object : DownloadsActions {}, modifier = Modifier, freeBytes = 6 * GB + 800 * MB,
        )
    }
    @Test fun done_removed_light() = done(false)
    @Test fun done_removed_dark() = done(true)

    // ------------------------------------------------------------------ Re-download sheet
    private fun redownload(dark: Boolean, check: LinkCheck = LinkCheck.Valid(1_840L * MB, 180)) = shot(dark, tab = null) {
        SheetFrame { RedownloadBody(doneRows[1], check, canRestore = true, onRedownload = {}, onRestore = {}, onRemove = {}) }
    }
    @Test fun redownload_light() = redownload(false)
    @Test fun redownload_dark() = redownload(true)
    @Test fun redownload_expired_light() = redownload(false, LinkCheck.Expired("HTTP 404"))
    @Test fun redownload_expired_dark() = redownload(true, LinkCheck.Expired("HTTP 404"))

    // ------------------------------------------------------------------ In progress with the guard card
    private fun guard(dark: Boolean, locale: String = "en") = shot(dark, tab = 0, locale = locale) {
        Box(Modifier.fillMaxSize()) {
            DownloadsContent(
                ExampleData.downloadsView(guardRows + doneRows), DownloadsUi(), mapOf(11L to 4_400_000L), waiting = false, mediaProgress = emptyMap(),
                playingId = null, playerPlaying = false, settings = ExampleData.settings, pendingLinks = 0, clip = null, lastSession = null, servers = emptyList(),
                actions = object : DownloadsActions {}, modifier = Modifier, freeBytes = 3 * GB + 100 * MB,
                guard = WaitingSummary(count = 2, bytes = 5 * GB + 900 * MB, freeBytes = 3 * GB + 100 * MB, thresholdBytes = 2 * GB),
            )
            // What MainScreen shows after an automatic clean-up (the real snackbar host is not part of the screen).
            Snackbar(
                Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 150.dp),
                action = { TextButton(onClick = {}) { Text(stringResource(R.string.space_undo), color = if (grappin.dark) grappin.navy else grappin.amber) } },
            ) { Text(androidx.compose.ui.res.pluralStringResource(R.plurals.space_auto_done, 3, 3, "4.2 GB")) }
        }
    }
    @Test fun guard_light() = guard(false)
    @Test fun guard_dark() = guard(true)
}

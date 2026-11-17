package app.grappin.comfort

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.util.Format

// Pure decisions of the "comfort" features (completion notifications, quick settings tile, widget, onboarding, sharing).
// Nothing here touches Android, so every rule is unit-tested on the JVM.

/** What the tile and the widget need to know about the downloads, computed from the Room rows and the live speed. */
data class ComfortSnapshot(
    /** Downloading (or finishing) right now. */
    val active: Int = 0,
    val queued: Int = 0,
    val paused: Int = 0,
    /** Bytes still to fetch for the active and queued rows whose size is known. */
    val remainingBytes: Long = 0,
    val speed: Long = 0,
    val waitingForNetwork: Boolean = false,
) {
    val busy: Boolean get() = active > 0 || queued > 0
}

object ComfortStats {
    fun snapshot(rows: List<DownloadEntity>, speed: Long, waitingForNetwork: Boolean): ComfortSnapshot {
        var active = 0; var queued = 0; var paused = 0; var remaining = 0L
        for (d in rows) {
            when (d.status) {
                DownloadStatus.DOWNLOADING, DownloadStatus.FINISHING -> active++
                DownloadStatus.QUEUED -> queued++
                DownloadStatus.PAUSED -> paused++
                else -> Unit
            }
            if (d.status == DownloadStatus.DOWNLOADING || d.status == DownloadStatus.FINISHING || d.status == DownloadStatus.QUEUED) {
                if (d.totalBytes > 0) remaining += (d.totalBytes - d.downloadedBytes).coerceAtLeast(0)
            }
        }
        return ComfortSnapshot(active, queued, paused, remaining, speed.coerceAtLeast(0), waitingForNetwork)
    }
}

// ------------------------------------------------------------------ completion notifications

/** What changed between two reads of the downloads table. */
data class Transitions(val completed: List<Long> = emptyList(), val failed: List<Long> = emptyList())

object StatusDiff {
    /**
     * Ids that just turned COMPLETED or FAILED between two reads of (id, status). [previous] is null for the very first read (the rows
     * that were already finished when the app started must not notify) and ids that were not there before are ignored too (an import,
     * a duplicate...). Whether a completed row has a file to open is checked by the caller, on the full row of the ids returned here.
     */
    fun diff(previous: Map<Long, DownloadStatus>?, current: Map<Long, DownloadStatus>): Transitions {
        if (previous == null) return Transitions()
        val done = ArrayList<Long>(); val failed = ArrayList<Long>()
        for ((id, status) in current) {
            val before = previous[id] ?: continue
            if (before == status) continue
            if (status == DownloadStatus.COMPLETED) done += id
            else if (status == DownloadStatus.FAILED) failed += id
        }
        done.sort(); failed.sort()
        return Transitions(done, failed)
    }
}

/** How a finished file is announced: alone, or with a summary when several are on the shade; sound only once per burst. */
object CompletionGrouping {
    /** Files finishing within this window of the last audible one stay silent. */
    const val QUIET_WINDOW_MS = 10_000L

    data class Plan(
        /** Post the "N files completed" summary (two or more children). */
        val summary: Boolean,
        val count: Int,
        /** Let this notification make a sound; the others of the burst are silent. */
        val alert: Boolean,
    )

    /** [childrenAfterPost] = completed-file notifications on the shade including the one being posted; [sinceLastAlertMs] null = none yet. */
    fun plan(childrenAfterPost: Int, sinceLastAlertMs: Long?): Plan =
        Plan(summary = childrenAfterPost >= 2, count = childrenAfterPost, alert = sinceLastAlertMs == null || sinceLastAlertMs >= QUIET_WINDOW_MS)

    /** "size · package" (the package part is dropped when blank, the size when unknown). */
    fun detailLine(sizeBytes: Long, packageName: String): String =
        listOfNotNull(if (sizeBytes > 0) Format.size(sizeBytes) else null, packageName.takeIf { it.isNotBlank() }).joinToString(" · ")
}

/** Posting a burst of finished files: all the children, then ONE summary with the total, paced under the system's rate limit. */
object CompletionBatching {
    /** A burst is cut after this much quiet, or after [MAX_WAIT_MS] whatever happens. */
    const val QUIET_MS = 400L
    const val MAX_WAIT_MS = 1_500L
    /** Gap between two notify() calls: Android drops what an app posts above about five per second. */
    const val PACE_MS = 250L

    data class Child(val id: Long, val alert: Boolean)
    data class Plan(val children: List<Child>, /** Total in the group for the single summary; null = no summary (fewer than two). */ val summaryCount: Int?)

    /** [onShade] = ids of the completed-file notifications already shown; [batch] = the new ones (first = oldest). */
    fun plan(onShade: Set<Long>, batch: List<Long>, sinceLastAlertMs: Long?): Plan {
        val alert = sinceLastAlertMs == null || sinceLastAlertMs >= CompletionGrouping.QUIET_WINDOW_MS
        val children = batch.distinct().mapIndexed { i, id -> Child(id, alert && i == 0) }
        val total = (onShade + batch).size
        return Plan(children, total.takeIf { it >= 2 })
    }

    /** Number of notify() calls a plan needs (children + summary). */
    fun calls(p: Plan): Int = p.children.size + if (p.summaryCount != null) 1 else 0
}

/** Collects what arrives on [source] in bursts: waits for a first item, then until [quietMs] passes without news or [maxWaitMs] elapses. */
suspend fun <T> collectBurst(source: kotlinx.coroutines.channels.ReceiveChannel<T>, quietMs: Long, maxWaitMs: Long, now: () -> Long): List<T> {
    val out = ArrayList<T>()
    out += source.receive()
    val start = now()
    while (true) {
        val left = minOf(quietMs, maxWaitMs - (now() - start))
        if (left <= 0) break
        val more = kotlinx.coroutines.withTimeoutOrNull(left) { source.receive() } ?: break
        out += more
    }
    return out
}

object NotifyPolicy {
    /**
     * [viewingDownloads]: the app is on screen showing the Downloads tab (no other page above it): the list already tells the user,
     * so a notification would only be noise.
     */
    fun shouldNotify(featureOn: Boolean, notificationsAllowed: Boolean, viewingDownloads: Boolean): Boolean =
        featureOn && notificationsAllowed && !viewingDownloads

    fun viewingDownloads(appOnScreen: Boolean, downloadsTabSelected: Boolean, pageAbove: Boolean): Boolean =
        appOnScreen && downloadsTabSelected && !pageAbove

    /**
     * Number of failures to announce ("N échecs"): the rows reported since the user last looked at the Downloads tab that are still
     * failed (a retried one no longer counts). Zero removes the notification.
     */
    fun failedToAnnounce(reported: Set<Long>, statuses: Map<Long, DownloadStatus>): Int = reported.count { statuses[it] == DownloadStatus.FAILED }
}

// ------------------------------------------------------------------ quick settings tile

enum class TileKind { ACTIVE, PAUSED, WAITING, IDLE }

enum class TileAction { PAUSE_ALL, RESUME_ALL, OPEN_APP }

object TileLogic {
    fun kind(s: ComfortSnapshot): TileKind = when {
        s.busy && s.waitingForNetwork && s.active == 0 -> TileKind.WAITING
        s.busy -> TileKind.ACTIVE
        s.paused > 0 -> TileKind.PAUSED
        else -> TileKind.IDLE
    }

    /** The tile lights up only while something is running (or waiting its turn). */
    fun lit(kind: TileKind) = kind == TileKind.ACTIVE

    /** Tap: pause what runs, resume what was paused, and when there is nothing to toggle open the app. */
    fun action(s: ComfortSnapshot): TileAction = when (kind(s)) {
        TileKind.ACTIVE, TileKind.WAITING -> TileAction.PAUSE_ALL
        TileKind.PAUSED -> TileAction.RESUME_ALL
        TileKind.IDLE -> TileAction.OPEN_APP
    }
}

// ------------------------------------------------------------------ widget

enum class WidgetButton { PAUSE, RESUME, NONE }

/** What the widget shows, with the numbers already formatted (so that "did anything visible change?" is a plain equality). */
data class WidgetModel(
    val kind: TileKind,
    /** Active count (ACTIVE), paused count (PAUSED), 0 otherwise. */
    val count: Int,
    val speedText: String,
    val remainingText: String?,
    val button: WidgetButton,
)

object WidgetLogic {
    fun model(s: ComfortSnapshot): WidgetModel {
        val kind = TileLogic.kind(s)
        return when (kind) {
            TileKind.ACTIVE -> WidgetModel(
                kind, count = if (s.active > 0) s.active else s.queued, speedText = Format.speed(s.speed),
                remainingText = s.remainingBytes.takeIf { it > 0 }?.let { Format.size(it) }, button = WidgetButton.PAUSE,
            )
            TileKind.WAITING -> WidgetModel(kind, s.queued, "", s.remainingBytes.takeIf { it > 0 }?.let { Format.size(it) }, WidgetButton.PAUSE)
            TileKind.PAUSED -> WidgetModel(kind, s.paused, "", null, WidgetButton.RESUME)
            TileKind.IDLE -> WidgetModel(kind, 0, "", null, WidgetButton.NONE)
        }
    }
}

object WidgetToggle {
    /** The picture right after a tap on Pause / Resume (the real state follows within a second or two): the button flips at once. */
    fun expectedAfter(s: ComfortSnapshot, action: TileAction): ComfortSnapshot = when (action) {
        TileAction.PAUSE_ALL -> s.copy(active = 0, queued = 0, paused = s.paused + s.active + s.queued, speed = 0, waitingForNetwork = false)
        TileAction.RESUME_ALL -> s.copy(queued = s.queued + s.paused, paused = 0)
        TileAction.OPEN_APP -> s
    }
}

/** Keeps the widget from being redrawn more often than it is worth. */
object WidgetThrottle {
    /** Speed / remaining size drift constantly while a download runs: show them at most this often. */
    const val PROGRESS_MIN_MS = 5_000L
    /** A change of state (a download started, paused, finished) is shown at once, but a burst of them is merged. */
    const val STATE_MIN_MS = 1_000L

    private fun structure(m: WidgetModel) = m.copy(speedText = "", remainingText = null)

    /**
     * Milliseconds to wait before drawing [current], or null when nothing needs drawing: the picture is the same as [last], or only
     * numbers moved while nothing is running (they are not shown then). [lastAtMs] is when [last] was drawn.
     */
    fun delayMs(last: WidgetModel?, lastAtMs: Long, nowMs: Long, current: WidgetModel): Long? {
        if (last == null) return 0L
        if (last == current) return null
        val elapsed = (nowMs - lastAtMs).coerceAtLeast(0)
        val stateChanged = structure(last) != structure(current)
        return if (stateChanged) (STATE_MIN_MS - elapsed).coerceAtLeast(0) else (PROGRESS_MIN_MS - elapsed).coerceAtLeast(0)
    }
}

// ------------------------------------------------------------------ onboarding

/** The three pages and what the permission page shows. */
enum class NotifPermission { NOT_NEEDED, MISSING, GRANTED, DENIED }

object OnboardingLogic {
    /** Bump when the introduction changes enough to be shown again to everybody. */
    const val CURRENT_VERSION = 1
    const val PAGE_COUNT = 3

    fun shouldShow(seenVersion: Int): Boolean = seenVersion < CURRENT_VERSION

    fun permissionState(sdk: Int, granted: Boolean, askedAndRefused: Boolean): NotifPermission = when {
        sdk < 33 -> NotifPermission.NOT_NEEDED
        granted -> NotifPermission.GRANTED
        askedAndRefused -> NotifPermission.DENIED
        else -> NotifPermission.MISSING
    }

    fun isLast(page: Int) = page >= PAGE_COUNT - 1
    fun next(page: Int) = (page + 1).coerceAtMost(PAGE_COUNT - 1)
    fun previous(page: Int) = (page - 1).coerceAtLeast(0)
}

/**
 * Whether the introduction is on screen. Finishing or skipping it records the version (so it is never shown again at launch);
 * [reopen] shows it once more without changing what is recorded.
 */
class OnboardingState(private val readSeen: () -> Int, private val writeSeen: (Int) -> Unit) {
    private val _visible = kotlinx.coroutines.flow.MutableStateFlow(OnboardingLogic.shouldShow(readSeen()))
    val visible: kotlinx.coroutines.flow.StateFlow<Boolean> = _visible

    /** True when the introduction has not been completed yet (the notification question is then asked there, not at launch). */
    val pending: Boolean get() = OnboardingLogic.shouldShow(readSeen())

    fun finish() {
        if (OnboardingLogic.shouldShow(readSeen())) writeSeen(OnboardingLogic.CURRENT_VERSION)
        _visible.value = false
    }

    fun reopen() { _visible.value = true }

    /** Hides the introduction without recording it as seen (a shared link arrived on first launch: it comes back next time). */
    fun postpone() { _visible.value = false }
}

// ------------------------------------------------------------------ sharing the app

object ShareLogic {
    /** The public download page of every release (betas included: "latest" would skip the pre-releases); one constant for the link, the QR code and the update page. */
    const val RELEASES_URL = app.grappin.update.UpdateLogic.RELEASES_URL
    const val APK_MIME = "application/vnd.android.package-archive"
    const val SHARE_DIR = "share"

    /** Copies older than this are removed by the housekeeping. */
    const val KEEP_MS = 6L * 60 * 60 * 1000

    /** "Grappin-1.1.0-beta.2.apk": the version name with anything a file name should not hold ("+", spaces) replaced by "-". */
    fun apkFileName(versionName: String): String {
        val v = versionName.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-', '.').ifEmpty { "app" }
        return "Grappin-$v.apk"
    }

    /** A bundle install is split in several APKs: the base one alone would not install, so it cannot be shared as a file. */
    fun canShareAsFile(splitSourceDirs: Array<String>?): Boolean = splitSourceDirs.isNullOrEmpty()

    fun isExpired(ageMs: Long): Boolean = ageMs >= KEEP_MS

    fun linkMessage(pitch: String): String = pitch + "\n" + RELEASES_URL
}

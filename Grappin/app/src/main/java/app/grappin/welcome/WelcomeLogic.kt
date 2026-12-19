package app.grappin.welcome

import app.grappin.player.MediaKind
import app.grappin.player.MediaKinds
import app.grappin.player.ScanRow

// Pure decisions of the welcome pages (first launch, 4 screens). No Android types here: everything is unit-tested.

/** What to do about the welcome pages at launch. */
enum class FirstRun {
    /** A fresh install that never saw an introduction: shown, before anything else. */
    SHOW,
    /** Already finished or skipped. */
    DONE,
    /** An install updated from an earlier beta (it saw the old introduction): never forced, offered in Settings > About. */
    EXISTING_USER,
}

object WelcomeLogic {
    /** Bump when the pages change enough to be shown again to everybody. */
    const val CURRENT_VERSION = 1
    const val PAGE_COUNT = 4

    /** The last page: the phone summary. */
    const val SCAN_PAGE = PAGE_COUNT - 1

    /**
     * [welcomeSeen]: the version of these pages that was finished or skipped (0: never). [legacyIntroSeen]: the version of the older
     * three-page introduction (0: never), the only trace an earlier beta left: somebody who saw it is not a fresh install.
     */
    fun firstRun(welcomeSeen: Int, legacyIntroSeen: Int): FirstRun = when {
        welcomeSeen >= CURRENT_VERSION -> FirstRun.DONE
        legacyIntroSeen >= 1 -> FirstRun.EXISTING_USER
        else -> FirstRun.SHOW
    }

    fun isLast(page: Int) = page >= PAGE_COUNT - 1
}

/**
 * Where the person is in the pages. [done] is set when the pages end (last button, "Passer", or Back on the first page): the host then
 * records them as seen, so that leaving them never brings them back at the next launch.
 */
data class WelcomeNav(val page: Int = 0, val done: Boolean = false) {
    fun next(): WelcomeNav = when {
        done -> this
        WelcomeLogic.isLast(page) -> copy(done = true)
        else -> copy(page = page + 1)
    }

    /** Back: the previous page; on the first page it leaves (finished, not looping). */
    fun previous(): WelcomeNav = when {
        done -> this
        page <= 0 -> copy(done = true)
        else -> copy(page = page - 1)
    }

    /** "Passer": straight to the end of the pages, the phone summary included. */
    fun skip(): WelcomeNav = if (done) this else copy(done = true)

    /** A swipe landed on [target]. */
    fun settled(target: Int): WelcomeNav = if (done) this else copy(page = target.coerceIn(0, WelcomeLogic.PAGE_COUNT - 1))

    /** "Passer" is offered on every page but the last (it has its own button). */
    val canSkip: Boolean get() = !WelcomeLogic.isLast(page)
}

/** One picture of the phone summary: a file's thumbnail, or a generated cover from [seed]. */
data class SummaryCover(val location: String, val video: Boolean, val seed: String)

/** What the last page shows, from the question to the answer. */
sealed interface PhoneStep {
    /** The question: "Chercher sur ce téléphone" / "Pas maintenant". */
    data object Idle : PhoneStep
    /** The system permission dialog is up. */
    data object Asking : PhoneStep
    /** The permission is there, the scan runs (off the main thread). */
    data object Scanning : PhoneStep
    data class Found(val music: Int, val videos: Int, val covers: List<SummaryCover>) : PhoneStep
    /** Allowed and scanned, but nothing matched the filters. */
    data object Empty : PhoneStep
    /** The permission was refused. */
    data object Denied : PhoneStep
    /** "Pas maintenant". */
    data object Skipped : PhoneStep

    /** The neutral variant: no counts, "you can add your music later in Settings > Sources". */
    val isNeutral: Boolean get() = this is Denied || this is Skipped || this is Empty
}

object PhoneStepMachine {
    /** The page comes on screen: with the permission already there (a reopened presentation, a granted Settings) the summary starts alone. */
    fun enter(step: PhoneStep, granted: Boolean): PhoneStep = if (step is PhoneStep.Idle && granted) PhoneStep.Scanning else step

    /** "Chercher sur ce téléphone". */
    fun accept(step: PhoneStep, granted: Boolean): PhoneStep = when {
        step !is PhoneStep.Idle -> step
        granted -> PhoneStep.Scanning
        else -> PhoneStep.Asking
    }

    /** The answer of the system dialog. */
    fun permissionResult(step: PhoneStep, granted: Boolean): PhoneStep = if (step is PhoneStep.Asking) (if (granted) PhoneStep.Scanning else PhoneStep.Denied) else step

    /** The scan came back. */
    fun scanned(step: PhoneStep, music: Int, videos: Int, covers: List<SummaryCover>): PhoneStep =
        if (step !is PhoneStep.Scanning) step else if (music + videos <= 0) PhoneStep.Empty else PhoneStep.Found(music.coerceAtLeast(0), videos.coerceAtLeast(0), covers)

    /** "Pas maintenant". */
    fun skip(step: PhoneStep): PhoneStep = if (step is PhoneStep.Idle) PhoneStep.Skipped else step

    /** The permission was withdrawn while the page was open (Android settings): back to the question. */
    fun revoked(step: PhoneStep, granted: Boolean): PhoneStep = if (!granted && (step is PhoneStep.Scanning || step is PhoneStep.Found || step is PhoneStep.Empty)) PhoneStep.Idle else step

    // ---- rotation: the step is kept in a saveable list of strings.
    private const val SEP = '\u001F'

    fun encode(step: PhoneStep): List<String> = when (step) {
        PhoneStep.Idle -> listOf("idle")
        PhoneStep.Asking -> listOf("asking")
        PhoneStep.Scanning -> listOf("scanning")
        PhoneStep.Empty -> listOf("empty")
        PhoneStep.Denied -> listOf("denied")
        PhoneStep.Skipped -> listOf("skipped")
        is PhoneStep.Found -> listOf("found", step.music.toString(), step.videos.toString()) + step.covers.map { (if (it.video) "v" else "a") + SEP + it.location + SEP + it.seed }
    }

    fun decode(parts: List<String>): PhoneStep = when (parts.firstOrNull()) {
        "asking" -> PhoneStep.Asking
        "scanning" -> PhoneStep.Scanning
        "empty" -> PhoneStep.Empty
        "denied" -> PhoneStep.Denied
        "skipped" -> PhoneStep.Skipped
        "found" -> {
            val covers = parts.drop(3).mapNotNull { p ->
                val f = p.split(SEP, limit = 3)
                if (f.size == 3) SummaryCover(f[1], f[0] == "v", f[2]) else null
            }
            PhoneStep.Found(parts.getOrNull(1)?.toIntOrNull() ?: 0, parts.getOrNull(2)?.toIntOrNull() ?: 0, covers)
        }
        else -> PhoneStep.Idle
    }
}

object SummaryCovers {
    const val MAX = 6
    private const val MAX_VIDEOS = 2

    /**
     * Up to [MAX] pictures for the stack: the newest music (one per album, so the stack is not six times the same cover) and the newest
     * videos (two at most, when there are enough tracks), interleaved so that both kinds show.
     */
    fun pick(rows: List<ScanRow>): List<SummaryCover> {
        val newest = rows.sortedByDescending { it.addedSeconds }
        val videos = newest.filter { MediaKinds.of(it.name, it.mime) == MediaKind.VIDEO }
        val music = newest.filter { MediaKinds.of(it.name, it.mime) == MediaKind.AUDIO }
        val albums = LinkedHashMap<String, ScanRow>()
        for (r in music) albums.putIfAbsent((r.album ?: r.artist ?: r.name).lowercase().trim(), r)
        val tracks = albums.values.toMutableList()
        // Few albums: other tracks fill the stack rather than leave it short.
        if (tracks.size < MAX - MAX_VIDEOS) for (r in music) if (tracks.size < MAX - MAX_VIDEOS && r !in tracks) tracks += r
        // Two videos; more when there are not enough tracks to fill the stack.
        val v = videos.take(MAX_VIDEOS + (MAX - MAX_VIDEOS - tracks.size).coerceAtLeast(0))
        val t = tracks.take(MAX - v.size)
        val out = ArrayList<SummaryCover>()
        var ti = 0; var vi = 0
        // Music, music, video, music, music, video: the videos land among the tracks.
        while (ti < t.size || vi < v.size) {
            repeat(2) { if (ti < t.size) out += cover(t[ti++]) }
            if (vi < v.size) out += cover(v[vi++])
        }
        return out.take(MAX)
    }

    private fun cover(r: ScanRow): SummaryCover = SummaryCover(r.uri, MediaKinds.of(r.name, r.mime) == MediaKind.VIDEO, r.album ?: r.artist ?: r.name)
}

/** The types of the first page's pills, in order. */
enum class WelcomeType { MUSIC, VIDEOS, PODCASTS, RADIOS, BOOKS, NEWS }

object WelcomeTypes {
    private val BASE = listOf(WelcomeType.MUSIC, WelcomeType.VIDEOS, WelcomeType.PODCASTS, WelcomeType.RADIOS, WelcomeType.BOOKS)

    /** The pills of this build: the Explorer's types ([explorerKinds]: the names of its kind enum); "Actus" only when the Explorer has it. */
    fun of(explorerKinds: Collection<String>): List<WelcomeType> = if ("NEWS" in explorerKinds) BASE + WelcomeType.NEWS else BASE

    /** Read from the Explorer's enum at run time, so that the pills follow it without this page knowing about its changes. */
    val current: List<WelcomeType> get() = of(app.grappin.explorer.ExplorerKind.entries.map { it.name })
}

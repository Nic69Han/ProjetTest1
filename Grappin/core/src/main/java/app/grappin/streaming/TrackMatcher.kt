package app.grappin.streaming

import java.text.Normalizer
import kotlin.math.abs

/** Where a candidate version of a title was found. */
enum class SearchSource { YOUTUBE, SOUNDCLOUD }

/** One search result: a page the media engine can download from. */
data class SourceCandidate(
    val url: String,
    val title: String,
    /** Channel / uploader name. */
    val uploader: String?,
    val durationSec: Long?,
    val thumbnail: String? = null,
    val source: SearchSource = SearchSource.YOUTUBE,
    /**
     * True when this version is DRM-protected / subscription-only. It is kept and shown (never hidden), but it can never be downloaded
     * and is never proposed while an unprotected version exists. Grappin never tries to get around a protection.
     */
    val isProtected: Boolean = false,
)

/** [PROTECTED]: versions were found, but every one of them is protected, so none can be downloaded. */
enum class MatchState { MATCH, CHECK, NOT_FOUND, PROTECTED }

/** Why a candidate is "to check" (shown as the reason under the title). */
sealed interface CheckReason {
    /** The version lasts [foundSec] instead of [wantedSec]. */
    data class Duration(val foundSec: Long, val wantedSec: Long) : CheckReason
    /** The version is a live / remix / cover / ... one while the original is not. */
    data class Unwanted(val word: String) : CheckReason
    /** The version's duration is not known. */
    data object NoDuration : CheckReason
    /** The wanted title comes from a shared text (no duration to compare): a good match is still shown for the user to confirm. */
    data object Unverified : CheckReason
    /** The track list itself comes from another catalogue than the pasted link's: a good match is still shown for the user to confirm. */
    data object OtherCatalogue : CheckReason
    /** The title or the artist does not clearly match. */
    data object Similarity : CheckReason
}

data class ScoredCandidate(val candidate: SourceCandidate, val score: Int, val state: MatchState, val reason: CheckReason?, val durationDiffSec: Long?)

/**
 * The outcome for one wanted title: [best] is the proposed version (the first of [candidates]). Protected versions are kept in
 * [candidates] after the unprotected ones; [best] is protected only when nothing else was found (then [state] is PROTECTED).
 */
data class TrackMatch(
    val state: MatchState,
    val best: ScoredCandidate?,
    val candidates: List<ScoredCandidate>,
    /** True when every search failed (no network, engine not ready) rather than found nothing. */
    val failed: Boolean = false,
    /** True when nothing was found but at least one search failed: "not found" may be wrong, so it is not remembered. */
    val incomplete: Boolean = false,
) {
    val reason: CheckReason? get() = best?.reason
}

/**
 * Chooses, among the results of a search, the version of a wanted title that is most likely the right recording. Pure and unit-tested.
 *
 * A candidate scores up to 100: 40 for the title words found in the candidate's title, 20 for the artist found in the title or the channel
 * name, 30 for the duration (full marks within [DURATION_TOLERANCE_SEC] seconds), plus a boost for the " - Topic" channels (the audio
 * the labels deliver), for "Official Audio" and (smaller) "Official Video", minus a penalty for each live / remix / cover / slowed / sped up / 8D / karaoke /
 * instrumental version the original is not. MATCH needs a high score AND the right duration AND the artist; anything plausible
 * below that is CHECK (the user decides), the rest NOT_FOUND.
 */
object TrackMatcher {
    const val DURATION_TOLERANCE_SEC = 3L
    private const val MATCH_SCORE = 70
    private const val CHECK_SCORE = 35
    /** Longest duration of an ordinary song, used only for a title taken from a shared text (no duration). */
    private const val MAX_SONG_SEC = 600L

    /** Words that make a version a different recording; each is a penalty unless the original title has it too. */
    val UNWANTED = listOf(
        "live", "remix", "cover", "slowed", "sped up", "speed up", "8d", "karaoke", "instrumental", "nightcore", "mashup", "bass boosted",
    )

    private val UNWANTED_TOKENS = UNWANTED.flatMap { it.split(' ') }.toHashSet()

    /** Words that decorate a video title without being part of the song. */
    private val NOISE = setOf(
        "official", "audio", "video", "music", "lyrics", "lyric", "visualizer", "visualiser", "hd", "hq", "4k", "1080p", "topic", "provided",
        "youtube", "by", "remastered", "remaster", "explicit", "mv", "full", "version", "ft", "feat", "featuring", "with", "prod", "vevo", "the",
        "and", "x", "a", "of", "to", "in",
    )

    // ---------------------------------------------------------------- text helpers

    private val APOSTROPHES = Regex("""[\u0027\u2019\u2018\u02BC\u0060\u00B4\u2032]""")

    /** Lower case, accents removed, everything but letters and digits turned into single spaces. */
    fun normalize(s: String): String {
        val d = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("""\p{Mn}+"""), "")
        val sb = StringBuilder(d.length)
        for (ch in d) sb.append(if (Character.isLetterOrDigit(ch)) ch else ' ')
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }

    /**
     * [normalize] for comparing a wanted title with a video title: an apostrophe disappears instead of splitting the word, so that "Don't", "Don’t" and
     * "Dont" are the same word. ([normalize] itself keeps splitting at it: other code relies on "l'interview" giving "l interview".)
     */
    private fun fold(s: String): String = normalize(s.replace(APOSTROPHES, ""))

    private fun tokens(s: String): List<String> = fold(s).split(' ').filter { it.isNotEmpty() }

    private val FEAT_PAREN = Regex("""\s*[(\[]\s*(?:feat\.?|ft\.?|featuring|with)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    private val FEAT_TAIL = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE)
    private val EDITION_TAIL = Regex(
        """\s+-\s+(?:(?:\d{4}\s+)?(?:digital\s+)?remaster(?:ed)?(?:\s+\d{4}|\s+version)?|radio edit|single version|album version|mono|stereo|(?:\d{4}\s+)?mix)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val EDITION_PAREN = Regex("""\s*[(\[]\s*(?:\d{4}\s+)?(?:digital\s+)?remaster(?:ed)?(?:\s+\d{4}|\s+version)?\s*[)\]]""", RegexOption.IGNORE_CASE)

    /** The title without "(feat. X)" and "- Remastered 2011" decorations, which videos rarely repeat. */
    fun cleanTitle(title: String): String =
        title.replace(FEAT_PAREN, "").replace(EDITION_PAREN, "").replace(EDITION_TAIL, "").replace(FEAT_TAIL, "").trim().ifEmpty { title.trim() }

    private fun unwantedIn(text: String): List<String> {
        val padded = " ${fold(text)} "
        return UNWANTED.filter { padded.contains(" $it ") }
    }

    private val TOPIC = Regex("""\s*-\s*topic\s*$""", RegexOption.IGNORE_CASE)

    // ---------------------------------------------------------------- queries

    /** `ytsearch5:"Artist - Title"` as the media engine takes it. */
    fun youtubeQuery(track: StreamTrack, count: Int = 5): String = "ytsearch$count:\"${searchText(track, " - ")}\""

    fun soundCloudQuery(track: StreamTrack, count: Int = 3): String = "scsearch$count:${searchText(track, " ")}"

    /** The same search text as [youtubeQuery] / [soundCloudQuery], without the yt-dlp prefix (for the other search engines). */
    fun youtubeText(track: StreamTrack): String = "\"${searchText(track, " - ")}\""

    fun soundCloudText(track: StreamTrack): String = searchText(track, " ")

    private fun searchText(track: StreamTrack, sep: String): String {
        val artist = track.primaryArtist.replace('"', ' ').trim()
        val title = cleanTitle(track.title).replace('"', ' ').trim()
        return if (artist.isEmpty()) title else "$artist$sep$title"
    }

    // ---------------------------------------------------------------- scoring

    fun score(track: StreamTrack, c: SourceCandidate): ScoredCandidate {
        val wantedTitle = tokens(cleanTitle(track.title)).ifEmpty { tokens(track.title) }
        val candTitle = tokens(c.title)
        val uploader = c.uploader.orEmpty()
        val isTopic = TOPIC.containsMatchIn(uploader)
        val uploaderTokens = tokens(uploader.replace(TOPIC, ""))
        val haystack = (candTitle + uploaderTokens).toHashSet()

        val titleRecall = if (wantedTitle.isEmpty()) 0.0 else wantedTitle.count { it in candTitle.toHashSet() }.toDouble() / wantedTitle.size
        val artistTokens = track.artists.map { tokens(it) }.filter { it.isNotEmpty() }
        val artistScore = when {
            artistTokens.isEmpty() -> 0.5 // no artist to compare: neutral
            else -> {
                val first = artistTokens.first()
                val firstFrac = first.count { it in haystack }.toDouble() / first.size
                // Another credited artist found completely counts as well (the video may be filed under the featured artist).
                val other = artistTokens.drop(1).any { a -> a.all { it in haystack } }
                if (other) 1.0 else firstFrac
            }
        }

        val wantedSec = track.durationMs / 1000
        val diff: Long? = if (wantedSec > 0 && c.durationSec != null && c.durationSec > 0) abs(c.durationSec - wantedSec) else null
        val durationFactor = when {
            diff != null -> when { diff <= DURATION_TOLERANCE_SEC -> 1.0; diff <= 5 -> 0.6; diff <= 10 -> 0.3; diff <= 20 -> 0.1; else -> 0.0 }
            // Nothing to compare with. For a title taken from a shared text (always a single song) a song-length version is neutral and a very long one
            // (a mix, a full album) is not; any other title without a duration is judged as it always was.
            wantedSec <= 0 && track.fromShare -> when {
                c.durationSec == null || c.durationSec <= 0 -> 0.6
                c.durationSec > MAX_SONG_SEC * 2 -> 0.0
                c.durationSec > MAX_SONG_SEC -> 0.3
                else -> 0.6
            }
            wantedSec <= 0 -> 0.6
            else -> 0.35 // the version's duration is unknown
        }

        var score = 40 * titleRecall + 20 * artistScore + 30 * durationFactor
        val normTitle = fold(c.title)
        if (isTopic) score += 8
        if (normTitle.contains("official audio")) score += 4
        // A small nod to the artist's own video (not "unofficial video"), still below "Official Audio" and well below a " - Topic" upload.
        else if (" $normTitle ".let { it.contains(" official video ") || it.contains(" official music video ") }) score += 3
        val primary = artistTokens.firstOrNull()?.joinToString(" ")
        if (primary != null && fold(uploader.replace(TOPIC, "")).removeSuffix(" vevo") == primary) score += 4

        // Versions the original is not: judged on the candidate's title against the wanted title and album.
        val original = " ${fold(track.title)} ${fold(track.album.orEmpty())} "
        val unwanted = unwantedIn(c.title).filter { !original.contains(" $it ") }
        score -= 30 * unwanted.size.coerceAtMost(2)

        // Words of the video title that belong neither to the song, the artists nor the usual decoration.
        val known = (wantedTitle + artistTokens.flatten() + NOISE).toHashSet()
        val extra = candTitle.filter { it !in known && !it.all(Char::isDigit) && it !in UNWANTED_TOKENS }
        score -= (extra.size * 3).coerceAtMost(12)

        val rounded = score.toInt().coerceIn(0, 100)
        val durationOk = diff == null && wantedSec <= 0 || (diff != null && diff <= DURATION_TOLERANCE_SEC)
        // A title taken from a shared text has no duration: however well it fits, the user confirms it (never an automatic MATCH).
        val unconfirmed = (track.fromShare && diff == null) || track.otherCatalogue
        val state = when {
            rounded >= MATCH_SCORE && durationOk && !unconfirmed && titleRecall >= 0.75 && artistScore >= 0.5 && unwanted.isEmpty() -> MatchState.MATCH
            rounded >= CHECK_SCORE && titleRecall >= 0.5 -> MatchState.CHECK
            else -> MatchState.NOT_FOUND
        }
        val reason: CheckReason? = if (state != MatchState.CHECK) null else when {
            diff != null && diff > DURATION_TOLERANCE_SEC -> CheckReason.Duration(c.durationSec!!, wantedSec)
            unwanted.isNotEmpty() -> CheckReason.Unwanted(unwanted.first())
            wantedSec > 0 && diff == null -> CheckReason.NoDuration
            unconfirmed && rounded >= MATCH_SCORE && titleRecall >= 0.75 -> if (track.otherCatalogue) CheckReason.OtherCatalogue else CheckReason.Unverified
            else -> CheckReason.Similarity
        }
        return ScoredCandidate(c, rounded, state, reason, diff)
    }

    /** Scores [candidates] and orders them best first (MATCH before CHECK, then by score, then by closeness in duration). */
    fun evaluate(track: StreamTrack, candidates: List<SourceCandidate>): TrackMatch {
        val scored = candidates.distinctBy { it.url }.map { score(track, it) }
            // A protected version never comes before an unprotected one, whatever its score; a version that does not match at all comes
            // after both (a protected match then gives PROTECTED, not NOT_FOUND).
            .sortedWith(compareBy<ScoredCandidate> { it.state == MatchState.NOT_FOUND }.thenBy { it.candidate.isProtected }.thenBy { it.state.ordinal }.thenByDescending { it.score }
                // Equal scores: YouTube before SoundCloud, then the closest duration.
                .thenBy { it.candidate.source.ordinal }.thenBy { it.durationDiffSec ?: Long.MAX_VALUE })
        val best = scored.firstOrNull()
        val state = when {
            best == null -> MatchState.NOT_FOUND
            best.state == MatchState.NOT_FOUND -> MatchState.NOT_FOUND
            best.candidate.isProtected -> MatchState.PROTECTED
            else -> best.state
        }
        return TrackMatch(state, best.takeIf { state != MatchState.NOT_FOUND }, scored.filter { it.state != MatchState.NOT_FOUND })
    }

    /** "3:51" or "1:02:03". */
    fun formatDuration(sec: Long): String {
        val s = sec.coerceAtLeast(0)
        val h = s / 3600
        val m = s % 3600 / 60
        val r = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
    }
}

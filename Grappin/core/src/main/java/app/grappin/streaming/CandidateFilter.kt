package app.grappin.streaming

import org.json.JSONObject

/**
 * Tells the versions of a title that can never be downloaded. Grappin never tries to get around a protection: a protected version is
 * shown (flagged, with a lock) but never proposed while another exists and never selectable for download, and when one is met at
 * download time the next unprotected version is tried (see [DrmFallback]).
 *
 * What yt-dlp exposes (checked in its sources): `has_drm` on a format (true, or "maybe" for some HLS formats), `_has_drm` on an info
 * dict, and an empty `formats` list on a full (not flat) info dict when every stream is encrypted. A flat search entry of SoundCloud
 * carries none of these, nor `policy`; the `policy` / `monetization_model` values below are checked defensively when an entry has them
 * and the real check of a SoundCloud candidate is [TrackSearch.isProtected].
 */
object CandidateFilter {
    /** SoundCloud `policy` values of a track that cannot be played in full without a subscription (or at all). */
    private val BLOCKED_POLICIES = setOf("BLOCK", "SNIP")

    /** SoundCloud `monetization_model` values of subscription-only tracks (Go / Go+). */
    private val PREMIUM_MODELS = setOf("SUB_HIGH_TIER", "SUB_MID_TIER")

    /** True for a `has_drm`-style value: true, "maybe" / "true" / "yes". */
    private fun truthy(v: Any?): Boolean = when (v) {
        null, JSONObject.NULL -> false
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v.isNotBlank() && !v.equals("false", true) && !v.equals("no", true) && v != "0"
        else -> false
    }

    /** True when the entry / info dict [o] describes a version that cannot be downloaded because of DRM or a subscription-only policy. */
    fun isProtected(o: JSONObject): Boolean {
        if (truthy(o.opt("has_drm")) || truthy(o.opt("_has_drm"))) return true
        val policy = o.optString("policy", "").uppercase()
        if (policy in BLOCKED_POLICIES) return true
        val model = o.optString("monetization_model", "").uppercase()
        if (model in PREMIUM_MODELS) return true
        // A full info dict whose every format is protected (yt-dlp drops such formats itself unless asked not to).
        val formats = o.optJSONArray("formats")
        if (formats != null && formats.length() > 0) {
            var all = true
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i)
                if (f == null || !truthy(f.opt("has_drm"))) { all = false; break }
            }
            if (all) return true
        }
        return false
    }
}

/** What to do when a download from a streaming link fails because the chosen version is protected. Pure and unit-tested. */
object DrmFallback {
    /** Most alternatives kept with a queued item. */
    const val MAX_ALTERNATES = 3

    /** The address to try next: the first of [alternates] that is not [current]; null when there is none (or no list was kept). */
    fun next(alternates: List<String>?, current: String): String? = alternates?.firstOrNull { it.isNotBlank() && it != current }

    /** The alternatives left once [used] is the version being tried: [alternates] without it and without [current]. */
    fun remaining(alternates: List<String>?, current: String, used: String): List<String> =
        alternates.orEmpty().filter { it != used && it != current }

    /** The other versions of a row, best first, YouTube before SoundCloud on equal footing, as kept with the queued item. */
    fun alternatesFor(row: StreamRow): List<String> {
        val chosen = row.version?.candidate?.url ?: return emptyList()
        // A protected version is never kept as a fallback: it would only fail again.
        val others = row.match?.candidates.orEmpty().filter { it.candidate.url != chosen && !it.candidate.isProtected }
        return others.map { it.candidate.url }.distinct().take(MAX_ALTERNATES)
    }
}

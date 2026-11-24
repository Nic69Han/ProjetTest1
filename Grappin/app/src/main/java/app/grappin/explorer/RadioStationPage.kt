package app.grappin.explorer

import app.grappin.discover.RadioFlags
import app.grappin.discover.RadioStation

/** The song a live station says it plays now (its ICY metadata): [artist] is null when the stream gives one text only. */
data class RadioTrack(val artist: String?, val title: String)

/** What the card "En ce moment" of the station page shows. */
enum class RadioNowCard {
    /** Never available for this station (or it does not play): no card. */
    HIDDEN,
    /** The artist and the title. */
    TRACK,
    /** The stream gave a track before and says nothing now (an ad break, a jingle): "—". */
    DASH,
}

/** The station page and the player's line for a live radio, from what the stream says. Pure, unit-tested. */
object RadioNow {
    /** Texts a station sends when it has nothing to say: they are not songs. */
    private val EMPTY = setOf("-", "--", "—", "unknown", "n/a", "none", "null", "live", "...", "..")
    private val EDGES = Regex("""^(?:[\-–—|:·•]+\s+)+|(?:\s+[\-–—|:·•]+)+$""")
    private const val MAX_LENGTH = 160

    /**
     * The track of an ICY title ("Nick Drake - Pink Moon"): split at the first " - ". Null for a blank text, a placeholder, or the station's own
     * name (many stations repeat it between songs).
     */
    fun parse(raw: String?, stationName: String = ""): RadioTrack? {
        // "Station Name - " or " - Title" (a half-filled field): the dangling separator is dropped; an endless text is cut.
        var t = raw?.replace(Regex("""\s+"""), " ")?.trim()?.replace(EDGES, "")?.trim().orEmpty()
        if (t.length > MAX_LENGTH) t = t.take(MAX_LENGTH).trimEnd() + "…"
        if (t.length < 2 || t.lowercase() in EMPTY) return null
        if (stationName.isNotBlank() && t.equals(stationName.trim(), ignoreCase = true)) return null
        val i = t.indexOf(" - ")
        if (i <= 0 || i + 3 >= t.length) return RadioTrack(null, t)
        val artist = t.substring(0, i).trim()
        val title = t.substring(i + 3).trim()
        return if (artist.isEmpty() || title.isEmpty()) RadioTrack(null, t) else RadioTrack(artist, title)
    }

    /** The one line the mini-player shows under the station's name: "Nick Drake · Pink Moon", or the title alone. */
    fun line(track: RadioTrack?): String? = track?.let { listOfNotNull(it.artist, it.title).joinToString(" · ") }

    /** The card: the track when there is one; "—" when one was seen before for this station; hidden otherwise. */
    fun card(track: RadioTrack?, seenBefore: Boolean): RadioNowCard = when {
        track != null -> RadioNowCard.TRACK
        seenBefore -> RadioNowCard.DASH
        else -> RadioNowCard.HIDDEN
    }

    /**
     * "🇫🇷 France · Éclectique · 128 kbps · MP3": the line under the name on the station page. [country] and [genre] are already in the person's
     * language; a missing part is left out.
     */
    fun headerLine(s: RadioStation, country: String?, genre: String?): String {
        val flag = RadioFlags.emoji(s.countryCode)
        val place = listOfNotNull(flag.takeIf { it.isNotEmpty() }, country?.takeIf { it.isNotBlank() }).joinToString(" ")
        val codec = (if (s.hls) "HLS" else s.codec)?.trim()?.takeIf { it.isNotEmpty() && !it.equals("unknown", true) }?.uppercase()
        return listOfNotNull(place.takeIf { it.isNotEmpty() }, genre?.takeIf { it.isNotBlank() }, s.bitrate.takeIf { it > 0 }?.let { "$it kbps" }, codec).joinToString(" · ")
    }
}

/** What the page of one station shows, from the station and what the player says. */
data class StationPageState(
    val station: RadioStation,
    /** The station is the one loaded in the player (playing or paused). */
    val current: Boolean,
    val playing: Boolean,
    val favorite: Boolean,
    val track: RadioTrack?,
    val card: RadioNowCard,
    /** The primary button: pause while it plays, else listen. */
    val showsPause: Boolean,
) {
    companion object {
        fun of(s: RadioStation, pb: ExplorerPlayback, favorite: Boolean, seenBefore: Boolean): StationPageState {
            val mark = ExplorerNowPlaying.radioMarkOf(s, pb)
            val current = mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED
            val track = if (current) RadioNow.parse(pb.liveTrack, s.name) else null
            return StationPageState(s, current, mark == ExplorerMark.PLAYING, favorite, track, if (current) RadioNow.card(track, seenBefore) else RadioNowCard.HIDDEN, mark == ExplorerMark.PLAYING)
        }
    }
}

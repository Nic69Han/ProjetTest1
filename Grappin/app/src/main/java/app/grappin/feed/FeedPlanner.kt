package app.grappin.feed

import app.grappin.dupes.UrlNormalizer
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ResultLanguage
import app.grappin.explorer.SeededShuffle
import app.grappin.streaming.StreamTrack
import app.grappin.streaming.TrackMatcher
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Makes the cards from what the sources give. Pure: no network, no file, no Android. */
object FeedItems {
    /** The card of a video found online. Its id is the normalised address (every form of a YouTube link is one video). */
    fun video(r: ExplorerResult): FeedItem = FeedItem(
        id = UrlNormalizer.normalize(r.url), kind = FeedKind.VIDEO, title = r.title, subtitle = r.subtitle.orEmpty(), coverUrl = r.coverUrl, url = r.url.trim(),
        durationSec = r.durationSec, language = ResultLanguage.of(r), live = r.live,
    )

    /** The card of a song of a chart (public metadata): the sound is found later, on a source the app already plays from. */
    fun song(t: StreamTrack): FeedItem = FeedItem(
        id = songKey(t.title, t.primaryArtist), kind = FeedKind.MUSIC, title = t.title, subtitle = t.artist, coverUrl = t.coverUrl,
        durationSec = t.durationMs.takeIf { it > 0 }?.let { it / 1000 }, track = t,
    )

    /** The card of a song, a video or a clip that is already on the phone. */
    fun localMusic(location: String, title: String, artist: String, durationMs: Long, cover: String?, mediaId: Long?): FeedItem = FeedItem(
        id = songKey(title, artist), kind = FeedKind.MUSIC, title = title, subtitle = artist, coverUrl = cover, durationSec = durationMs.takeIf { it > 0 }?.let { it / 1000 },
        local = true, location = location, mediaId = mediaId,
        track = StreamTrack(title = title, artists = listOfNotNull(artist.ifBlank { null }), durationMs = durationMs, coverUrl = cover),
    )

    fun localVideo(location: String, title: String, channel: String, durationMs: Long, cover: String?, mediaId: Long?): FeedItem = FeedItem(
        id = "local:$location", kind = FeedKind.VIDEO, title = title, subtitle = channel, coverUrl = cover, durationSec = durationMs.takeIf { it > 0 }?.let { it / 1000 },
        local = true, location = location, mediaId = mediaId,
    )

    fun memory(location: String, title: String, memory: FeedMemory): FeedItem = FeedItem(
        id = "memory:$location", kind = FeedKind.MEMORY, title = title, subtitle = memory.place, local = true, location = location, memory = memory,
    )

    /** One song, whichever list it comes from (the charts, the library). */
    fun songKey(title: String, artist: String): String = "song:" + TrackMatcher.normalize(TrackMatcher.cleanTitle(title)) + "|" + TrackMatcher.normalize(artist)
}

/** A photo or a clip of the library, as the planner sees it. */
data class MemorySource(val location: String, val title: String, val isVideo: Boolean, val takenMs: Long, val durationMs: Long, val folder: String)

/** A song of the library, as the planner sees it (the background of a memory). */
data class MusicSource(val location: String, val title: String, val artist: String, val durationMs: Long, val mediaId: Long?, val favourite: Boolean)

/**
 * The feed's choices: what is eligible, how it is ordered and how the kinds are mixed. Everything here is pure and unit-tested; the sources (the
 * extractor, the charts, the library) only fill [FeedPools].
 */
object FeedPlanner {
    /** A video of the feed is at most this long. */
    const val MAX_VIDEO_SEC = 90L
    /** The items asked for at a time. */
    const val PAGE = 20
    /** How many items ahead of the one on screen are prepared (their address found, their cover loaded). */
    const val PREFETCH = 3
    /** The pictures of the feed stay this long on screen before the line starts again. */
    const val PHOTO_MS = 6_000L
    /** The part of the top of a source's page that the day's mix shuffles (the first ones: what the platform ranks first stays near the top). */
    const val SLICE = 20

    /** The mix of the "All" chip: three videos, two songs, one memory, again and again. */
    val RATIO: List<FeedKind> = listOf(FeedKind.VIDEO, FeedKind.VIDEO, FeedKind.VIDEO, FeedKind.MUSIC, FeedKind.MUSIC, FeedKind.MEMORY)

    /** A short video that may be shown: not a broadcast, not protected, 1 to 90 seconds (an unknown length is not short). */
    fun eligibleVideo(i: FeedItem): Boolean =
        i.kind == FeedKind.VIDEO && !i.live && !i.protectedMedia && i.durationSec != null && i.durationSec in 1..MAX_VIDEO_SEC

    fun eligibleMusic(i: FeedItem): Boolean = i.kind == FeedKind.MUSIC && !i.protectedMedia && i.title.isNotBlank()

    fun eligibleMemory(i: FeedItem): Boolean = i.kind == FeedKind.MEMORY && !i.location.isNullOrBlank()

    /** [list] with the places already seen in this session and the repeats taken out (the first of two cards with the same id stays). */
    fun fresh(list: List<FeedItem>, seen: Set<String>): List<FeedItem> {
        val out = ArrayList<FeedItem>(list.size)
        val taken = HashSet<String>()
        for (i in list) if (i.id !in seen && taken.add(i.id)) out += i
        return out
    }

    /** The items in [wanted]'s language first, then those that tell none, then the others; each group keeps its order. */
    fun languageFirst(list: List<FeedItem>, wanted: String?): List<FeedItem> =
        if (wanted.isNullOrBlank()) list else list.sortedBy { ResultLanguage.tier(it.language, wanted) }

    private fun seed(epochDay: Long, vararg parts: Any?) = SeededShuffle.seedOf(epochDay, *parts)

    /** The videos of the feed: eligible, new, the top of the page mixed by the day, then the language of the app first. */
    fun videos(candidates: List<FeedItem>, language: String?, seen: Set<String>, epochDay: Long, salt: Int = 0): List<FeedItem> {
        val ok = fresh(candidates.filter(::eligibleVideo), seen)
        return languageFirst(SeededShuffle.topSlice(ok, seed(epochDay, "feed-video", salt), SLICE), language)
    }

    fun music(candidates: List<FeedItem>, seen: Set<String>, epochDay: Long, salt: Int = 0): List<FeedItem> =
        SeededShuffle.topSlice(fresh(candidates.filter(::eligibleMusic), seen), seed(epochDay, "feed-music", salt), SLICE)

    /**
     * The memories: those taken around this date in an earlier year first ("on this day"), then the others, each group mixed by the day. Each memory
     * with a photo is given a song of the library for background (see [pickBackground]), the same one for the whole day.
     */
    fun memories(
        photos: List<MemorySource>, songs: List<MusicSource>, seen: Set<String>, epochDay: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault(), salt: Int = 0,
    ): List<FeedItem> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val (onThisDay, others) = photos.filter { it.location.isNotBlank() }.distinctBy { it.location }.partition { onThisDay(it.takenMs, today, zone) }
        val ordered = SeededShuffle.topSlice(onThisDay, seed(epochDay, "feed-memory-a", salt), SLICE) + SeededShuffle.topSlice(others, seed(epochDay, "feed-memory-b", salt), SLICE)
        var last: String? = null
        val out = ArrayList<FeedItem>()
        for (p in ordered) {
            val id = "memory:${p.location}"
            if (id in seen) continue
            val music = if (p.isVideo) null else pickBackground(p.location, songs, epochDay, last)
            if (music != null) last = music.location
            out += FeedItems.memory(p.location, p.title, FeedMemory(p.isVideo, p.takenMs, p.folder, music))
        }
        return out
    }

    /** True when [takenMs] is within a week of today's date in an earlier year. */
    fun onThisDay(takenMs: Long, today: LocalDate, zone: ZoneId): Boolean {
        val d = Instant.ofEpochMilli(takenMs).atZone(zone).toLocalDate()
        if (d.year >= today.year) return false
        val sameDay = runCatching { d.withYear(today.year) }.getOrElse { d.withYear(today.year).withDayOfMonth(28) }
        return kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(sameDay, today)) <= 7
    }

    /**
     * The song under a photo: the person's favourites when there are some, else any song of the library; the choice depends on the photo and the day only (the
     * same photo has the same song all day), and never repeats [avoid] (the song of the photo before) when there is another one.
     */
    fun pickBackground(photoKey: String, songs: List<MusicSource>, epochDay: Long, avoid: String? = null): FeedMusicRef? {
        val pool = songs.filter { it.favourite }.ifEmpty { songs }
        if (pool.isEmpty()) return null
        val pick = ((SeededShuffle.seedOf(epochDay, "bg", photoKey) ushr 1) % pool.size).toInt()
        var s = pool[pick]
        if (s.location == avoid && pool.size > 1) s = pool[(pick + 1) % pool.size]
        return FeedMusicRef(s.location, s.title, s.artist, s.durationMs, s.mediaId)
    }

    /**
     * The next [count] cards for [chip]: videos, songs or memories alone, or ("All") the mix in the ratio 3 : 2 : 1. A kind that has run out is skipped,
     * the others go on. [seen] and the repeats are left out; the pools are taken as they are (see [videos], [music] and [memories]).
     */
    fun plan(chip: FeedChip, pools: FeedPools, seen: Set<String>, count: Int = PAGE): List<FeedItem> {
        val queues = FeedKind.entries.associateWith { k -> if (k in chip.kinds) ArrayDeque(fresh(pools.of(k), seen)) else ArrayDeque() }
        val out = ArrayList<FeedItem>(count)
        val taken = HashSet<String>()
        var slot = 0
        while (out.size < count && queues.values.any { it.isNotEmpty() }) {
            val wanted = RATIO[slot % RATIO.size]
            slot++
            // The turn of a kind that has run out goes to the next one that has something.
            val kind = (0 until FeedKind.entries.size).map { FeedKind.entries[(wanted.ordinal + it) % FeedKind.entries.size] }.firstOrNull { queues.getValue(it).isNotEmpty() } ?: break
            val item = queues.getValue(kind).removeFirst()
            if (taken.add(item.id)) out += item
        }
        return out
    }
}

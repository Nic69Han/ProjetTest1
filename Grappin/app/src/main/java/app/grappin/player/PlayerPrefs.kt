package app.grappin.player

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Player preferences (Settings > Player and the choices made in the player itself). Kept apart from [app.grappin.data.AppSettings]. */
data class PlayerPrefs(
    /** When the queue ends, go on with the rest of the library. */
    val continuous: Boolean = true,
    /** Keep playing the audio of a video when the app is in the background. */
    val backgroundVideoAudio: Boolean = true,
    /** A video goes on as sound only while the screen is off (see [VideoAudioMode]). */
    val audioOnScreenOff: Boolean = true,
    val resume: Boolean = true,
    val defaultSpeed: Float = 1f,
    /** The speed videos and podcasts start at: the last one chosen for that kind (see [SpeedMemory]). */
    val videoSpeed: Float = 1f,
    val podcastSpeed: Float = 1f,
    /** "Automatic mini window": a video that plays goes on in a small window when the app is left. */
    val pip: Boolean = true,
    /** "Skip intro" button over a video whose chapters name its opening (see [SkipIntro]). */
    val skipIntro: Boolean = true,
    /** How the subtitles look and which language is switched on (see [SubtitleSelection]). */
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    val subtitleLang: String = SubtitleSelection.AUTO,
    /** Keep the screen on while a video plays (see [KeepAwake]). */
    val keepScreenOn: Boolean = true,
    val seekSeconds: Int = 10,
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.OFF,
    val eq: EqSettings = EqSettings(),
    // Library view
    /** The tab of the library tab, remembered across launches. */
    val tab: LibraryTab = LibraryTab.MUSIC,
    /** Music order and grouping (see [MusicSortChoice]) and the order of the videos. */
    val sort: LibrarySort = LibrarySort.RELEASE_DATE,
    val groupBy: LibraryGroupBy = LibraryGroupBy.NONE,
    val videoSort: LibrarySort = LibrarySort.RELEASE_DATE,
    /** The music / video order the other way round (oldest first, Z to A...), remembered per type. */
    val musicReversed: Boolean = false,
    val videoReversed: Boolean = false,
    /** The "Tout / Grappin / Téléphone" chip of the music, videos and photos pages. */
    val origin: app.grappin.phone.OriginFilter = app.grappin.phone.OriginFilter.ALL,
    // Streaming
    /** Stream only on Wi-Fi (or Ethernet); on mobile data the first stream asks. */
    val streamWifiOnly: Boolean = true,
    /** An item streamed to the end twice within a week is downloaded by itself (off unless the person turns it on). */
    val autoKeep: Boolean = false,
    /** Limit of the temporary stream cache (one of [StreamCachePolicy.LIMIT_CHOICES_MB]). */
    val streamCacheMb: Int = StreamCachePolicy.DEFAULT_MB,
    /** The "Shared" playlist the shared links go to (0: not made yet). */
    val sharedPlaylistId: Long = 0,
    /** The playlist the "+" of the player used last (0: none). */
    val lastPlaylistId: Long = 0,
    // Feed
    /** The vertical feed: its tile on the home page and its entry (Settings > Player). */
    val feedEnabled: Boolean = true,
    /** The feed also streams on mobile data (off: Wi-Fi only, whatever the streaming setting says). */
    val feedMobileData: Boolean = false,
    /** The feed was opened at least once: only then may the home page prepare its first cards ahead (see FeedController.warm). Not a setting. */
    val feedUsed: Boolean = false,
) {
    val seekMs: Long get() = seekSeconds * 1000L
    val musicChoice: MusicSortChoice get() = MusicSortChoice.of(sort, groupBy)

    /** The query of the music or the video list (whatever tab is open). */
    fun queryFor(video: Boolean, search: String = "") =
        if (video) LibraryQuery(LibraryFilter.VIDEOS, search, videoSort, LibraryGroupBy.NONE, origin, videoReversed)
        else LibraryQuery(LibraryFilter.MUSIC, search, LibraryPrefsRules.sanitize(sort, groupBy).first, groupBy, origin, musicReversed)

    /** The query of what the open tab shows; the lists tab has no list of its own and counts as music. */
    fun libraryQuery(search: String = "") = queryFor(tab == LibraryTab.VIDEOS, search)

    companion object { val SEEK_CHOICES = listOf(5, 10, 15, 30) }
}

/** Rules for stored library preferences. */
object LibraryPrefsRules {
    /**
     * An old "sort by package" without grouping has no entry in the sort menu any more: it becomes "recent" so the menu shows what is applied.
     * (With a grouping on, the stored sort only orders the items inside the groups and stays.)
     */
    fun sanitize(sort: LibrarySort, groupBy: LibraryGroupBy): Pair<LibrarySort, LibraryGroupBy> =
        if (sort == LibrarySort.PACKAGE && groupBy == LibraryGroupBy.NONE) LibrarySort.DATE_ADDED to groupBy else sort to groupBy

    /**
     * The first view of the music and the videos is the release date. A person who has never chosen an order since that existed ([chose] false) and
     * whose stored order is the old default ("recent") lands on it; once they pick an order (any), it is kept as it is.
     */
    fun releaseDefault(stored: LibrarySort, chose: Boolean): LibrarySort = if (!chose && stored == LibrarySort.DATE_ADDED) LibrarySort.RELEASE_DATE else stored
}

object PlayerPrefsReset {
    /** Settings > Player "reset": the settings of that page only, not shuffle / repeat / library view / equalizer. */
    fun page(p: PlayerPrefs): PlayerPrefs {
        val d = PlayerPrefs()
        return p.copy(continuous = d.continuous, backgroundVideoAudio = d.backgroundVideoAudio, audioOnScreenOff = d.audioOnScreenOff, resume = d.resume, defaultSpeed = d.defaultSpeed, pip = d.pip, skipIntro = d.skipIntro, keepScreenOn = d.keepScreenOn, seekSeconds = d.seekSeconds,
            streamWifiOnly = d.streamWifiOnly, autoKeep = d.autoKeep, streamCacheMb = d.streamCacheMb, feedEnabled = d.feedEnabled, feedMobileData = d.feedMobileData)
    }
}

/** One-time changes to stored player preferences, each run once per install (a flag remembers it) before the first read. */
object PlayerPrefsUpgrades {
    /**
     * "Keep what I replay" became off by default; it used to be on, and any change on the player page stored it as on. Turned off once for
     * everybody (new installs included, where it is off anyway); after that the flag is set and the person's own choice is never touched again.
     */
    const val AUTO_KEEP_OFF_V1 = "autoKeepOffV1"

    fun apply(prefs: android.content.SharedPreferences) {
        if (prefs.getBoolean(AUTO_KEEP_OFF_V1, false)) return
        // apply (no disk wait here): the value and the flag go in one edit, and any later save writes the whole map, flag included,
        // so a re-enable can never be written without the flag. If the app dies before the write, the next launch simply does it again.
        prefs.edit().putBoolean("autoKeep", false).putBoolean(AUTO_KEEP_OFF_V1, true).apply()
    }
}

class PlayerPrefsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("player", Context.MODE_PRIVATE)

    init { PlayerPrefsUpgrades.apply(prefs) }

    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<PlayerPrefs> = _flow.asStateFlow()
    val current: PlayerPrefs get() = _flow.value
    private val _playback = MutableStateFlow(_flow.value.toPlayback())
    /** The part of the preferences the playback session reads (see [PlaybackPrefs]). */
    val playback: StateFlow<PlaybackPrefs> = _playback.asStateFlow()

    private fun <E : Enum<E>> parse(values: Array<E>, key: String, default: E): E = values.firstOrNull { it.name == prefs.getString(key, null) } ?: default

    private fun load(): PlayerPrefs {
        val p = loadRaw()
        val (sort, group) = LibraryPrefsRules.sanitize(p.sort, p.groupBy)
        return p.copy(sort = sort, groupBy = group)
    }

    private fun loadRaw() = PlayerPrefs(
        continuous = prefs.getBoolean("continuous", true),
        backgroundVideoAudio = prefs.getBoolean("bgVideoAudio", true),
        audioOnScreenOff = prefs.getBoolean("audioScreenOff", true),
        resume = prefs.getBoolean("resume", true),
        defaultSpeed = PlaybackSpeeds.clamp(prefs.getFloat("defaultSpeed", 1f)),
        videoSpeed = PlaybackSpeeds.clamp(prefs.getFloat("videoSpeed", 1f)),
        podcastSpeed = PlaybackSpeeds.clamp(prefs.getFloat("podcastSpeed", 1f)),
        pip = prefs.getBoolean("pip", true),
        skipIntro = prefs.getBoolean("skipIntro", true),
        subtitleStyle = SubtitleStyle.decode(prefs.getString("subStyle", null)),
        subtitleLang = prefs.getString("subLang", SubtitleSelection.AUTO) ?: SubtitleSelection.AUTO,
        keepScreenOn = prefs.getBoolean("keepScreenOn", true),
        seekSeconds = prefs.getInt("seekSeconds", 10).let { if (it in PlayerPrefs.SEEK_CHOICES) it else 10 },
        shuffle = prefs.getBoolean("shuffle", false),
        repeat = parse(Repeat.entries.toTypedArray(), "repeat", Repeat.OFF),
        eq = EqSettings(
            enabled = prefs.getBoolean("eqOn", false),
            preset = prefs.getString("eqPreset", EqPresets.FLAT) ?: EqPresets.FLAT,
            levelsMb = (prefs.getString("eqLevels", "") ?: "").split(',').mapNotNull { it.trim().toIntOrNull() },
        ),
        // The tab replaces the old All / Videos / Music filter: someone who had Videos selected lands on the Videos tab.
        tab = parse(LibraryTab.entries.toTypedArray(), "libTab", if (prefs.getString("libFilter", null) == "VIDEOS") LibraryTab.VIDEOS else LibraryTab.MUSIC),
        sort = LibraryPrefsRules.releaseDefault(parse(LibrarySort.entries.toTypedArray(), "libSort", LibrarySort.RELEASE_DATE), prefs.getBoolean("libSortChosen", false)),
        // The old "group by package" switch became the "by folder" grouping.
        groupBy = parse(LibraryGroupBy.entries.toTypedArray(), "libGroupBy", if (prefs.getBoolean("libGroup", false)) LibraryGroupBy.FOLDER else LibraryGroupBy.NONE),
        videoSort = LibraryPrefsRules.releaseDefault(parse(LibrarySort.entries.toTypedArray(), "libVideoSort", LibrarySort.RELEASE_DATE), prefs.getBoolean("libSortChosen", false))
            .let { if (it in VideoSorts) it else LibrarySort.RELEASE_DATE },
        musicReversed = prefs.getBoolean("libMusicReversed", false),
        videoReversed = prefs.getBoolean("libVideoReversed", false),
        origin = parse(app.grappin.phone.OriginFilter.entries.toTypedArray(), "libOrigin", app.grappin.phone.OriginFilter.ALL),
        streamWifiOnly = prefs.getBoolean("streamWifiOnly", true),
        autoKeep = prefs.getBoolean("autoKeep", false),
        streamCacheMb = StreamCachePolicy.normalizeMb(prefs.getInt("streamCacheMb", StreamCachePolicy.DEFAULT_MB)),
        sharedPlaylistId = prefs.getLong("sharedPlaylistId", 0L),
        lastPlaylistId = prefs.getLong("lastPlaylistId", 0L),
        feedEnabled = prefs.getBoolean("feedEnabled", true),
        feedMobileData = prefs.getBoolean("feedMobileData", false),
        feedUsed = prefs.getBoolean("feedUsed", false),
    )

    fun update(block: (PlayerPrefs) -> PlayerPrefs) {
        val n = block(_flow.value)
        prefs.edit()
            .putBoolean("continuous", n.continuous).putBoolean("bgVideoAudio", n.backgroundVideoAudio).putBoolean("audioScreenOff", n.audioOnScreenOff).putBoolean("resume", n.resume)
            .putFloat("defaultSpeed", PlaybackSpeeds.clamp(n.defaultSpeed)).putFloat("videoSpeed", PlaybackSpeeds.clamp(n.videoSpeed)).putFloat("podcastSpeed", PlaybackSpeeds.clamp(n.podcastSpeed))
            .putBoolean("pip", n.pip).putBoolean("skipIntro", n.skipIntro).putString("subStyle", n.subtitleStyle.encode()).putString("subLang", n.subtitleLang).putBoolean("keepScreenOn", n.keepScreenOn).putInt("seekSeconds", n.seekSeconds)
            .putBoolean("shuffle", n.shuffle).putString("repeat", n.repeat.name)
            .putBoolean("eqOn", n.eq.enabled).putString("eqPreset", n.eq.preset).putString("eqLevels", n.eq.levelsMb.joinToString(","))
            .putString("libTab", n.tab.name).putString("libSort", n.sort.name).putString("libGroupBy", n.groupBy.name).putString("libVideoSort", n.videoSort.name).putString("libOrigin", n.origin.name)
            .putBoolean("libSortChosen", true).putBoolean("libMusicReversed", n.musicReversed).putBoolean("libVideoReversed", n.videoReversed)
            .putBoolean("streamWifiOnly", n.streamWifiOnly).putBoolean("autoKeep", n.autoKeep).putInt("streamCacheMb", StreamCachePolicy.normalizeMb(n.streamCacheMb))
            .putLong("sharedPlaylistId", n.sharedPlaylistId).putLong("lastPlaylistId", n.lastPlaylistId)
            .putBoolean("feedEnabled", n.feedEnabled).putBoolean("feedMobileData", n.feedMobileData).putBoolean("feedUsed", n.feedUsed)
            .apply()
        _flow.value = load()
        _playback.value = _flow.value.toPlayback()
    }
}

/** What the playback session reads of the preferences. */
fun PlayerPrefs.toPlayback() = PlaybackPrefs(
    continuous = continuous, resume = resume, defaultSpeed = defaultSpeed, videoSpeed = videoSpeed, podcastSpeed = podcastSpeed,
    subtitleLang = subtitleLang, shuffle = shuffle, repeat = repeat, streamWifiOnly = streamWifiOnly, autoKeep = autoKeep,
    othersKey = withPlayback(PlaybackPrefs()).hashCode(),
)

/** The preferences after the playback choices [p] were applied to them (the other preferences stay as they are). */
fun PlayerPrefs.withPlayback(p: PlaybackPrefs) = copy(
    continuous = p.continuous, resume = p.resume, defaultSpeed = p.defaultSpeed, videoSpeed = p.videoSpeed, podcastSpeed = p.podcastSpeed,
    subtitleLang = p.subtitleLang, shuffle = p.shuffle, repeat = p.repeat, streamWifiOnly = p.streamWifiOnly, autoKeep = p.autoKeep,
)

/** The [PlaybackPrefsStore] adapter over the player preferences. */
class PlayerPrefsPlaybackStore(private val repo: PlayerPrefsRepository) : PlaybackPrefsStore {
    override val flow: StateFlow<PlaybackPrefs> get() = repo.playback
    override val current: PlaybackPrefs get() = repo.playback.value
    override fun update(block: (PlaybackPrefs) -> PlaybackPrefs) = repo.update { p -> p.withPlayback(block(p.toPlayback())) }
}

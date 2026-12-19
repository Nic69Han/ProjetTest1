package app.grappin.explorer

/** What the phone is, reduced to the five numbers that decide how much the Explorer may keep and do at once. */
data class DeviceInfo(val isLowRamDevice: Boolean, val memoryClassMb: Int, val totalMemMb: Long, val cores: Int, val sdk: Int)

/** The class of phone: the Explorer feels the same on all of them because each class gets its own budget (see [ExplorerProfile]). */
enum class DeviceTier { LOW, MID, HIGH }

object DeviceTiers {
    /** A "3 GB" phone reports about 2.8 GB: below this it is LOW. */
    const val LOW_TOTAL_MB = 3_300L
    const val LOW_MEMORY_CLASS_MB = 160
    const val LOW_CORES = 4
    const val HIGH_TOTAL_MB = 6_500L
    const val HIGH_MEMORY_CLASS_MB = 256
    const val HIGH_CORES = 8
    const val HIGH_SDK = 31

    /** LOW when any one limit is low (the weakest part sets the pace); HIGH only when every part is strong; MID otherwise. */
    fun of(d: DeviceInfo): DeviceTier = when {
        d.isLowRamDevice || d.totalMemMb < LOW_TOTAL_MB || d.memoryClassMb < LOW_MEMORY_CLASS_MB || d.cores < LOW_CORES -> DeviceTier.LOW
        d.totalMemMb >= HIGH_TOTAL_MB && d.memoryClassMb >= HIGH_MEMORY_CLASS_MB && d.cores >= HIGH_CORES && d.sdk >= HIGH_SDK -> DeviceTier.HIGH
        else -> DeviceTier.MID
    }
}

/**
 * Every knob of the Explorer that scales with the phone. LOW: small pages, a sliding window of rows, no animation, small compact images.
 * HIGH: big pages, everything kept, crossfades. [windowRows] and [indexMax] are [Int.MAX_VALUE] when nothing is dropped.
 */
data class ExplorerProfile(
    val tier: DeviceTier,
    /** Results asked per type and per request after the first page (Deezer; the extractor's pages have their own size). */
    val pageSize: Int,
    /** The next page is asked when this many rows are left below the last one visible. */
    val lookahead: Int,
    /** Deezer requests in flight at once (the 25 per 5 s limit stays the same). */
    val concurrent: Int,
    /** Rows kept in memory (the oldest are dropped from the head of the list beyond it). */
    val windowRows: Int,
    /** Titles remembered to recognise a result seen again. */
    val indexMax: Int,
    val debounceMs: Long,
    val imageMemoryPercent: Double,
    val imageDiskMb: Int,
    val imageFetchers: Int,
    val rgb565: Boolean,
    val crossfade: Boolean,
    /** Equalizer bars and other motion; also off when the system's "remove animations" is on. */
    val animations: Boolean,
    /** Most episodes of one podcast feed kept in memory (a daily show has thousands; the newest are kept). */
    val feedEpisodes: Int,
) {
    companion object {
        fun of(tier: DeviceTier): ExplorerProfile = when (tier) {
            DeviceTier.LOW -> ExplorerProfile(tier, 25, 4, 2, 600, 8_000, 500, 0.08, 32, 2, rgb565 = true, crossfade = false, animations = false, feedEpisodes = 1_500)
            DeviceTier.MID -> ExplorerProfile(tier, 50, 5, 3, 2_400, 40_000, 350, 0.12, 64, 4, rgb565 = false, crossfade = false, animations = true, feedEpisodes = 5_000)
            DeviceTier.HIGH -> ExplorerProfile(tier, 100, 8, 4, Int.MAX_VALUE, Int.MAX_VALUE, 300, 0.18, 128, 6, rgb565 = false, crossfade = true, animations = true, feedEpisodes = 20_000)
        }
    }
}

/** The rows of a list kept in memory: at most [window]; when over, the oldest go (a quarter of the window at once, so that it is not done at every page). */
object RowWindow {
    /** The number of rows to drop from the head of a list of [size] rows for a [window]; 0 when it fits. */
    fun excess(size: Int, window: Int): Int = if (window == Int.MAX_VALUE || size <= window) 0 else size - window + window / 4

    fun <T> trimmed(rows: List<T>, window: Int): List<T> = excess(rows.size, window).let { if (it == 0) rows else rows.subList(it, rows.size).toList() }
}

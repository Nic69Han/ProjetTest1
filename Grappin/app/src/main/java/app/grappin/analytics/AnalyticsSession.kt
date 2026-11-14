package app.grappin.analytics

import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Aptabase-style session: an id that is new after an hour without an event. It is random (epoch seconds followed by eight random digits),
 * lives only in memory and is tied neither to the device nor to the person.
 */
class AnalyticsSession(private val random: Random = Random.Default, private val timeoutMs: Long = TimeUnit.HOURS.toMillis(1)) {
    private var id: String? = null
    private var lastMs = 0L

    data class Tick(val id: String, val isNew: Boolean)

    @Synchronized fun touch(nowMs: Long): Tick {
        val cur = id
        if (cur == null || nowMs - lastMs > timeoutMs) {
            val fresh = (nowMs / 1000 * 100_000_000L + random.nextLong(0, 100_000_000L)).toString()
            id = fresh; lastMs = nowMs
            return Tick(fresh, true)
        }
        lastMs = nowMs
        return Tick(cur, false)
    }
}

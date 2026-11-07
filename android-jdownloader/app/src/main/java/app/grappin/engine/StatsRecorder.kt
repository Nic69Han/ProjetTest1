package app.grappin.engine

import app.grappin.data.AppDatabase
import app.grappin.stats.SpeedRing
import app.grappin.stats.StatsAggregator
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Collects download statistics: a once-a-second speed sample for the live chart (last 5 minutes, kept in memory) and
 * per-day, per-host counters that are flushed to Room every few seconds. Counters are exact byte counts reported by the
 * engine, not estimates from the displayed speed.
 */
class StatsRecorder(private val db: AppDatabase) {
    private class Acc {
        val bytes = AtomicLong()
        val completed = AtomicInteger()
        val failed = AtomicInteger()
        val seconds = AtomicLong()
        fun isEmpty() = bytes.get() == 0L && completed.get() == 0 && failed.get() == 0 && seconds.get() == 0L
    }

    private val pending = ConcurrentHashMap<Pair<String, String>, Acc>()
    private val ring = SpeedRing(CAPACITY)
    private val _samples = MutableStateFlow<List<Long>>(emptyList())
    /** The last [CAPACITY] seconds of total download speed (bytes/s), oldest first. */
    val samples: StateFlow<List<Long>> = _samples.asStateFlow()

    @Volatile private var today: String = StatsAggregator.dayKey(LocalDate.now())

    private fun acc(host: String) = pending.getOrPut(today to host) { Acc() }

    fun addBytes(host: String, n: Long) { if (n > 0) acc(host).bytes.addAndGet(n) }
    fun onCompleted(url: String) { acc(StatsAggregator.hostOf(url)).completed.incrementAndGet() }
    fun onFailed(url: String) { acc(StatsAggregator.hostOf(url)).failed.incrementAndGet() }

    /** Samples [totalSpeed] every second and flushes the counters every [FLUSH_EVERY] seconds. Call once. */
    fun start(scope: CoroutineScope, totalSpeed: () -> Long) {
        scope.launch {
            var tick = 0
            while (true) {
                delay(1000)
                today = StatsAggregator.dayKey(LocalDate.now(ZoneId.systemDefault()))
                val v = totalSpeed()
                _samples.value = synchronized(ring) { ring.add(v); ring.toList() }
                if (v > 0) acc("").seconds.incrementAndGet()
                if (++tick % FLUSH_EVERY == 0) runCatching { flush() }
            }
        }
    }

    suspend fun flush() {
        val drained = pending.entries.mapNotNull { (key, a) ->
            if (a.isEmpty()) null
            else Triple(key, a.bytes.getAndSet(0) to a.seconds.getAndSet(0), a.completed.getAndSet(0) to a.failed.getAndSet(0))
        }
        if (drained.isEmpty()) return
        val dao = db.statsDao()
        try {
            db.withTransaction {
                for ((key, bs, cf) in drained) {
                    dao.ensureRow(key.first, key.second)
                    dao.addTo(key.first, key.second, bs.first, cf.first, cf.second, bs.second)
                }
            }
        } catch (e: Exception) {
            // Put the numbers back so the next flush retries.
            for ((key, bs, cf) in drained) {
                val a = pending.getOrPut(key) { Acc() }
                a.bytes.addAndGet(bs.first); a.seconds.addAndGet(bs.second); a.completed.addAndGet(cf.first); a.failed.addAndGet(cf.second)
            }
            throw e
        }
    }

    companion object {
        const val CAPACITY = 300
        private const val FLUSH_EVERY = 5
    }
}

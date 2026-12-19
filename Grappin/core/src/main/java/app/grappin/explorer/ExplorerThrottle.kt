package app.grappin.explorer

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * Keeps the requests to one service within its limits: at most [maxConcurrent] at a time and at most [maxPerWindow] started per [windowMs]
 * (a request past the limit waits for its turn instead of being refused by the service). Waiting is cancellable.
 */
class RequestThrottle(
    private val maxConcurrent: Int,
    private val maxPerWindow: Int,
    private val windowMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val permits = Semaphore(maxConcurrent)
    private val lock = Mutex()
    private val started = ArrayDeque<Long>()

    suspend fun <T> run(block: suspend () -> T): T = permits.withPermit {
        awaitTurn()
        block()
    }

    private suspend fun awaitTurn() {
        while (true) {
            val wait = lock.withLock {
                val t = now()
                while (started.isNotEmpty() && t - started.first() >= windowMs) started.removeFirst()
                if (started.size < maxPerWindow) { started.addLast(t); 0L } else windowMs - (t - started.first())
            }
            if (wait <= 0) return
            delay(wait)
        }
    }
}

package com.linkgrabber.app.engine

import kotlinx.coroutines.delay

/** Global bandwidth limiter shared by every chunk of every download. */
class RateLimiter(private val bytesPerSecond: () -> Long) {
    private var nextFree = System.nanoTime()

    suspend fun acquire(bytes: Int) {
        val limit = bytesPerSecond()
        if (limit <= 0) return
        val waitNs: Long
        synchronized(this) {
            val now = System.nanoTime()
            val start = maxOf(now, nextFree)
            // Never let the backlog grow beyond ~2 s so lowering the limit applies quickly.
            nextFree = minOf(start + bytes * 1_000_000_000L / limit, now + 2_000_000_000L)
            waitNs = start - now
        }
        if (waitNs > 1_000_000) delay(waitNs / 1_000_000)
    }
}

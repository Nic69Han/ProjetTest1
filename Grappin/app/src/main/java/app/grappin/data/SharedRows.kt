package app.grappin.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn

/**
 * One read of a table shared by every follower (the app, the tile, the widget, the player, the engine totals): the query runs once, off the
 * main thread, and is dropped [stopAfterMs] after the last follower leaves. The last list is replayed to a new follower; it is forgotten when
 * the read stops, so nobody starts from a stale list. A list equal to the previous one is not sent again.
 */
object SharedRows {
    fun <T> share(source: Flow<List<T>>, scope: CoroutineScope, io: CoroutineDispatcher, stopAfterMs: Long = 3_000L): SharedFlow<List<T>> =
        source.distinctUntilChanged().flowOn(io)
            .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = stopAfterMs, replayExpirationMillis = 0), replay = 1)
}

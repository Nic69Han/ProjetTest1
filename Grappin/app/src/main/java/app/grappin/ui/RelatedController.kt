package app.grappin.ui

import app.grappin.library.LibraryEntry
import app.grappin.library.Related
import app.grappin.library.RelatedIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * "Aussi dans ta bibliothèque": keeps the [RelatedIndex] of the library up to date and answers "what goes with this?". The index is built
 * (and rebuilt after the library changed, reusing the unchanged files) on Dispatchers.Default and only while a screen that shows
 * suggestions is open; a screen never works anything out while it draws.
 */
class RelatedController(entries: StateFlow<List<LibraryEntry>>, scope: CoroutineScope) {
    // Dropped (back to EMPTY) once no screen has shown suggestions for 10 s: a large library's index is not kept in memory for nothing.
    private val index: StateFlow<RelatedIndex> = flow {
        var previous: RelatedIndex? = null
        entries.collect { list ->
            val next = RelatedIndex.build(list, previous)
            previous = next
            emit(next)
        }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(10_000, replayExpirationMillis = 0), RelatedIndex.EMPTY)

    /** The suggestions for [locations] (one file: what goes with it; several: an album or an artist), refreshed when the library changes. The placeholder index (nothing built yet) is skipped, so that the previous suggestions stay until the real answer is there. */
    fun relatedTo(locations: List<String>): Flow<List<Related>> = index.filter { it !== RelatedIndex.EMPTY }.map { idx ->
        if (locations.size == 1) idx.relatedTo(locations[0]) else idx.relatedToAll(locations)
    }.flowOn(Dispatchers.Default).distinctUntilChanged()
}

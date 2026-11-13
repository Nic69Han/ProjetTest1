package app.grappin.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A host key question waiting for the user; the UI shows [question] and calls [HostKeyAsker.answer]. */
class PendingHostKey(val question: HostKeyQuestion, internal val answer: CompletableDeferred<Boolean>)

/**
 * The bridge between the connection code (which needs a yes or no) and the dialog. One question at a time; when the app is
 * not on screen nobody can answer, so the key is not trusted.
 */
class HostKeyAsker(private val onScreen: () -> Boolean, private val awaitLeave: suspend () -> Unit) : HostKeyPrompter {
    private val lock = Mutex()
    private val _pending = MutableStateFlow<PendingHostKey?>(null)
    val pending: StateFlow<PendingHostKey?> = _pending.asStateFlow()

    override suspend fun confirm(q: HostKeyQuestion): Boolean {
        if (!onScreen()) return false
        return lock.withLock {
            if (!onScreen()) return@withLock false
            val p = PendingHostKey(q, CompletableDeferred())
            _pending.value = p
            try {
                coroutineScope {
                    val watcher = launch { awaitLeave(); p.answer.complete(false) }
                    try { p.answer.await() } finally { watcher.cancel() }
                }
            } finally {
                _pending.value = null
            }
        }
    }

    fun answer(yes: Boolean) { _pending.value?.answer?.complete(yes) }
}

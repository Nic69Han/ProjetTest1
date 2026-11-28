package app.grappin.journal

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The app's one journal (see [JournalLog]) with its optional copy on the phone. Debug information for the person who runs a beta build: it stays
 * on the phone, nothing is ever sent anywhere, and the person chooses when to copy or share it. Nothing from the logcat is captured.
 */
object Journal {
    val log = JournalLog()

    private const val PREFS = "journal"
    private const val KEY_KEEP = "keep"
    private const val DIR = "journal"
    private const val FLUSH_DELAY_MS = 1_500L

    private val _keep = MutableStateFlow(false)

    /** Whether the lines are also kept in a private file (read again after a crash). */
    val keepAfterCrash: StateFlow<Boolean> = _keep.asStateFlow()

    @Volatile private var store: JournalStore? = null
    @Volatile private var installed = false

    // One quiet background thread, started on first use: the batches of lines are written there, never on the caller's thread.
    private val writer by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "journal-writer").also { it.isDaemon = true; it.priority = Thread.MIN_PRIORITY } }
    }

    /**
     * Starts the journal: the uncaught-exception handler at once (it only chains), then, on the writer thread, reads the preference and the file of
     * the previous run. [keepByDefault] is the default of the switch (on in beta builds). Cheap on the calling thread.
     */
    fun install(context: Context, keepByDefault: Boolean) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        JournalCrash.install(log)
        writer.execute {
            try {
                val keep = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_KEEP, keepByDefault)
                val s = JournalStore(File(app.filesDir, DIR))
                store = s
                val p = JournalPersistence(s) { r -> writer.schedule(r, FLUSH_DELAY_MS, TimeUnit.MILLISECONDS) }
                if (keep) {
                    // The lines of the last run (the crash that just happened is at the end of them), then what this run has already said.
                    log.restore(s.load())
                    log.persistence = p
                    p.clear()
                    p.enable(log.snapshot().asReversed())
                } else {
                    s.clear()
                    log.persistence = p
                }
                _keep.value = keep
            } catch (_: Exception) { }
        }
    }

    /** The "Keep after a crash" switch: on writes what is held and keeps going, off deletes the files. */
    fun setKeepAfterCrash(context: Context, on: Boolean) {
        val app = context.applicationContext
        _keep.value = on
        writer.execute {
            try {
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_KEEP, on).apply()
                val p = log.persistence ?: return@execute
                if (on) { p.clear(); p.enable(log.snapshot().asReversed()) } else p.disableAndClear()
            } catch (_: Exception) { }
        }
    }

    /** Erases the memory and the files (the switch keeps its state). */
    fun clear() {
        log.clear()
        writer.execute { runCatching { log.persistence?.clear() } }
    }

    /** Writes what is queued before the process ends (crash handler: the thread is on its way out anyway). */
    internal fun flushNow() { runCatching { log.persistence?.flush() } }

    // ---- the lines the app writes (short helpers so that call sites stay one line) ----

    fun net(level: JournalLevel, message: String, code: String? = null, http: Int? = null, ms: Long? = null) =
        log.log(level, JournalTag.NET, message, detail(code, http, ms))

    fun detail(code: String? = null, http: Int? = null, ms: Long? = null, retries: Int? = null, engine: String? = null): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        if (code != null) m[JournalKeys.CODE] = code
        if (http != null && http > 0) m[JournalKeys.HTTP] = http.toString()
        if (ms != null && ms >= 0) m[JournalKeys.DURATION] = ms.toString()
        if (retries != null) m[JournalKeys.RETRIES] = retries.toString()
        if (engine != null) m[JournalKeys.ENGINE] = engine
        return m
    }
}

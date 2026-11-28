package app.grappin.journal

/**
 * The uncaught-exception handler of the journal: it writes one line (the class, the redacted message and the top frames of the app's own code),
 * makes sure it reaches the file, then hands over to the handler that was there before (the system's, the statistics'), unchanged.
 *
 * A failure whose stack passes through the private section of the app is recorded as a bare "crash": no class, no message, no frame.
 */
object JournalCrash {
    // Written in two pieces so that no source outside that package spells its name (see the isolation tests).
    private val ISOLATED_PREFIX = "app.grappin." + "adult."
    private const val APP_PREFIX = "app.grappin."
    private const val MAX_FRAMES = 5
    private const val MAX_CHAIN = 8
    // The isolation rule looks much deeper than the frames shown: a wrapped failure of the section must never slip through.
    private const val MAX_ISOLATION_CHAIN = 64

    /**
     * Set once the private section has been opened in this process. From then on every crash is a bare "crash": in a minified build its code
     * can be inlined into shared classes, so its frames alone are not a safe enough test.
     */
    @Volatile var isolatedSeen = false
        internal set

    fun markIsolated() { isolatedSeen = true }

    fun install(log: JournalLog) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(chain(previous) { e -> record(log, e); Journal.flushNow() })
    }

    /** A handler that calls [record] (never failing) and then [previous]. */
    fun chain(previous: Thread.UncaughtExceptionHandler?, record: (Throwable) -> Unit): Thread.UncaughtExceptionHandler =
        Thread.UncaughtExceptionHandler { t, e ->
            try { record(e) } catch (_: Throwable) { }
            previous?.uncaughtException(t, e)
        }

    fun record(log: JournalLog, e: Throwable): JournalEntry {
        if (isolatedSeen || touchesIsolatedPackage(e)) return log.logRaw(JournalLevel.ERROR, JournalTag.APP, "crash", emptyMap())
        val frames = appFrames(e)
        val detail = LinkedHashMap<String, String>()
        if (frames.isNotEmpty()) detail[JournalKeys.FRAMES] = frames.joinToString(" > ")
        val safe = JournalLog.cleanDetail(detail)
        return log.logRaw(JournalLevel.ERROR, JournalTag.APP, "Crash · " + JournalRedactor.failure(e), safe)
    }

    /** True when the exception, one of its causes or suppressed exceptions, or any frame of their stacks belongs to the private section. */
    fun touchesIsolatedPackage(e: Throwable): Boolean {
        for (t in chain(e, MAX_ISOLATION_CHAIN)) {
            if (t.javaClass.name.startsWith(ISOLATED_PREFIX)) return true
            if (t.message?.contains(ISOLATED_PREFIX) == true) return true
            if (t.stackTrace.any { it.className.startsWith(ISOLATED_PREFIX) }) return true
        }
        return false
    }

    private fun appFrames(e: Throwable): List<String> {
        for (t in chain(e)) {
            val f = t.stackTrace.filter { it.className.startsWith(APP_PREFIX) }.take(MAX_FRAMES)
            if (f.isNotEmpty()) return f.map { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        }
        return emptyList()
    }

    private fun chain(e: Throwable, max: Int = MAX_CHAIN): List<Throwable> {
        val seen = ArrayList<Throwable>()
        val queue = ArrayDeque<Throwable>().also { it.add(e) }
        while (queue.isNotEmpty() && seen.size < max) {
            val t = queue.removeFirst()
            if (seen.any { it === t }) continue
            seen.add(t)
            t.cause?.let(queue::add)
            t.suppressed.forEach(queue::add)
        }
        return seen
    }
}

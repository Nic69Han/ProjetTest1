package app.grappin.journal

/** How the journal is reached: five quick taps on the logo of the About page, and a visible row in beta builds. */
object JournalAccess {
    const val TAPS = 5
    const val WINDOW_MS = 3_000L

    /** The row "Journal" is shown in beta builds (their version name carries "-beta"). */
    fun rowVisible(versionName: String): Boolean = versionName.contains("-beta", ignoreCase = true)
}

/** [needed] taps within [windowMs] (from the first of them): true on the tap that completes the series, then the count starts over. No counter is ever shown. */
class TapWindow(private val needed: Int = JournalAccess.TAPS, private val windowMs: Long = JournalAccess.WINDOW_MS, private val now: () -> Long = System::currentTimeMillis) {
    private val times = ArrayDeque<Long>()

    fun tap(): Boolean {
        val t = now()
        times.addLast(t)
        while (times.isNotEmpty() && t - times.first() > windowMs) times.removeFirst()
        if (times.size >= needed) { times.clear(); return true }
        return false
    }
}

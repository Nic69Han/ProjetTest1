package app.grappin.analytics

/**
 * What a crash report may say: the simple name of the exception class and the top app frame as "Class.method". Never the message
 * (it can hold a path or a link), never the stack trace, never a line number.
 */
object CrashFormat {
    private const val APP_PREFIX = "app.grappin."
    private const val UNKNOWN = "unknown"
    private val bad = Regex("[^A-Za-z0-9_.$<>-]")

    private fun clean(s: String): String = bad.replace(s, "").take(80).ifEmpty { UNKNOWN }

    /** "Name" of a class: Class.getSimpleName, or the last segment of the name for anonymous and obfuscated classes. */
    private fun simpleName(c: Class<*>): String = c.simpleName.ifEmpty { c.name.substringAfterLast('.') }

    fun describe(t: Throwable): AnalyticsEvent {
        val exception = clean(simpleName(t.javaClass))
        // The outer exception first, then its causes: the first frame that belongs to the app wins.
        var cur: Throwable? = t
        var depth = 0
        var where = UNKNOWN
        while (cur != null && depth < 8 && where == UNKNOWN) {
            val f = cur.stackTrace.firstOrNull { it.className.startsWith(APP_PREFIX) && !it.className.startsWith("app.grappin.analytics.") }
            if (f != null) {
                // Lambdas and companions are named Outer$inner$1: keep the class the code was written in.
                val cls = f.className.substringAfterLast('.').substringBefore('$')
                where = clean("$cls.${f.methodName}")
            }
            cur = cur.cause?.takeIf { it !== cur }
            depth++
        }
        return AnalyticsEvents.crash(exception, where)
    }
}

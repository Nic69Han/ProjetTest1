package app.grappin.journal

/** The detail fields of a journal line (the same keys everywhere; empty or meaningless values are left out). */
object JournalDetail {
    fun of(code: String? = null, http: Int? = null, ms: Long? = null, retries: Int? = null, engine: String? = null): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        if (code != null) m[JournalKeys.CODE] = code
        if (http != null && http > 0) m[JournalKeys.HTTP] = http.toString()
        if (ms != null && ms >= 0) m[JournalKeys.DURATION] = ms.toString()
        if (retries != null) m[JournalKeys.RETRIES] = retries.toString()
        if (engine != null) m[JournalKeys.ENGINE] = engine
        return m
    }

    /** What a playback error says in the journal: the message and the detail (never a title or an address). */
    data class PlaybackErrorLine(val message: String, val detail: Map<String, String>)

    fun playbackError(errorCode: Int, errorCodeName: String?, stream: Boolean): PlaybackErrorLine {
        val name = errorCodeName.orEmpty().removePrefix("ERROR_CODE_").ifEmpty { "UNKNOWN" }
        val words = name.lowercase().replace('_', ' ')
        val code = "ERR_" + name.take(40)
        return PlaybackErrorLine("Playback error · $words ($errorCode)", of(code = code, engine = if (stream) "stream" else "local"))
    }
}

package app.grappin.streaming

import app.grappin.journal.JournalEvents

/** The failure code a search that threw gets in the journal's counts: the one a failed media download gets ("ERR_HTTP_403", "ERR_TIMEOUT"...). */
object JournalFailureCodes {
    fun of(e: Exception): String = JournalEvents.downloadCode(true, e, e.message).first
}

package app.grappin.journal

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Writes the network failures of the app's shared clients to the journal: the domain name, a short code, the HTTP status and the duration.
 * Never a path, a query, a header or a body. A call that the app itself cancelled is not a failure. Slow replies and refusals (status 400 and up)
 * are noted too. The private section of the app gets a client without this listener.
 */
class JournalNetListener(private val log: JournalLog = Journal.log, private val nanos: () -> Long = System::nanoTime) : EventListener() {
    private var started = 0L

    override fun callStart(call: Call) { started = nanos() }

    override fun callFailed(call: Call, ioe: IOException) {
        if (call.isCanceled()) return
        val code = codeOf(ioe)
        log.log(JournalLevel.ERROR, JournalTag.NET, "${messageOf(code)} · ${JournalRedactor.domain(call.request().url.host)}", Journal.detail(code = code, ms = elapsedMs()))
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        val status = response.code
        val ms = elapsedMs()
        val domain = JournalRedactor.domain(call.request().url.host)
        when {
            status >= 500 -> log.log(JournalLevel.ERROR, JournalTag.NET, "Refused · $domain", Journal.detail("ERR_HTTP_$status", status, ms))
            status >= 400 -> log.log(JournalLevel.WARN, JournalTag.NET, "Refused · $domain", Journal.detail("ERR_HTTP_$status", status, ms))
            ms >= SLOW_MS -> log.log(JournalLevel.WARN, JournalTag.NET, "Slow reply · $domain", Journal.detail("WARN_SLOW", status, ms))
        }
    }

    private fun elapsedMs(): Long = if (started == 0L) 0L else TimeUnit.NANOSECONDS.toMillis(nanos() - started)

    class Factory(private val log: JournalLog = Journal.log) : EventListener.Factory {
        override fun create(call: Call): EventListener = JournalNetListener(log)
    }

    companion object {
        const val SLOW_MS = 6_000L

        fun codeOf(e: Throwable): String = when {
            e is java.net.SocketTimeoutException || e is InterruptedIOException -> "ERR_TIMEOUT"
            e is UnknownHostException -> "ERR_DNS"
            e is ConnectException || e is NoRouteToHostException -> "ERR_CONNECT"
            e is SSLException -> "ERR_TLS"
            e is SocketException -> "ERR_RESET"
            else -> "ERR_IO"
        }

        fun messageOf(code: String): String = when (code) {
            "ERR_TIMEOUT" -> "Timeout"
            "ERR_DNS" -> "Host not found"
            "ERR_CONNECT" -> "Could not connect"
            "ERR_TLS" -> "Secure connection failed"
            "ERR_RESET" -> "Connection dropped"
            else -> "Request failed"
        }
    }
}

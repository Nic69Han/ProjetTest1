package app.grappin.util

import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** The short code of a network failure ("ERR_DNS", "ERR_TLS"...): never an address, a path or a message. Pure. */
object NetErrorCode {
    fun of(e: Throwable): String = when {
        e is java.net.SocketTimeoutException || e is InterruptedIOException -> "ERR_TIMEOUT"
        e is UnknownHostException -> "ERR_DNS"
        e is ConnectException || e is NoRouteToHostException -> "ERR_CONNECT"
        e is SSLException -> "ERR_TLS"
        e is SocketException -> "ERR_RESET"
        else -> "ERR_IO"
    }
}

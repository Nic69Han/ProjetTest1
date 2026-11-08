package app.grappin.remote

import java.io.ByteArrayOutputStream
import java.util.Locale

enum class RemoteProtocol(val scheme: String, val defaultPort: Int) {
    FTP("ftp", 21), FTPS("ftps", 21), SFTP("sftp", 22);

    companion object {
        fun fromScheme(s: String): RemoteProtocol? = entries.firstOrNull { it.scheme == s.lowercase(Locale.ROOT) }
    }
}

/**
 * A parsed ftp:// ftps:// sftp:// link. [user] and [password] are percent-decoded; [path] is decoded too ("" when the link
 * has none) and always starts with "/" otherwise. [host] has no brackets even for IPv6. Pure, unit-tested.
 */
data class RemoteUrl(
    val protocol: RemoteProtocol,
    val host: String,
    val port: Int,
    val user: String?,
    val password: String?,
    val path: String,
) {
    /** The link names a directory: it ends with a slash or has no path at all. */
    val isDirectoryHint: Boolean get() = path.isEmpty() || path.endsWith("/")

    /** Identifies the server (connection limits, host keys): lower-case host and port. */
    val serverKey: String get() = RemoteUrls.serverKey(host, port)

    /** The last path segment, or the host name for the root. */
    val leafName: String get() = path.trimEnd('/').substringAfterLast('/').ifBlank { host }

    /** The same link with this user / password (null = none) and path. */
    fun format(user: String? = this.user, password: String? = this.password, path: String = this.path): String =
        RemoteUrls.format(protocol, host, port, user, password, path)

    /** The link as it may be shown or logged: no user name, no password. */
    fun withoutCredentials(): String = format(user = null, password = null)
}

object RemoteUrls {
    private val SCHEMES = Regex("""^(ftp|ftps|sftp)://""", RegexOption.IGNORE_CASE)
    // Anything between "scheme://" and the "@" that precedes the host, in a web or file-transfer link.
    private val USER_INFO = Regex("""(?i)\b((?:ftps?|sftp|https?)://)[^/?#\s"'<>]*@""")

    fun isRemote(url: String): Boolean = SCHEMES.containsMatchIn(url.trimStart())

    fun serverKey(host: String, port: Int) = "${host.lowercase(Locale.ROOT)}:$port"

    /** Parses [raw]; null when it is not a well-formed ftp / ftps / sftp link (no host, bad port). */
    fun parse(raw: String): RemoteUrl? {
        val url = raw.trim().substringBefore('#')
        val m = Regex("""^(ftp|ftps|sftp)://(.*)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matchEntire(url) ?: return null
        val protocol = RemoteProtocol.fromScheme(m.groupValues[1]) ?: return null
        val rest = m.groupValues[2]
        val slash = rest.indexOf('/')
        val authority = if (slash < 0) rest else rest.substring(0, slash)
        val rawPath = if (slash < 0) "" else rest.substring(slash)

        // The user info ends at the LAST '@' of the authority (a password may contain an encoded or even a raw '@').
        val at = authority.lastIndexOf('@')
        val userInfo = if (at >= 0) authority.substring(0, at) else null
        val hostPort = if (at >= 0) authority.substring(at + 1) else authority

        val host: String
        val portText: String?
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            if (close < 0) return null
            host = hostPort.substring(1, close)
            val after = hostPort.substring(close + 1)
            portText = when {
                after.isEmpty() -> null
                after.startsWith(":") -> after.substring(1)
                else -> return null
            }
        } else {
            host = hostPort.substringBefore(':')
            portText = if (hostPort.contains(':')) hostPort.substringAfter(':') else null
        }
        if (host.isBlank() || host.any { it.isWhitespace() }) return null
        val port = if (portText.isNullOrEmpty()) protocol.defaultPort else (portText.toIntOrNull() ?: return null)
        if (port !in 1..65535) return null

        var user: String? = null
        var password: String? = null
        if (userInfo != null) {
            val colon = userInfo.indexOf(':')
            val u = if (colon < 0) userInfo else userInfo.substring(0, colon)
            val p = if (colon < 0) null else userInfo.substring(colon + 1)
            user = decode(u).ifEmpty { null }
            password = p?.let { decode(it) }
        }
        return RemoteUrl(protocol, host.lowercase(Locale.ROOT), port, user, password, decode(rawPath))
    }

    /** Builds a link; [path] is a plain (decoded) path and gets percent-encoded here. */
    fun format(protocol: RemoteProtocol, host: String, port: Int, user: String? = null, password: String? = null, path: String = ""): String {
        val sb = StringBuilder(protocol.scheme).append("://")
        if (!user.isNullOrEmpty()) {
            sb.append(encodeUserInfo(user))
            if (password != null) sb.append(':').append(encodeUserInfo(password))
            sb.append('@')
        }
        sb.append(if (host.contains(':')) "[$host]" else host)
        if (port != protocol.defaultPort) sb.append(':').append(port)
        sb.append(encodePath(path))
        return sb.toString()
    }

    /** Percent-encodes every path segment but keeps the slashes. */
    fun encodePath(path: String): String = path.split('/').joinToString("/") { encode(it, PATH_SAFE) }

    private fun encodeUserInfo(s: String) = encode(s, USER_SAFE)

    private const val PATH_SAFE = "-._~!$&'()*+,;=:@"
    private const val USER_SAFE = "-._~!$&'()*+,;="

    private fun encode(s: String, safe: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (c < 0x80 && (ch.isLetterOrDigit() || ch in safe)) sb.append(ch)
            else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return sb.toString()
    }

    /** UTF-8 percent-decoding; a '+' stays a '+', a malformed escape is kept as typed. */
    fun decode(s: String): String {
        if (!s.contains('%')) return s
        val out = ByteArrayOutputStream()
        var i = 0
        val bytes = s.toByteArray(Charsets.UTF_8)
        while (i < bytes.size) {
            val b = bytes[i].toInt()
            if (b == '%'.code && i + 2 < bytes.size && hex(bytes[i + 1]) >= 0 && hex(bytes[i + 2]) >= 0) {
                out.write(hex(bytes[i + 1]) * 16 + hex(bytes[i + 2])); i += 3
            } else { out.write(b); i++ }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun hex(b: Byte): Int = when (val c = b.toInt()) {
        in '0'.code..'9'.code -> c - '0'.code
        in 'a'.code..'f'.code -> c - 'a'.code + 10
        in 'A'.code..'F'.code -> c - 'A'.code + 10
        else -> -1
    }

    /**
     * Removes "user:password@" (and "user@") from every link of [text]: for logs, diagnostic reports, error messages
     * shown in the list and the backup. Idempotent.
     */
    fun scrub(text: String): String = USER_INFO.replace(text) { it.groupValues[1] }
}

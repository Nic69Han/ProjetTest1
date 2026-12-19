package app.grappin.remote

import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Socket

/** The FTPS server's certificate was not accepted (unknown issuer, expired, or issued for another name). */
class CertificateRejectedException(cause: Throwable) : IOException("The server's certificate was not trusted", cause)

/** Certificate checking of FTPS, kept apart so it can be unit tested. */
object FtpTls {
    /** The platform's own X509 trust manager (system and user-installed anchors, like HTTPS). */
    fun systemTrustManager(): javax.net.ssl.X509TrustManager {
        val f = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
        f.init(null as java.security.KeyStore?)
        return f.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().first()
    }

    /** The same name matching HTTPS connections get (SANs, wildcards); never the JVM's reject-everything default. */
    val hostnameVerifier: javax.net.ssl.HostnameVerifier by lazy { okhttp3.OkHttpClient().hostnameVerifier }

    /** True when [e] (or what caused it) is a TLS refusal of the server's certificate. */
    fun isCertificateProblem(e: Throwable): Boolean {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth++ < 8) {
            if (c is javax.net.ssl.SSLPeerUnverifiedException || c is java.security.cert.CertificateException) return true
            // A handshake refused for the certificate's name or chain (the JVM and Conscrypt word it differently).
            if (c is javax.net.ssl.SSLHandshakeException) {
                val m = c.message.orEmpty().lowercase()
                if ("certificate" in m || "hostname" in m || "trust anchor" in m || "path validation" in m || "not verified" in m) return true
            }
            c = c.cause
        }
        return false
    }
}

/** FTP and FTPS (explicit TLS through AUTH TLS; implicit TLS on port 990) with Apache Commons Net. */
class FtpConnector : RemoteConnector {

    /** The two client classes differ only in who opens the data socket (FTPSClient wraps it in TLS), hence two tiny subclasses. */
    private interface RawLister { fun rawLines(command: String, arg: String?): List<String>? }

    private class PlainClient : FTPClient(), RawLister {
        override fun rawLines(command: String, arg: String?): List<String>? = readLines(this, _openDataConnection_(command, arg), controlEncoding)
    }

    private class TlsClient(implicit: Boolean) : FTPSClient(implicit), RawLister {
        init {
            // Commons Net's default accepts any certificate that is not expired: the system's trust anchors decide instead, and the
            // certificate must belong to the host we connected to (both the control and the data connections).
            trustManager = FtpTls.systemTrustManager()
            isEndpointCheckingEnabled = true
            hostnameVerifier = FtpTls.hostnameVerifier
        }
        override fun rawLines(command: String, arg: String?): List<String>? = readLines(this, _openDataConnection_(command, arg), controlEncoding)
    }

    override fun connect(target: RemoteTarget, options: RemoteOptions): RemoteSession {
        val tls = target.protocol == RemoteProtocol.FTPS
        val client: FTPClient = if (tls) TlsClient(target.port == 990) else PlainClient()
        client.connectTimeout = options.timeoutMs
        client.defaultTimeout = options.timeoutMs
        client.setDataTimeout(java.time.Duration.ofMillis(options.timeoutMs.toLong()))
        if (options.forceUtf8) client.controlEncoding = "UTF-8"
        else { client.controlEncoding = "ISO-8859-1"; client.setAutodetectUTF8(true) }
        client.bufferSize = 64 * 1024
        try {
            client.connect(target.host, target.port)
            if (!FTPReply.isPositiveCompletion(client.replyCode)) throw IOException("The server refused the connection (${client.replyCode})")
            if (tls && client is FTPSClient) {
                if (target.port != 990) { /* explicit: connect() already ran AUTH TLS for FTPSClient(false) */ }
                client.execPBSZ(0)
                client.execPROT("P")
            }
            val user = if (target.isAnonymous && target.user.isNullOrEmpty()) "anonymous" else target.user.orEmpty()
            val pass = if (target.isAnonymous && target.password.isNullOrEmpty()) "grappin@example.invalid" else target.password.orEmpty()
            if (!client.login(user, pass)) {
                throw RemoteFatalException("Login refused (${client.replyCode})")
            }
            client.setFileType(FTP.BINARY_FILE_TYPE)
            if (options.activeMode) client.enterLocalActiveMode() else client.enterLocalPassiveMode()
            return FtpSession(client, client as RawLister)
        } catch (e: Exception) {
            runCatching { client.disconnect() }
            throw if (tls && FtpTls.isCertificateProblem(e)) CertificateRejectedException(e) else e
        }
    }

    private class FtpSession(private val client: FTPClient, private val raw: RawLister) : RemoteSession {
        // "REST 0" is answered 350 by servers that can restart a transfer. Ask once, and last (a pending REST belongs to the next RETR).
        override val supportsResume: Boolean by lazy { runCatching { client.sendCommand("REST", "0") == 350 }.getOrDefault(false) }

        private fun ok(): Boolean = FTPReply.isPositiveCompletion(client.replyCode)

        override fun stat(path: String): RemoteStat? {
            // 1) MLST: type, size and date in one go.
            if (client.hasFeature("MLST")) {
                val code = client.sendCommand("MLST", path)
                if (FTPReply.isPositiveCompletion(code)) {
                    val lines = client.replyStrings.drop(1).dropLast(1)
                    lines.firstNotNullOfOrNull { FtpListParser.parseMlsd(it) }?.let { return RemoteStat(it.isDir, it.size, it.modifiedMs) }
                    // type=cdir (the directory itself) is filtered out by the parser: ask for it explicitly
                    if (lines.any { it.contains("type=cdir", true) || it.contains("type=dir", true) }) return RemoteStat(true, -1)
                } else if (code == 550) return null
            }
            // 2) SIZE: only files answer 213.
            if (client.sendCommand("SIZE", path) == 213) {
                val n = client.replyString.removePrefix("213").trim().toLongOrNull() ?: -1
                return RemoteStat(false, n)
            }
            // 3) a directory can be entered.
            if (client.cwd(path) == 250) { client.cwd("/"); return RemoteStat(true, -1) }
            // 4) LIST of the path: a single non-directory entry is the file.
            val lines = runCatching { raw.rawLines("LIST", path) }.getOrNull().orEmpty()
            val entries = FtpListParser.parse(lines)
            val leaf = path.trimEnd('/').substringAfterLast('/')
            return entries.firstOrNull { !it.isDir && it.name == leaf && entries.size == 1 }?.let { RemoteStat(false, it.size, it.modifiedMs) }
        }

        override fun list(path: String): List<RemoteEntry> {
            val dir = if (path.endsWith("/") || path == "") path else "$path/"
            if (client.hasFeature("MLST")) {
                val lines = runCatching { raw.rawLines("MLSD", dir) }.getOrNull()
                if (lines != null) return FtpListParser.parse(lines)
            }
            val lines = raw.rawLines("LIST", dir) ?: throw IOException("The server cannot list this folder (${client.replyCode})")
            return FtpListParser.parse(lines)
        }

        override fun open(path: String, offset: Long): InputStream {
            if (offset > 0) client.restartOffset = offset
            val stream = client.retrieveFileStream(path)
            if (stream == null) {
                val code = client.replyCode
                throw if (code in 400..499 && code != 450) IOException("The server cannot send the file now (${client.replyString.trim()})")
                else RemoteFatalException("The server refused the file (${client.replyString.trim()})")
            }
            // No completePendingCommand: the connection is dropped when the transfer ends (each transfer has its own connection).
            return object : FilterInputStream(stream) { override fun close() { runCatching { super.close() } } }
        }

        override fun close() {
            runCatching { client.disconnect() }
        }
    }

    internal companion object {
        /** Reads the lines of a data connection and checks the final reply; null when the server refused the command. */
        fun readLines(client: FTPClient, socket: Socket?, encoding: String?): List<String>? {
            socket ?: return null
            val lines = ArrayList<String>()
            socket.use {
                it.getInputStream().bufferedReader(charset(encoding ?: "ISO-8859-1")).useLines { seq -> seq.forEach { l -> lines += l } }
            }
            return if (client.completePendingCommand()) lines else null
        }
    }
}

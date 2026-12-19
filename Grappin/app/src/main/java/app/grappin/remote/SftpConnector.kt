package app.grappin.remote

import kotlinx.coroutines.runBlocking
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.RemoteFile
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.password.PasswordUtils
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.IOException
import java.io.InputStream
import java.security.PublicKey
import java.security.Security

/** Android ships a stripped-down "BC" provider; sshj needs the real one for its key exchange and key types. */
internal object BouncyCastleSetup {
    @Synchronized fun ensure() {
        if (Security.getProvider("BC") is BouncyCastleProvider) return
        Security.removeProvider("BC")
        Security.addProvider(BouncyCastleProvider())
    }
}

/**
 * SFTP with sshj. The server's host key is checked against [store] (trust on first use, see [HostKeyPolicy]); an unknown or
 * changed key goes to [prompter], and nothing connects until the user said yes.
 */
class SftpConnector(private val store: ServerStore, private val prompter: HostKeyPrompter?) : RemoteConnector {

    override fun connect(target: RemoteTarget, options: RemoteOptions): RemoteSession {
        if (target.user.isNullOrEmpty()) throw RemoteFatalException("A user name is required for SFTP")
        BouncyCastleSetup.ensure()
        val ssh = SSHClient(DefaultConfig())
        ssh.connectTimeout = options.timeoutMs
        ssh.timeout = options.timeoutMs
        ssh.addHostKeyVerifier(Verifier(target.serverKey, target.host, target.port))
        try {
            try {
                ssh.connect(target.host, target.port)
            } catch (e: IOException) {
                var c: Throwable? = e
                while (c != null && c !is HostKeyRejectedException) c = c.cause
                throw (c as? HostKeyRejectedException) ?: e
            }
            try {
                if (!target.privateKey.isNullOrEmpty()) {
                    val finder = target.passphrase?.takeIf { it.isNotEmpty() }?.let { PasswordUtils.createOneOff(it.toCharArray()) }
                    ssh.authPublickey(target.user, ssh.loadKeys(target.privateKey, null, finder))
                } else {
                    ssh.authPassword(target.user, target.password.orEmpty())
                }
            } catch (e: UserAuthException) {
                throw RemoteFatalException("Login refused")
            }
            return SftpSession(ssh, ssh.newSFTPClient())
        } catch (e: Exception) {
            runCatching { ssh.disconnect() }
            throw e
        }
    }

    private inner class Verifier(private val serverKey: String, private val host: String, private val port: Int) : HostKeyVerifier {
        override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
            val presented = HostKeyInfo(KeyType.fromKey(key).toString(), HostKeyPolicy.fingerprint(Buffer.PlainBuffer().putPublicKey(key).compactData))
            val stored = store.hostKey(serverKey)
            val decision = HostKeyPolicy.decide(stored, presented)
            if (decision == HostKeyDecision.TRUSTED) return true
            val changed = decision == HostKeyDecision.CHANGED
            val ask = prompter ?: throw HostKeyRejectedException(changed, "The server's key is not trusted yet")
            val yes = runBlocking { ask.confirm(HostKeyQuestion(host, this@Verifier.port, presented, stored)) }
            if (!yes) throw HostKeyRejectedException(changed, if (changed) "The server's key changed and was not accepted" else "The server's key was not trusted")
            store.putHostKey(serverKey, presented)
            return true
        }

        // Offer the algorithm of the key we know first, so that the server presents the same key again.
        override fun findExistingAlgorithms(hostname: String, port: Int): List<String> =
            store.hostKey(serverKey)?.let { HostKeyPolicy.preferredAlgorithms(it.type) } ?: emptyList()
    }

    private class SftpSession(private val ssh: SSHClient, private val sftp: SFTPClient) : RemoteSession {
        override val supportsResume: Boolean get() = true
        private val opened = ArrayList<RemoteFile>()

        private fun missing(e: SFTPException) = e.statusCode == Response.StatusCode.NO_SUCH_FILE || e.statusCode == Response.StatusCode.NO_SUCH_PATH

        override fun stat(path: String): RemoteStat? = try {
            val a = sftp.stat(path)
            RemoteStat(a.type == FileMode.Type.DIRECTORY, if (a.type == FileMode.Type.DIRECTORY) -1 else a.size, a.mtime * 1000L)
        } catch (e: SFTPException) {
            if (missing(e)) null else throw if (e.statusCode == Response.StatusCode.PERMISSION_DENIED) RemoteFatalException("Permission denied") else e
        }

        override fun list(path: String): List<RemoteEntry> = try {
            sftp.ls(path).mapNotNull { info ->
                var type = info.attributes.type
                var size = info.attributes.size
                var mtime = info.attributes.mtime
                if (type == FileMode.Type.SYMLINK) {
                    // lstat-style attributes: look at what the link points to.
                    val target = runCatching { sftp.stat(info.path) }.getOrNull() ?: return@mapNotNull RemoteEntry(info.name, false, -1, -1, isLink = true)
                    type = target.type; size = target.size; mtime = target.mtime
                }
                when (type) {
                    FileMode.Type.DIRECTORY -> RemoteEntry(info.name, true, -1, mtime * 1000L)
                    FileMode.Type.REGULAR -> RemoteEntry(info.name, false, size, mtime * 1000L)
                    else -> null
                }
            }
        } catch (e: SFTPException) {
            throw if (e.statusCode == Response.StatusCode.PERMISSION_DENIED) RemoteFatalException("Permission denied") else e
        }

        override fun open(path: String, offset: Long): InputStream {
            val f = try { sftp.open(path) } catch (e: SFTPException) {
                throw if (missing(e)) RemoteFatalException("File not found") else if (e.statusCode == Response.StatusCode.PERMISSION_DENIED) RemoteFatalException("Permission denied") else e
            }
            opened += f
            return f.ReadAheadRemoteFileInputStream(16, offset)
        }

        override fun close() {
            opened.forEach { runCatching { it.close() } }
            runCatching { sftp.close() }
            runCatching { ssh.disconnect() }
        }
    }
}

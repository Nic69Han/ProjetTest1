package app.grappin.remote

import java.io.Closeable
import java.io.IOException
import java.io.InputStream

/** Connection options taken from Settings > Downloads > FTP / SFTP. */
data class RemoteOptions(
    val activeMode: Boolean = false,
    val timeoutMs: Int = 20_000,
    /** true = always UTF-8 file names; false = UTF-8 when the server says it speaks it, otherwise Latin-1. */
    val forceUtf8: Boolean = false,
)

/** What a path is on the server. [size] = -1 when unknown. */
data class RemoteStat(val isDir: Boolean, val size: Long, val modifiedMs: Long = -1)

/** A login or permission problem, a missing file: retrying does not help. */
class RemoteFatalException(message: String) : IOException(message)

/** One open connection to a server. Blocking; closing it from another thread aborts whatever is running. */
interface RemoteSession : Closeable {
    /** The server can start a transfer at an offset (FTP REST, always true for SFTP). */
    val supportsResume: Boolean

    /** null = nothing there. */
    fun stat(path: String): RemoteStat?

    /** Entries of a directory (links resolved when the protocol allows it). */
    fun list(path: String): List<RemoteEntry>

    /** The bytes of [path] from [offset] on. Closing the stream ends the transfer. */
    fun open(path: String, offset: Long): InputStream
}

fun interface RemoteConnector {
    /** Connects and logs in (blocking). Throws [RemoteFatalException] for a refused login, [HostKeyRejectedException] for a refused host key. */
    fun connect(target: RemoteTarget, options: RemoteOptions): RemoteSession
}

/** Chooses the implementation for the protocol. */
class DefaultRemoteConnector(
    private val ftp: RemoteConnector,
    private val sftp: RemoteConnector,
) : RemoteConnector {
    override fun connect(target: RemoteTarget, options: RemoteOptions): RemoteSession =
        if (target.protocol == RemoteProtocol.SFTP) sftp.connect(target, options) else ftp.connect(target, options)
}

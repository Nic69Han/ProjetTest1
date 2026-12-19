package app.grappin.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class RemoteFailure { NOT_FOUND, LOGIN, HOST_KEY_NEW, HOST_KEY_CHANGED, CERTIFICATE, INVALID_LINK, OTHER }

sealed interface RemoteResolution {
    /** A file: [resumable] = the server can restart at an offset. */
    data class File(val url: RemoteUrl, val name: String, val size: Long, val resumable: Boolean, val modifiedMs: Long) : RemoteResolution
    /** A folder: [name] is the folder's name; [tree] its files. */
    data class Directory(val url: RemoteUrl, val name: String, val tree: RemoteTree, val resumable: Boolean) : RemoteResolution
    data class Failed(val failure: RemoteFailure, val message: String) : RemoteResolution
}

/** Maps an exception of a connection to what the UI can explain. Messages never contain a link with credentials. */
fun failureOf(e: Throwable): RemoteResolution.Failed = when (e) {
    is HostKeyRejectedException -> RemoteResolution.Failed(if (e.changed) RemoteFailure.HOST_KEY_CHANGED else RemoteFailure.HOST_KEY_NEW, e.message.orEmpty())
    is CertificateRejectedException -> RemoteResolution.Failed(RemoteFailure.CERTIFICATE, e.message.orEmpty())
    is RemoteFatalException -> RemoteResolution.Failed(
        when {
            e.message.orEmpty().startsWith("Login") || e.message.orEmpty().contains("user name") -> RemoteFailure.LOGIN
            e.message.orEmpty().contains("not found", true) || e.message.orEmpty().contains("550") -> RemoteFailure.NOT_FOUND
            else -> RemoteFailure.OTHER
        },
        RemoteUrls.scrub(e.message.orEmpty()),
    )
    else -> RemoteResolution.Failed(RemoteFailure.OTHER, RemoteUrls.scrub(e.message ?: e.javaClass.simpleName))
}

/**
 * Everything the Links tab and the engine need to talk to FTP / FTPS / SFTP servers: login lookup (saved accounts), options from
 * the settings, the per-server connection limit, and the resolution of a link into a file or a folder.
 */
class RemoteService(
    private val connector: RemoteConnector,
    private val store: ServerStore,
    private val options: () -> RemoteOptions,
    private val maxPerServer: () -> Int,
) {
    private data class Gate(val limit: Int, val semaphore: Semaphore)
    private val gates = ConcurrentHashMap<String, Gate>()

    fun targetFor(url: RemoteUrl): RemoteTarget = ServerMatch.target(url, store.all())

    /** A connection counts against the limit of its server until [block] returns (each segment of a download has its own). */
    suspend fun <T> withSession(target: RemoteTarget, block: suspend (RemoteSession) -> T): T {
        val limit = maxPerServer().coerceIn(1, 8)
        val gate = gates.compute(target.serverKey) { _, g -> if (g != null && g.limit == limit) g else Gate(limit, Semaphore(limit)) }!!
        return gate.semaphore.withPermit {
            val session = withContext(Dispatchers.IO) { connector.connect(target, options()) }
            try { block(session) } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { runCatching { session.close() } } }
        }
    }

    suspend fun resolve(link: String, includeSubfolders: Boolean): RemoteResolution {
        val url = RemoteUrls.parse(link) ?: return RemoteResolution.Failed(RemoteFailure.INVALID_LINK, "Not a valid link")
        val target = targetFor(url)
        val path = ServerMatch.startPath(url, store.all())
        return try {
            withSession(target) { s ->
                withContext(Dispatchers.IO) {
                    val st = if (url.isDirectoryHint || path.endsWith("/")) RemoteStat(true, -1) else s.stat(path)
                    when {
                        st == null -> RemoteResolution.Failed(RemoteFailure.NOT_FOUND, "File not found")
                        st.isDir -> {
                            val tree = RemotePackager.walk(path, includeSubfolders) { dir -> s.list(dir) }
                            val dirName = path.trimEnd('/').substringAfterLast('/').ifBlank { url.host }
                            RemoteResolution.Directory(url, dirName, tree, s.supportsResume)
                        }
                        else -> RemoteResolution.File(url, path.substringAfterLast('/'), st.size, s.supportsResume, st.modifiedMs)
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failureOf(e)
        }
    }

    /** True when using [url] sends a password in clear text (plain FTP with a login). */
    fun sendsPlainPassword(link: String): Boolean = RemoteUrls.parse(link)?.let { targetFor(it).sendsPlainPassword } ?: false
}

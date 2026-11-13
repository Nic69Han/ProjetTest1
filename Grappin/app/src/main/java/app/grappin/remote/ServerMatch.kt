package app.grappin.remote

/** A saved server: how to log in and where to start. The secrets stay inside [ServerStore] and the connection code. */
data class ServerAccount(
    val id: String,
    val label: String,
    val host: String,
    val port: Int,
    val protocol: RemoteProtocol,
    val username: String,
    val password: String? = null,
    /** PEM text of an SSH private key (SFTP only). */
    val privateKey: String? = null,
    val passphrase: String? = null,
    /** Folder used for links without a path; "" = the root. */
    val defaultFolder: String = "",
) {
    val serverKey: String get() = RemoteUrls.serverKey(host, port)
    val hasSecret: Boolean get() = !password.isNullOrEmpty() || !privateKey.isNullOrEmpty()

    /** toString never prints a secret. */
    override fun toString() = "ServerAccount($label, ${protocol.scheme}://$host:$port, user=$username)"
}

/** What a connection needs: where, as whom, and with which secret. */
data class RemoteTarget(
    val protocol: RemoteProtocol,
    val host: String,
    val port: Int,
    val user: String?,
    val password: String?,
    val privateKey: String?,
    val passphrase: String?,
) {
    val serverKey: String get() = RemoteUrls.serverKey(host, port)
    /** A password is about to travel unencrypted. */
    val sendsPlainPassword: Boolean get() = protocol == RemoteProtocol.FTP && !user.isNullOrEmpty() && !password.isNullOrEmpty() && !isAnonymous
    val isAnonymous: Boolean get() = user.isNullOrEmpty() || user.equals("anonymous", true) || user.equals("ftp", true)
    override fun toString() = "RemoteTarget(${protocol.scheme}://$host:$port, user=$user)"
}

object ServerMatch {
    /**
     * The account a link should use: same protocol, host and port. A link that names a user picks that user's account
     * (without a name: the first account of the server). Null when there is none.
     */
    fun find(accounts: List<ServerAccount>, url: RemoteUrl): ServerAccount? {
        val same = accounts.filter { it.protocol == url.protocol && it.host.equals(url.host, ignoreCase = true) && it.port == url.port }
        if (same.isEmpty()) return null
        return if (url.user != null) same.firstOrNull { it.username == url.user } else same.firstOrNull()
    }

    /**
     * Credentials for [url]: what the link itself carries wins; a user without password takes the saved account's password;
     * no user at all takes the saved account; otherwise anonymous (FTP) / none (SFTP).
     */
    fun target(url: RemoteUrl, accounts: List<ServerAccount>): RemoteTarget {
        val acc = find(accounts, url)
        val user = url.user ?: acc?.username
        val usePassword = url.password ?: if (acc != null && (url.user == null || url.user == acc.username)) acc.password else null
        val key = if (acc != null && (url.user == null || url.user == acc.username) && url.password == null) acc.privateKey else null
        val pass = if (key != null) acc?.passphrase else null
        return RemoteTarget(url.protocol, url.host, url.port, user, usePassword, key, pass)
    }

    /** Path to use: the link's own, else the account's default folder, else "/". */
    fun startPath(url: RemoteUrl, accounts: List<ServerAccount>): String {
        if (url.path.isNotEmpty()) return url.path
        val def = find(accounts, url)?.defaultFolder.orEmpty().trim()
        return when {
            def.isEmpty() -> "/"
            def.startsWith("/") -> def.trimEnd('/').let { if (it.isEmpty()) "/" else "$it/" }
            else -> "/" + def.trimEnd('/') + "/"
        }
    }
}

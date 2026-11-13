package app.grappin.remote

import app.grappin.accounts.CookieCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** A saved server as the Accounts page lists it: no secret in it. */
data class ServerSummary(
    val id: String, val label: String, val host: String, val port: Int, val protocol: RemoteProtocol,
    val username: String, val hasPassword: Boolean, val hasKey: Boolean, val defaultFolder: String,
)

/**
 * The saved FTP / FTPS / SFTP servers (and the SFTP host keys the user trusted), encrypted at rest in one file with
 * [cipher] (AES-GCM, Android Keystore key). The file lives in noBackupFilesDir and is excluded from backups, diagnostics and
 * the JSON backup. A file that cannot be decrypted is treated as empty and removed. Never logs a secret. Thread-safe.
 */
class ServerStore(private val file: File, private val cipher: CookieCipher) {
    private val lock = Any()
    private var loaded = false
    private var accounts: List<ServerAccount> = emptyList()
    private var hostKeys: Map<String, HostKeyInfo> = emptyMap()

    private val _servers = MutableStateFlow<List<ServerSummary>>(emptyList())
    val servers: StateFlow<List<ServerSummary>> = _servers.asStateFlow()

    fun load() = synchronized(lock) { ensureLoaded() }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (file.exists()) {
            try {
                val json = JSONObject(String(cipher.decrypt(file.readBytes()), Charsets.UTF_8))
                val arr = json.optJSONArray("servers") ?: JSONArray()
                val list = ArrayList<ServerAccount>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val proto = RemoteProtocol.fromScheme(o.optString("protocol")) ?: continue
                    list += ServerAccount(
                        o.getString("id"), o.optString("label"), o.getString("host"), o.optInt("port", proto.defaultPort), proto,
                        o.optString("user"), o.optStringOrNull("password"), o.optStringOrNull("key"), o.optStringOrNull("passphrase"),
                        o.optString("folder"),
                    )
                }
                accounts = list
                val hk = HashMap<String, HostKeyInfo>()
                json.optJSONObject("hostKeys")?.let { j -> j.keys().forEach { k -> j.optJSONObject(k)?.let { o -> hk[k] = HostKeyInfo(o.optString("t"), o.optString("f")) } } }
                hostKeys = hk
            } catch (e: Exception) {
                runCatching { file.delete() }
                accounts = emptyList(); hostKeys = emptyMap()
            }
        }
        publish()
    }

    private fun JSONObject.optStringOrNull(k: String): String? = if (has(k) && !isNull(k)) optString(k).ifEmpty { null } else null

    private fun publish() {
        _servers.value = accounts.map {
            ServerSummary(it.id, it.label, it.host, it.port, it.protocol, it.username, !it.password.isNullOrEmpty(), !it.privateKey.isNullOrEmpty(), it.defaultFolder)
        }
    }

    private fun persist() {
        val json = JSONObject().put("v", 1)
            .put("servers", JSONArray().also { a ->
                accounts.forEach { s ->
                    a.put(JSONObject().put("id", s.id).put("label", s.label).put("host", s.host).put("port", s.port).put("protocol", s.protocol.scheme)
                        .put("user", s.username).put("password", s.password ?: JSONObject.NULL).put("key", s.privateKey ?: JSONObject.NULL)
                        .put("passphrase", s.passphrase ?: JSONObject.NULL).put("folder", s.defaultFolder))
                }
            })
            .put("hostKeys", JSONObject().also { o -> hostKeys.forEach { (k, v) -> o.put(k, JSONObject().put("t", v.type).put("f", v.fingerprint)) } })
        if (accounts.isEmpty() && hostKeys.isEmpty()) { file.delete(); return }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(cipher.encrypt(json.toString().toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) { tmp.delete(); throw java.io.IOException("cannot save the servers") } }
    }

    /** Every account, secrets included: only for the connection code. */
    fun all(): List<ServerAccount> = synchronized(lock) { ensureLoaded(); accounts }

    fun get(id: String): ServerAccount? = all().firstOrNull { it.id == id }

    /**
     * Adds ([ServerAccount.id] blank) or replaces an account. For an existing one, a null [password] / [privateKey] /
     * [passphrase] keeps the saved secret (the edit dialog never shows them); an empty string removes it.
     */
    fun save(a: ServerAccount): ServerAccount = synchronized(lock) {
        ensureLoaded()
        val old = accounts.firstOrNull { it.id == a.id }
        val merged = a.copy(
            id = a.id.ifBlank { UUID.randomUUID().toString() },
            password = if (a.password == null) old?.password else a.password.ifEmpty { null },
            privateKey = if (a.privateKey == null) old?.privateKey else a.privateKey.ifEmpty { null },
            passphrase = if (a.passphrase == null) old?.passphrase else a.passphrase.ifEmpty { null },
            host = a.host.trim().lowercase(), label = a.label.trim().ifEmpty { a.host.trim() },
        )
        accounts = if (old != null) accounts.map { if (it.id == merged.id) merged else it } else accounts + merged
        persist(); publish()
        merged
    }

    fun delete(id: String) = synchronized(lock) {
        ensureLoaded()
        accounts = accounts.filterNot { it.id == id }
        persist(); publish()
    }

    // ---- SFTP host keys

    fun hostKey(serverKey: String): HostKeyInfo? = synchronized(lock) { ensureLoaded(); hostKeys[serverKey] }

    fun putHostKey(serverKey: String, key: HostKeyInfo) = synchronized(lock) {
        ensureLoaded()
        hostKeys = hostKeys + (serverKey to key)
        persist()
    }

    fun forgetHostKey(serverKey: String) = synchronized(lock) {
        ensureLoaded()
        hostKeys = hostKeys - serverKey
        persist()
    }
}

package app.grappin.accounts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The cookies of the signed-in sites, encrypted at rest in one file ([cipher]). Kept in memory once loaded; every change
 * is written back at once (atomically). Expired cookies are pruned on load. A file that cannot be decrypted (the Keystore
 * key is gone, the file is damaged) is treated as empty and removed: the user signs in again.
 * Never logs a cookie value. Thread-safe.
 */
class CookieStore(
    private val file: File,
    private val cipher: CookieCipher,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : AccountAccess {
    private val lock = Any()
    private var loaded = false
    private var cookies: List<StoredCookie> = emptyList()
    private var lastUsed: Map<String, Long> = emptyMap()

    private val _sites = MutableStateFlow<List<Sites.SiteSummary>>(emptyList())
    /** The signed-in sites, for the Accounts page. */
    val sites: StateFlow<List<Sites.SiteSummary>> = _sites.asStateFlow()

    private val nowSec get() = nowMs() / 1000

    /** Reads and decrypts the file now (otherwise on first use). Call from a background thread. */
    fun load() = synchronized(lock) { ensureLoaded() }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        try {
            val json = JSONObject(String(cipher.decrypt(file.readBytes()), Charsets.UTF_8))
            val arr = json.optJSONArray("cookies") ?: JSONArray()
            val list = ArrayList<StoredCookie>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list += StoredCookie(
                    o.getString("d"), o.optBoolean("s"), o.optString("p", "/"), o.optBoolean("x"), o.optBoolean("h"),
                    o.optLong("e"), o.getString("n"), o.optString("v"),
                )
            }
            val lu = HashMap<String, Long>()
            json.optJSONObject("lastUsed")?.let { j -> j.keys().forEach { k -> lu[k] = j.optLong(k) } }
            val pruned = CookieRules.prune(list, nowSec)
            cookies = pruned
            lastUsed = lu
            if (pruned.size != list.size) persist()
        } catch (e: Exception) {
            // Wrong key, truncated or foreign file: nothing usable in it.
            runCatching { file.delete() }
            cookies = emptyList()
            lastUsed = emptyMap()
        }
        publish()
    }

    private fun publish() { _sites.value = Sites.summarize(cookies, lastUsed) }

    private fun persist() {
        val json = JSONObject()
            .put("v", 1)
            .put("cookies", JSONArray().also { a ->
                cookies.forEach { c ->
                    a.put(JSONObject().put("d", c.domain).put("s", c.includeSubdomains).put("p", c.path).put("x", c.secure)
                        .put("h", c.httpOnly).put("e", c.expiresEpochSec).put("n", c.name).put("v", c.value))
                }
            })
            .put("lastUsed", JSONObject(lastUsed))
        if (cookies.isEmpty()) { file.delete(); return }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(cipher.encrypt(json.toString().toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) { tmp.delete(); throw java.io.IOException("cannot save the accounts") } }
    }

    /** Adds [added] (replacing the cookies of the same name, domain and path) and saves. Expired ones are dropped. */
    fun addAll(added: List<StoredCookie>) = synchronized(lock) {
        ensureLoaded()
        cookies = CookieRules.prune(CookieRules.merge(cookies, added), nowSec)
        persist()
        publish()
    }

    /** Signs out of one site (its [Sites.keyOf] key): its cookies are deleted. */
    fun removeSite(key: String) = synchronized(lock) {
        ensureLoaded()
        cookies = cookies.filterNot { Sites.keyOf(it.domain) == key }
        lastUsed = lastUsed - key
        persist()
        publish()
    }

    fun clear() = synchronized(lock) {
        ensureLoaded()
        cookies = emptyList()
        lastUsed = emptyMap()
        persist()
        publish()
    }

    fun isEmpty(): Boolean = synchronized(lock) { ensureLoaded(); cookies.isEmpty() }

    override fun hasAccount(host: String): Boolean = synchronized(lock) {
        ensureLoaded()
        val key = Sites.keyOf(host)
        cookies.any { Sites.keyOf(it.domain) == key && !it.isExpired(nowSec) }
    }

    override fun cookieValue(host: String, name: String): String? = synchronized(lock) {
        ensureLoaded()
        CookieRules.forRequest(cookies, host, "/", true, nowSec).firstOrNull { it.name == name }?.value
    }

    /** The Cookie header for a request to [host]/[path], or null when no stored cookie applies. Marks the site as used. */
    fun headerFor(host: String, path: String, https: Boolean): String? {
        val matched: List<StoredCookie>
        synchronized(lock) {
            ensureLoaded()
            if (cookies.isEmpty()) return null
            matched = CookieRules.forRequest(cookies, host, path, https, nowSec)
            if (matched.isNotEmpty()) markUsedLocked(Sites.keyOf(host))
        }
        return CookieRules.header(matched)
    }

    /** The cookies the media engine gets for a page on [host] (all the domains of the site). Marks the site as used. */
    fun cookiesForSite(host: String): List<StoredCookie> = synchronized(lock) {
        ensureLoaded()
        val l = CookieRules.forSite(cookies, host, nowSec)
        if (l.isNotEmpty()) markUsedLocked(Sites.keyOf(host))
        l
    }

    /** At most one write per hour and site: "last used" does not need more and requests are frequent. */
    private fun markUsedLocked(key: String) {
        val now = nowMs()
        val prev = lastUsed[key]
        if (prev != null && now - prev < USED_GRANULARITY_MS) return
        lastUsed = lastUsed + (key to now)
        runCatching { persist() }
        publish()
    }

    private companion object { const val USED_GRANULARITY_MS = 3_600_000L }
}

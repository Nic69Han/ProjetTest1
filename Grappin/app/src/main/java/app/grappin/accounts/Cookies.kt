package app.grappin.accounts

/**
 * One cookie of a signed-in site. [domain] is stored lower-case without the leading dot; [includeSubdomains] says whether
 * it is a "domain cookie" (sent to subdomains too) or a host-only one. [expiresEpochSec] 0 = session cookie (kept until sign-out).
 * [toString] never shows the value: cookies give access to an account and must not reach a log by accident.
 */
data class StoredCookie(
    val domain: String,
    val includeSubdomains: Boolean,
    val path: String,
    val secure: Boolean,
    val httpOnly: Boolean,
    val expiresEpochSec: Long,
    val name: String,
    val value: String,
) {
    val isSession: Boolean get() = expiresEpochSec == 0L
    fun isExpired(nowSec: Long): Boolean = expiresEpochSec != 0L && expiresEpochSec <= nowSec
    /** Same cookie slot (RFC 6265 5.3: name + domain + path), whatever its value. */
    fun sameSlot(o: StoredCookie) = name == o.name && domain == o.domain && path == o.path
    override fun toString() = "StoredCookie(domain=$domain, path=$path, name=$name, value=<hidden>)"
}

/** Domain / path / secure matching and selection of the cookies of one request (RFC 6265). Pure and unit-tested. */
object CookieRules {
    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    fun normalizeDomain(d: String): String = d.trim().trimStart('.').lowercase()

    private fun isIp(host: String) = IPV4.matches(host) || host.contains(':')

    /** RFC 6265 5.1.3: identical, or (domain cookie and) the host ends with ".domain"; never by suffix for IP addresses. */
    fun domainMatches(host: String, cookie: StoredCookie): Boolean {
        val h = host.trim().lowercase().trimEnd('.')
        val d = cookie.domain
        if (h.isEmpty() || d.isEmpty()) return false
        if (h == d) return true
        return cookie.includeSubdomains && !isIp(h) && h.endsWith(".$d")
    }

    /** RFC 6265 5.1.4. */
    fun pathMatches(requestPath: String, cookiePath: String): Boolean {
        val rp = requestPath.ifEmpty { "/" }.let { if (it.startsWith("/")) it else "/$it" }
        val cp = cookiePath.ifEmpty { "/" }
        if (rp == cp) return true
        if (!rp.startsWith(cp)) return false
        return cp.endsWith("/") || rp[cp.length] == '/'
    }

    /** Cookies to send with a request, longest path first (RFC 6265 5.4); "secure" cookies only over https. */
    fun forRequest(cookies: List<StoredCookie>, host: String, path: String, https: Boolean, nowSec: Long): List<StoredCookie> =
        cookies.withIndex()
            .filter { (_, c) -> !c.isExpired(nowSec) && (!c.secure || https) && domainMatches(host, c) && pathMatches(path, c.path) }
            .sortedWith(compareByDescending<IndexedValue<StoredCookie>> { it.value.path.length }.thenBy { it.index })
            .map { it.value }

    /** The value of the Cookie request header, or null when no cookie applies. */
    fun header(cookies: List<StoredCookie>): String? =
        cookies.takeIf { it.isNotEmpty() }?.joinToString("; ") { "${it.name}=${it.value}" }

    fun headerFor(cookies: List<StoredCookie>, host: String, path: String, https: Boolean, nowSec: Long): String? =
        header(forRequest(cookies, host, path, https, nowSec))

    /** Drops the expired cookies (session cookies stay). */
    fun prune(cookies: List<StoredCookie>, nowSec: Long): List<StoredCookie> = cookies.filterNot { it.isExpired(nowSec) }

    /** [old] with the cookies of [added] replacing the ones of the same slot. */
    fun merge(old: List<StoredCookie>, added: List<StoredCookie>): List<StoredCookie> {
        val out = old.filter { o -> added.none { it.sameSlot(o) } }.toMutableList()
        // Later duplicates inside [added] win.
        for (c in added) { out.removeAll { it.sameSlot(c) }; out += c }
        return out
    }

    /**
     * Cookies for the engine of one site (all its domains, path and secure flag ignored: the engine follows redirects
     * and media hosts by itself): every cookie that belongs to the same site as [host] (see [Sites.keyOf]).
     */
    fun forSite(cookies: List<StoredCookie>, host: String, nowSec: Long): List<StoredCookie> {
        val key = Sites.keyOf(host)
        return cookies.filter { !it.isExpired(nowSec) && Sites.keyOf(it.domain) == key }
    }
}

package app.grappin.accounts

/** Where to offer a sign-in for a site that has one: [startUrl] null = no in-app browser (Google blocks it): the cookies.txt import is the way. */
data class SignInOffer(val siteKey: String, val label: String, val startUrl: String?)

/** Site grouping, the domains to read after a sign-in, and what a signed-in site looks like in the list. Pure and unit-tested. */
object Sites {
    private class Group(val key: String, val label: String, val domains: List<String>, val startUrl: String?)

    private val GROUPS = listOf(
        Group("soundcloud.com", "SoundCloud", listOf("soundcloud.com"), "https://soundcloud.com/"),
        // Google blocks sign-in inside an app's WebView: no start URL, the cookies.txt import is the way.
        Group("youtube.com", "YouTube", listOf("youtube.com", "youtu.be", "youtube-nocookie.com", "google.com"), null),
    )

    const val SOUNDCLOUD = "soundcloud.com"
    const val YOUTUBE = "youtube.com"
    private val SOUNDCLOUD_READ = listOf("soundcloud.com", "m.soundcloud.com", "secure.soundcloud.com", "api-v2.soundcloud.com", "api-auth.soundcloud.com")
    private val SECOND_LEVEL = setOf("co", "com", "org", "net", "gov", "edu", "ac", "or", "ne", "go")
    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    private fun group(host: String): Group? {
        val h = host.lowercase().trimStart('.').trimEnd('.')
        return GROUPS.firstOrNull { g -> g.domains.any { h == it || h.endsWith(".$it") } }
    }

    /**
     * The registrable domain of [host] ("www.example.com" -> "example.com", "a.b.example.co.uk" -> "example.co.uk").
     * Without a public-suffix list: the last two labels, three when the second-to-last is a common second-level label
     * under a two-letter country code. Good enough to group cookies; never used to decide what is sent where.
     */
    fun registrableDomain(host: String): String {
        val h = host.lowercase().trim().trimStart('.').trimEnd('.')
        if (h.isEmpty() || IPV4.matches(h) || h.contains(':')) return h
        val l = h.split('.')
        if (l.size <= 2) return h
        val three = l.last().length == 2 && l[l.size - 2] in SECOND_LEVEL
        return l.takeLast(if (three) 3 else 2).joinToString(".")
    }

    /** The site a host belongs to: a known group's key (YouTube and Google cookies are one site) or the registrable domain. */
    fun keyOf(host: String): String = group(host)?.key ?: registrableDomain(host)

    /** Name shown for [key]: "SoundCloud", "YouTube", or the domain itself. */
    fun labelOf(key: String): String = GROUPS.firstOrNull { it.key == key }?.label ?: key

    /** A sign-in offer for a host of a known site (SoundCloud, YouTube), else null. */
    fun offerFor(host: String): SignInOffer? = group(host)?.let { SignInOffer(it.key, it.label, it.startUrl) }

    /** Host of an http(s) URL typed by the user (a missing scheme is taken as https), or null when it is not a usable site address. */
    fun hostOf(input: String): String? {
        val t = input.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        val withScheme = if (Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://""").containsMatchIn(t)) t else "https://$t"
        if (!withScheme.startsWith("http://", true) && !withScheme.startsWith("https://", true)) return null
        val host = Regex("""^[a-zA-Z]+://(?:[^/?#@]*@)?([^/?#:]+)""").find(withScheme)?.groupValues?.get(1)?.lowercase() ?: return null
        return host.takeIf { it.contains('.') && Regex("""^[a-z0-9.-]+$""").matches(it) && !it.startsWith(".") && !it.endsWith(".") }
    }

    /** The URL the in-app browser opens for a typed address (https unless the user wrote http). */
    fun startUrlFor(input: String): String? {
        if (hostOf(input) == null) return null
        val t = input.trim()
        return if (t.startsWith("http://", true) || t.startsWith("https://", true)) t else "https://$t"
    }

    /**
     * Hosts whose cookies are read from the browser when the user taps Done: SoundCloud has a fixed list, any other site the
     * registrable parent domain and the entered host (parent first, so subdomain reads only add what is specific to them).
     */
    fun domainsToRead(startUrl: String): List<String> {
        val host = hostOf(startUrl) ?: return emptyList()
        if (group(host)?.key == SOUNDCLOUD) return SOUNDCLOUD_READ
        val parent = registrableDomain(host)
        return if (parent == host) listOf(host) else listOf(parent, host)
    }

    /**
     * Turns what the WebView's cookie manager returned ("a=b; c=d" for each host read, in the order of [domainsToRead]) into
     * stored cookies. The manager gives only name and value: the attributes are not available, so a cookie read for a host
     * is stored for that host (and its subdomains), path "/", secure, as a session cookie (kept until sign-out).
     * A cookie already provided by an earlier read with the same name and value is not repeated for a subdomain.
     */
    fun cookiesFromReads(reads: List<Pair<String, String?>>): List<StoredCookie> {
        val out = ArrayList<StoredCookie>()
        val seen = HashSet<Pair<String, String>>()
        for ((domain, header) in reads) {
            val d = CookieRules.normalizeDomain(domain)
            if (d.isEmpty() || header.isNullOrBlank()) continue
            for (part in header.split(';')) {
                val p = part.trim()
                val eq = p.indexOf('=')
                if (eq <= 0) continue
                val name = p.substring(0, eq).trim()
                val value = p.substring(eq + 1).trim()
                if (name.isEmpty() || !seen.add(name to value)) continue
                out += StoredCookie(d, true, "/", true, false, 0L, name, value)
            }
        }
        return out
    }

    /** What the Accounts list shows for one signed-in site. */
    data class SiteSummary(val key: String, val label: String, val domains: List<String>, val cookieCount: Int, val lastUsedMs: Long?)

    fun summarize(cookies: List<StoredCookie>, lastUsed: Map<String, Long>): List<SiteSummary> =
        cookies.groupBy { keyOf(it.domain) }.map { (key, list) ->
            SiteSummary(key, labelOf(key), list.map { it.domain }.distinct().sorted(), list.size, lastUsed[key])
        }.sortedBy { it.label.lowercase() }

    /**
     * Name of the cookie that proves the user is signed in, for sites where it is known (SoundCloud: oauth_token). The
     * sign-in browser saves and closes by itself once it appears, so the user does not depend on tapping Done.
     */
    fun authCookieName(startUrl: String): String? {
        val host = hostOf(startUrl) ?: return null
        return if (group(host)?.key == SOUNDCLOUD) "oauth_token" else null
    }

    /** True when one of the cookie-manager reads holds the [authName] cookie with a non-empty value. */
    fun hasAuthCookie(reads: List<Pair<String, String?>>, authName: String): Boolean =
        reads.any { (_, header) ->
            header?.split(';')?.any { part ->
                val p = part.trim(); val eq = p.indexOf('=')
                eq > 0 && p.substring(0, eq).trim() == authName && p.substring(eq + 1).isNotBlank()
            } == true
        }
}

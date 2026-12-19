package app.grappin.adult

import app.grappin.accounts.Sites
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/*
 * The rules of the section's own browser, as plain Kotlin with no Android class, so that they are tested with made-up addresses: what a
 * page may open, what a sub-resource may load, which hosts are the section's, and which cookies and storage are removed when the browser
 * leaves. The browser's own classes (the window, its client, the purge) only apply these answers.
 */

/** The app's own short list of well-known advertising and tracking hosts (written here by hand, no third-party list is embedded). */
object AdultDenyList {
    val hosts: Set<String> = setOf(
        // display advertising and its exchanges
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com", "adservice.google.com",
        "2mdn.net", "adnxs.com", "adsrvr.org", "advertising.com", "criteo.com", "criteo.net", "pubmatic.com", "rubiconproject.com",
        "openx.net", "casalemedia.com", "smartadserver.com", "adform.net", "amazon-adsystem.com", "yieldmo.com", "moatads.com",
        "taboola.com", "outbrain.com", "mgid.com", "revcontent.com",
        // measurement and tracking
        "scorecardresearch.com", "quantserve.com", "hotjar.com", "mixpanel.com", "segment.io", "branch.io", "adjust.com",
        // pop-ups, pop-unders and redirect networks
        "popads.net", "popcash.net", "propellerads.com", "hilltopads.net", "clickadu.com", "adcash.com", "exoclick.com", "exosrv.com",
        "juicyads.com", "trafficjunky.net", "trafficfactory.biz", "adxpansion.com", "a-ads.com", "adsterra.com",
    )

    /** True for a listed host and for any of its subdomains; never for a host that merely contains a listed name. */
    fun matches(host: String): Boolean {
        val h = host.trim().lowercase(Locale.ROOT).trimEnd('.')
        if (h.isEmpty()) return false
        var d = h
        while (true) {
            if (d in hosts) return true
            val dot = d.indexOf('.')
            if (dot < 0) return false
            d = d.substring(dot + 1)
        }
    }
}

/** Why the browser refused a navigation. */
enum class AdultNavWhy { INVALID, INSECURE, SCHEME, UNSOLICITED }

/** What the browser does with a navigation of the page. */
sealed interface AdultNavDecision {
    data object Allow : AdultNavDecision
    /** [counted]: an unsolicited jump to another site (what a pop-under does) is counted by the shield; a bad scheme is only refused. */
    data class Block(val why: AdultNavWhy, val counted: Boolean = false) : AdultNavDecision
    /** The person tapped a link to another site: ask first, showing the domain only. */
    data class Confirm(val domain: String, val url: String) : AdultNavDecision
}

/** What the browser does with a sub-resource (script, picture, frame, request of the page). */
enum class AdultResourceDecision { PASS, DENY_LISTED, INSECURE, SCHEME }

/** The navigation and sub-resource rules. Pure. */
object AdultWebPolicy {
    /** The scheme of [url] in lower case ("javascript", "intent", "https"...), or "" when there is none. */
    fun schemeOf(url: String): String {
        val i = url.indexOf(':')
        if (i <= 0) return ""
        val s = url.substring(0, i).trim().lowercase(Locale.ROOT)
        return if (s.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) s else ""
    }

    /** The same site: the same registrable domain, or two names of one of the four sites. */
    fun sameSite(a: String?, b: String): Boolean {
        if (a.isNullOrBlank()) return false
        val x = a.lowercase(Locale.ROOT).trimEnd('.')
        val y = b.lowercase(Locale.ROOT).trimEnd('.')
        if (Sites.registrableDomain(x) == Sites.registrableDomain(y)) return true
        val sa = AdultSite.ofHost(x)
        return sa != null && sa == AdultSite.ofHost(y)
    }

    /**
     * A navigation of the main page. https only. The rule for another site, explicit:
     * - a host of the deny list (shield on) is refused and counted, tap or not;
     * - the same site (same registrable domain, or two names of one of the four sites) loads without a question;
     * - another site after a tap of the person is asked (domain only);
     * - another site reached by a server redirect of the page's own navigation ([isRedirect], e.g. the site sending the person to a
     *   consent or verification service, whose `hasGesture` is often false) is asked too: never followed silently, never refused outright;
     * - another site without a tap and without a redirect (a script moving the page: what a pop-under does) is refused and counted.
     * [currentHost] null = nothing is loaded yet (the first page is the one the section chose, and it never goes through here).
     */
    fun navigation(url: String?, hasGesture: Boolean, currentHost: String?, isRedirect: Boolean = false, blocker: Boolean = true): AdultNavDecision {
        if (url.isNullOrBlank()) return AdultNavDecision.Block(AdultNavWhy.INVALID)
        val scheme = schemeOf(url)
        if (scheme == "http") return AdultNavDecision.Block(AdultNavWhy.INSECURE)
        if (scheme != "https") return AdultNavDecision.Block(AdultNavWhy.SCHEME)
        val parsed = url.toHttpUrlOrNull() ?: return AdultNavDecision.Block(AdultNavWhy.INVALID)
        val host = parsed.host
        if (blocker && AdultDenyList.matches(host)) return AdultNavDecision.Block(AdultNavWhy.UNSOLICITED, counted = true)
        if (currentHost == null || sameSite(currentHost, host)) return AdultNavDecision.Allow
        if (!hasGesture && !isRedirect) return AdultNavDecision.Block(AdultNavWhy.UNSOLICITED, counted = true)
        return AdultNavDecision.Confirm(Sites.registrableDomain(host), parsed.toString())
    }

    /** A frame inside the page: https only (a captcha or a player sits in a frame of another host, which is fine). */
    fun frameNavigation(url: String?): AdultNavDecision {
        if (url.isNullOrBlank()) return AdultNavDecision.Block(AdultNavWhy.INVALID)
        return when (schemeOf(url)) {
            "https", "about", "data", "blob" -> AdultNavDecision.Allow
            "http" -> AdultNavDecision.Block(AdultNavWhy.INSECURE)
            else -> AdultNavDecision.Block(AdultNavWhy.SCHEME)
        }
    }

    /** A sub-resource: nothing in clear text, nothing but the web's own schemes, nothing of the deny list (when the shield is on). */
    fun resource(url: String, blocker: Boolean): AdultResourceDecision {
        return when (schemeOf(url)) {
            "https", "wss" -> {
                val host = url.toHttpUrlOrNull()?.host ?: url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore(':')
                if (blocker && AdultDenyList.matches(host)) AdultResourceDecision.DENY_LISTED else AdultResourceDecision.PASS
            }
            "data", "blob", "about" -> AdultResourceDecision.PASS
            "http", "ws" -> AdultResourceDecision.INSECURE
            else -> AdultResourceDecision.SCHEME
        }
    }
}

/** The state of the shield of one browser opening: the switch, the counter, the page's host, the hosts it touched. Thread-safe. */
class AdultWebGuard {
    @Volatile var blocker: Boolean = true
    private val _blocked = MutableStateFlow(0)
    /** Advertisements, trackers, pop-ups and unsolicited jumps refused since the browser opened. */
    val blocked: StateFlow<Int> = _blocked.asStateFlow()
    @Volatile var currentHost: String? = null
    private val seen = ConcurrentHashMap.newKeySet<String>()

    /** The hosts of the pages shown and of the sub-resources of the section's own sites (what the purge cleans afterwards). */
    val visited: Set<String> get() = seen.toSet()

    private fun count() { _blocked.value = _blocked.value + 1 }

    fun noteHost(host: String?) { val h = host?.lowercase(Locale.ROOT)?.trimEnd('.'); if (!h.isNullOrEmpty() && seen.size < MAX_HOSTS) seen += h }

    fun onNavigation(url: String?, hasGesture: Boolean, isRedirect: Boolean = false): AdultNavDecision {
        val d = AdultWebPolicy.navigation(url, hasGesture, currentHost, isRedirect, blocker)
        if (d is AdultNavDecision.Block && d.counted) count()
        if (d is AdultNavDecision.Allow) url?.toHttpUrlOrNull()?.host?.let { noteHost(it) }
        return d
    }

    fun onFrame(url: String?): AdultNavDecision = AdultWebPolicy.frameNavigation(url)

    /** True when the sub-resource must be answered with nothing. Counted when it is an advertisement or a tracker. */
    fun onResource(url: String, mainFrame: Boolean): Boolean {
        val d = AdultWebPolicy.resource(url, blocker && !mainFrame)
        if (d == AdultResourceDecision.PASS) {
            url.toHttpUrlOrNull()?.host?.let { h -> if (AdultSite.ofHost(h) != null) noteHost(h) }
            return false
        }
        if (d == AdultResourceDecision.DENY_LISTED) count()
        return true
    }

    /** A window the page tried to open: refused, always, and counted. */
    fun onPopup() = count()

    companion object { private const val MAX_HOSTS = 64 }
}

/** Where the browser starts, and which names of a site belong to it. Pure. */
object AdultWebHosts {
    /** The page the browser opens for [site]: the page of the failing video when it is the site's own, else the site's home. */
    fun startUrl(site: AdultSite, pageUrl: String? = null): String {
        val page = pageUrl?.takeIf { AdultWebPolicy.schemeOf(it) == "https" }?.toHttpUrlOrNull()
        if (page != null && page.port == 443 && AdultSite.ofHost(page.host) == site) return page.toString()
        return home(site)
    }

    fun home(site: AdultSite): String = when (site) {
        AdultSite.PORNHUB -> "https://www.pornhub.com/"
        AdultSite.REDTUBE -> "https://www.redtube.com/"
        AdultSite.YOUPORN -> "https://www.youporn.com/"
        AdultSite.XHAMSTER -> "https://xhamster.com/"
    }

    /** The names whose cookies are read when the person is done: each name of the site, its `www`, `api` and `m` forms, and what the page showed. */
    fun readHosts(site: AdultSite, visited: Set<String> = emptySet()): List<String> {
        val base = site.hosts.flatMap { listOf(it, "www.$it", "api.$it", "m.$it") }
        return (base + visited.filter { site.ownsHost(it) }).map { it.lowercase(Locale.ROOT) }.distinct()
    }

    fun isStartAllowed(url: String, site: AdultSite): Boolean {
        val u: HttpUrl = url.toHttpUrlOrNull() ?: return false
        return u.isHttps && u.port == 443 && site.ownsHost(u.host)
    }
}

/** What the browser's cleaning removes, and from where. Pure: the names of the cookies come from what the cookie store says for a host. */
object AdultPurgePlan {
    private val EPOCH = "Thu, 01 Jan 1970 00:00:00 GMT"

    /** True for a host the purge may clean: one of the four sites' names, or a page the person was taken to, but never the accounts' sites. */
    fun cleanable(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT).trimEnd('.')
        if (h.isEmpty()) return false
        if (AdultSite.ofHost(h) != null) return true
        // Sign-in sites of the accounts (and the domains their cookies live on) are never touched.
        return Sites.offerFor(h) == null && Sites.keyOf(h) !in setOf(Sites.SOUNDCLOUD, Sites.YOUTUBE)
    }

    /** Every name of the four sites, then the visited ones that may be cleaned. */
    fun hosts(visited: Set<String> = emptySet()): List<String> =
        (AdultSite.entries.flatMap { AdultWebHosts.readHosts(it) } + visited).map { it.lowercase(Locale.ROOT).trimEnd('.') }.filter { cleanable(it) }.distinct()

    /** The origins whose storage is deleted (`https://host`). */
    fun origins(hosts: List<String>): List<String> = hosts.filter { cleanable(it) }.map { "https://$it" }.distinct()

    /** The names of the cookies in a "a=b; c=d" read. */
    fun names(header: String?): List<String> =
        header.orEmpty().split(';').mapNotNull { p -> p.substringBefore('=', "").trim().takeIf { it.isNotEmpty() && p.contains('=') } }.distinct()

    /**
     * What overwrites each cookie of [host] with an expired one: pairs (address, "Set-Cookie" text). The address is that of the host only;
     * a cookie is keyed by its name, its domain and its path, and the read gives the name only, so each name is written for the host alone,
     * for the host as a domain (`Domain=www.site`) and for its registrable domain, with `Path=/`. A cookie of another path is not in a read
     * of `/` and is not replaced here (what is left of it is a cookie of the site only, never sent to another one).
     */
    fun expiries(host: String, header: String?): List<Pair<String, String>> {
        val h = host.lowercase(Locale.ROOT).trimEnd('.')
        if (!cleanable(h)) return emptyList()
        val url = "https://$h/"
        val domains = listOf(h, Sites.registrableDomain(h)).distinct()
        val tail = "=; Max-Age=0; Expires=$EPOCH; Path=/; Secure"
        return names(header).flatMap { n -> listOf(url to (n + tail)) + domains.map { d -> url to (n + tail + "; Domain=" + d) } }
    }
}

/**
 * What the browser is opened for: a site of the section and the https page to start on (always one of that site's own). Each opening is its
 * own object (compared by identity, not a data class), so that the late close of one opening never closes a newer one on the same page.
 */
class AdultWebTarget(val site: AdultSite, val url: String, /** Opened to watch one video: "Done" shows only the video (see [AdultVideoFlow]). */ val video: Boolean = false)

/** The one boolean of the browser: set when it opens, cleared once its cleaning ran. At the start of the process it decides whether to clean again. */
object AdultWebStart {
    /** Cleans (and clears the flag) only when [isDirty]; a cleaning that fails leaves the flag, so the next start tries again. Returns whether it ran. */
    suspend fun run(isDirty: () -> Boolean, purge: suspend () -> Unit, clear: () -> Unit): Boolean {
        if (!isDirty()) return false
        purge()
        clear()
        return true
    }
}

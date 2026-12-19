package app.grappin.adult

import app.grappin.accounts.CookieRules
import app.grappin.accounts.CookieTempFiles
import app.grappin.accounts.StoredCookie
import app.grappin.engine.media.RunSession
import app.grappin.engine.media.YtDlpArgs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** What the list shows of the session: only whether one is used, and for which sites (never a cookie). */
data class AdultSessionState(val sites: Set<AdultSite> = emptySet()) {
    val active: Boolean get() = sites.isNotEmpty()
}

/**
 * The session the person built in the section's browser: the cookies of the sites it was done for, and the browser's own user agent, held in
 * memory only. Never written to the disk, never given to the accounts' store, erased with the section's lock or the "Erase" chip.
 * What it is used for: the section's lists, the engine's page lookups (as a temporary file, see [AdultSessionFiles]) and nothing else.
 */
class AdultWebSession(private val nowSec: () -> Long = { System.currentTimeMillis() / 1000 }) {
    private class Held(val cookies: List<StoredCookie>, val userAgent: String?)

    @Volatile private var held = Held(emptyList(), null)
    private val _state = MutableStateFlow(AdultSessionState())
    val state: StateFlow<AdultSessionState> = _state.asStateFlow()

    /**
     * Keeps [cookies] as the session of [site]: the cookies of that site replace the ones held for it, those of the other sites stay, and
     * a cookie that does not belong to [site] is dropped. Returns how many were kept. Without any cookie nothing changes.
     */
    @Synchronized fun set(site: AdultSite, cookies: List<StoredCookie>, userAgent: String?): Int {
        val mine = CookieRules.prune(cookies.filter { site.ownsHost(it.domain) }, nowSec())
        if (mine.isEmpty()) return 0
        val others = held.cookies.filter { AdultSite.ofHost(it.domain) != site }
        val ua = userAgent?.trim()?.takeIf { it.isNotEmpty() && it.none { c -> c == '\n' || c == '\r' } } ?: held.userAgent
        held = Held(others + mine, ua)
        publish()
        return mine.size
    }

    private fun publish() {
        val sites = held.cookies.mapNotNull { AdultSite.ofHost(it.domain) }.toSet()
        _state.value = AdultSessionState(sites)
    }

    val active: Boolean get() = _state.value.active

    /** The browser's own user agent, while a session is used: sent by the lists and handed to the engine, the same string. */
    fun userAgent(): String? = if (active) held.userAgent else null

    /** The cookies the session holds for a request of a list (RFC 6265 selection; a host that is not one of the sites gets none). */
    fun cookiesFor(url: HttpUrl): List<StoredCookie> {
        if (!AdultHttpRules.allowed(url)) return emptyList()
        return CookieRules.forRequest(held.cookies, url.host, url.encodedPath, url.isHttps, nowSec())
    }

    /** The cookies the engine may get for a page: those of that page's site only, none for another address. */
    fun cookiesForPage(pageUrl: String): List<StoredCookie> {
        val host = Regex("""^https://([^/:?#@]+)""", RegexOption.IGNORE_CASE).find(pageUrl.trim())?.groupValues?.get(1) ?: return emptyList()
        val site = AdultSite.ofHost(host) ?: return emptyList()
        return CookieRules.prune(held.cookies.filter { AdultSite.ofHost(it.domain) == site }, nowSec())
    }

    /** Forgets everything. */
    @Synchronized fun clear() {
        held = Held(emptyList(), null)
        publish()
    }

    override fun toString() = "AdultWebSession(cookies=${held.cookies.size})"
}

/**
 * The cookie jar of the section's list requests, in memory: the session's cookies (only toward the four sites, with the usual domain, path
 * and secure rules) merged with the sites' own click-through flag when the person confirmed "18 or older" in the app. A cookie the same
 * name wins from the session. Nothing a site sends is kept: [saveFromResponse] ignores it.
 */
class AdultSessionJar(private val session: AdultWebSession, private val consent: () -> Boolean) : CookieJar {
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        // Every hop (a redirect included) goes through here: another host, another port or clear text gets nothing.
        if (!AdultHttpRules.allowed(url)) return emptyList()
        val fromSession = session.cookiesFor(url)
        val names = fromSession.map { it.name }.toSet()
        val flag = AdultConsent.cookieFor(AdultSite.ofHost(url.host), consent()).orEmpty()
            .split(';').mapNotNull { p -> p.trim().takeIf { '=' in it }?.let { it.substringBefore('=') to it.substringAfter('=') } }
            .filter { (n, _) -> n !in names }
        return (fromSession.map { it.name to it.value } + flag).mapNotNull { (n, v) -> runCatching { Cookie.Builder().name(n).value(v).hostOnlyDomain(url.host).build() }.getOrNull() }
    }
}

/** The arguments the engine gets for a run of the section. Pure. */
object AdultRunArgs {
    /** `--cookies <file>` when a file holds the cookies of the page, and `--user-agent` when a session is used: the same string as the lists. */
    fun of(cookieFile: File?, userAgent: String?): List<String> =
        (cookieFile?.let { YtDlpArgs.cookies(it.absolutePath) } ?: emptyList()) + (userAgent?.let { YtDlpArgs.userAgent(it) } ?: emptyList())
}

/**
 * The temporary cookies file of a run of the engine: written in the section's private folder (readable by the app alone) from the session's
 * cookies for that page only, deleted right after the run whatever its end, and swept at the lock and when the section starts.
 */
class AdultSessionFiles(dir: File, private val session: AdultWebSession) {
    private val temp = CookieTempFiles(dir)
    private val live = ConcurrentHashMap.newKeySet<File>()

    /** What to give the engine for [pageUrl]. Always a session (even an empty one): the accounts' cookies are never read by a run of the section. */
    fun runFor(pageUrl: String): RunSession {
        val file = runCatching { temp.write(session.cookiesForPage(pageUrl)) }.getOrNull()
        if (file != null) live += file
        return RunSession(AdultRunArgs.of(file, session.userAgent())) { if (file != null) { live -= file; temp.delete(file) } }
    }

    /** The files of the runs in progress (the tests look at it). */
    fun pending(): Int = live.size

    /** Deletes every file of the folder (the lock, the start of the section). */
    fun sweepAll(): Int { live.clear(); return temp.sweep(0) }
}

package app.grappin.explorer

import app.grappin.streaming.BoundedBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.Proxy
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit

/**
 * Which addresses a podcast feed or an episode's audio may have. The show feeds and the audio files are on the publishers' own servers, so any
 * https host is accepted, but never an address inside the phone's network (loopback, private, link-local, ...), never http, never a login in
 * the address; and a redirect is checked like the first address, at most [MAX_REDIRECTS] of them. Pure and unit-tested.
 */
object PodcastHosts {
    const val MAX_REDIRECTS = 3

    /** A label that is a number (decimal, octal or 0x-hex): no top-level domain is one, so a host ending with one is an IP number in disguise. */
    private val NUMERIC_LABEL = Regex("^(0x[0-9a-f]*|[0-9]+)$")
    private val DOTTED_QUAD = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    /** True when [a] is a public internet address: not any / loopback / private / link-local / multicast, not carrier-grade NAT, not unique-local IPv6, not reserved. */
    fun isPublicAddress(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
        val b = a.address
        if (b.size == 4) {
            val x = b[0].toInt() and 0xFF
            val y = b[1].toInt() and 0xFF
            return !(x == 0 || (x == 100 && y in 64..127) || (x == 192 && y == 0 && (b[2].toInt() and 0xFF) == 0) || (x == 198 && y in 18..19) || x >= 240)
        }
        // IPv6: unique-local fc00::/7, and the forms that carry an IPv4 address (checked as the IPv4 they carry): mapped ::ffff:a.b.c.d,
        // compatible ::a.b.c.d, NAT64 64:ff9b::a.b.c.d, and 6to4 2002:aabb:ccdd::.
        val u = IntArray(16) { b[it].toInt() and 0xFF }
        if ((u[0] and 0xFE) == 0xFC) return false
        val zero10 = (0 until 10).all { u[it] == 0 }
        if ((zero10 && u[10] == 0xFF && u[11] == 0xFF) || (zero10 && u[10] == 0 && u[11] == 0) ||
            (u[0] == 0x00 && u[1] == 0x64 && u[2] == 0xFF && u[3] == 0x9B && (4 until 12).all { u[it] == 0 })
        ) return isPublicAddress(InetAddress.getByAddress(b.copyOfRange(12, 16)))
        if (u[0] == 0x20 && u[1] == 0x02) return isPublicAddress(InetAddress.getByAddress(b.copyOfRange(2, 6)))
        return true
    }

    /** The address a host written as an IP number is, with no name lookup; null when it is a name. */
    private fun literal(host: String): InetAddress? {
        DOTTED_QUAD.matchEntire(host)?.let { m ->
            val parts = m.groupValues.drop(1).map { it.toInt() }
            if (parts.any { it > 255 }) return null
            return InetAddress.getByAddress(ByteArray(4) { parts[it].toByte() })
        }
        if (host.contains(':')) return try { InetAddress.getByName(host.trim('[', ']')) } catch (e: Exception) { null }
        return null
    }

    /** True for a host a request may be sent to: a real name with a dot (not "localhost", ".local" or ".internal"), or a public IP number. */
    fun isPublicHost(host: String): Boolean {
        val h = host.lowercase().trim('.')
        if (h.isEmpty()) return false
        literal(h)?.let { return isPublicAddress(it) }
        // "2130706433", "127.1" or "0x7f.1" are IP numbers in disguise: never accepted as names (but "cbc.ca" or "bbc.de" are names).
        if (NUMERIC_LABEL.matches(h.substringAfterLast('.'))) return false
        if (!h.contains('.') || h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return false
        return true
    }

    /** [url] as an https address a request may be sent to (an http one is upgraded to https); null for anything else. */
    fun safeHttps(url: String?): HttpUrl? {
        var u = url?.trim().orEmpty()
        if (u.startsWith("http://", ignoreCase = true)) u = "https://" + u.substring(7)
        val parsed = u.toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || !isPublicHost(parsed.host)) return null
        return parsed
    }

    /** The address of a show's feed as it is read: https, public host; null otherwise. */
    fun feedUrl(raw: String?): String? = safeHttps(raw)?.toString()

    /** The address of an episode's audio as it is played or downloaded: https, public host; null otherwise. */
    fun audioUrl(raw: String?): String? = safeHttps(raw)?.toString()

    /**
     * True when the [hopIndex]th address of a call (0 = the first) may be requested: it passes [safeHttps] (an http redirect is refused, not upgraded)
     * and a call has at most [MAX_REDIRECTS] redirects.
     */
    fun hopAllowed(hop: HttpUrl, hopIndex: Int): Boolean =
        hopIndex <= MAX_REDIRECTS && hop.isHttps && hop.username.isEmpty() && hop.password.isEmpty() && isPublicHost(hop.host)
}

/**
 * Checks every address of a call it applies to (the redirects included) before anything is sent: https, a public host, at most
 * [PodcastHosts.MAX_REDIRECTS] redirects, and (on a direct connection) a public IP number actually connected to, whatever the name resolved to.
 * A network interceptor: it sees each hop. [applies] says which calls are concerned, by their first address.
 */
class PodcastGuard(private val applies: (HttpUrl) -> Boolean) : Interceptor {
    private class Hops(var count: Int = 0, var last: HttpUrl? = null)
    private val calls: MutableMap<Call, Hops> = Collections.synchronizedMap(WeakHashMap())

    override fun intercept(chain: Interceptor.Chain): Response {
        val first = chain.call().request().url
        if (!applies(first)) return chain.proceed(chain.request())
        val url = chain.request().url
        val hops = calls.getOrPut(chain.call()) { Hops() }
        if (hops.last != null && hops.last != url) hops.count++
        hops.last = url
        if (!PodcastHosts.hopAllowed(url, hops.count)) throw PodcastBlockedException()
        val route = chain.connection()?.route()
        if (route != null && route.proxy.type() == Proxy.Type.DIRECT) {
            val addr = route.socketAddress.address
            if (addr != null && !PodcastHosts.isPublicAddress(addr)) throw PodcastBlockedException()
        }
        return chain.proceed(chain.request())
    }
}

/** A request refused before it was sent: its address (or the address of one of its redirects) is not one a podcast may use. */
class PodcastBlockedException : IOException("address not allowed")

/** A body read past the limit of its [BoundedStream]: what was read before it may still be used (a feed keeps the episodes read so far). */
class ResponseTooLargeException : IOException("response too large")

/** An enclosure address the player or the downloads are about to use: the engine's client then applies [PodcastGuard] to it and its redirects. */
object PodcastEnclosures {
    private const val MAX = 4_000
    private val known: MutableSet<String> = Collections.synchronizedSet(Collections.newSetFromMap(object : LinkedHashMap<String, Boolean>(256, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > MAX
    }))

    fun register(url: String) { url.toHttpUrlOrNull()?.let { known += it.toString() } }
    fun isRegistered(url: HttpUrl): Boolean = url.toString() in known
}

/** The network access of the show pages: the feed of a show, read piece by piece. An interface so that the logic is tested with saved feeds and no network. */
interface PodcastFeedHttp {
    /** Runs [read] on the feed's body (a stream that stops with [IOException] past [maxBytes]); throws [IOException] (HTTP error, not an allowed address, no network). */
    suspend fun <T> stream(url: String, maxBytes: Long, read: (InputStream) -> T): T

    /**
     * False when the address, or a redirect on its way, is one a podcast may not use (checked before anything is sent to it, at most three redirects); true
     * otherwise, also when the server is simply not reachable (the player then says so). Used before an episode is played: the player follows redirects itself.
     */
    suspend fun chainAllowed(url: String): Boolean
}

/** OkHttp access to the feeds: https only, a public host, at most three redirects (each one checked), the answer never read beyond [maxBytes]. */
class OkHttpPodcastFeedHttp(client: OkHttpClient, private val userAgent: String) : PodcastFeedHttp {
    private val http = client.newBuilder()
        .addNetworkInterceptor(PodcastGuard { true })
        .followRedirects(true).followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(90, TimeUnit.SECONDS).build()

    override suspend fun <T> stream(url: String, maxBytes: Long, read: (InputStream) -> T): T {
        val safe = PodcastHosts.safeHttps(url) ?: throw IOException("address not allowed")
        return withContext(Dispatchers.IO) {
            val req = Request.Builder().url(safe).header("User-Agent", userAgent).header("Accept", "application/rss+xml, application/xml;q=0.9, text/xml;q=0.8").build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                val body = r.body ?: throw IOException("empty answer")
                read(BoundedStream(body.byteStream(), maxBytes))
            }
        }
    }

    override suspend fun chainAllowed(url: String): Boolean {
        val safe = PodcastHosts.safeHttps(url) ?: return false
        return withContext(Dispatchers.IO) {
            try {
                // One byte asked: the redirects are followed (and checked) to the end, then the connection is closed.
                http.newCall(Request.Builder().url(safe).header("User-Agent", userAgent).header("Range", "bytes=0-0").build()).execute().close()
                true
            } catch (e: PodcastBlockedException) {
                false
            } catch (e: IOException) {
                true
            }
        }
    }
}

/** An input stream that fails when more than [max] bytes are read: a feed is never read whole into memory, and never past its limit. */
class BoundedStream(input: InputStream, private val max: Long) : FilterInputStream(input) {
    private var count = 0L

    private fun add(n: Int): Int { if (n > 0) { count += n; if (count > max) throw ResponseTooLargeException() }; return n }
    override fun read(): Int = super.read().also { if (it >= 0) add(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = add(super.read(b, off, len))
    override fun skip(n: Long): Long = super.skip(n).also { count += it; if (count > max) throw ResponseTooLargeException() }
    override fun markSupported() = false

    companion object { const val FEED_MAX = BoundedBody.MAX_FEED }
}

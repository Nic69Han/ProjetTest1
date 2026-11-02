package com.linkgrabber.app.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import java.nio.charset.Charset

/** An HTML page downloaded by [PageFetcher]; [url] is the final URL after redirects. */
data class FetchedPage(val url: String, val html: String)

const val MAX_PAGE_BYTES = 5 * 1024 * 1024

/** Downloads HTML pages (capped at 5 MB). Returns null for non-HTML or failing responses. */
class PageFetcher(private val client: OkHttpClient) {
    suspend fun fetch(url: String): FetchedPage? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5").get().build()
        client.newCall(req).execute().use { r ->
            val body = r.body
            if (!r.isSuccessful || body == null) return@use null
            val ct = body.contentType()
            val mime = ct?.let { "${it.type}/${it.subtype}".lowercase() }
            if (mime != null && !PageAnalyzer.isHtmlMime(mime)) return@use null
            val bytes = readCapped(body.byteStream(), MAX_PAGE_BYTES)
            FetchedPage(r.request.url.toString(), decode(bytes, ct?.charset()))
        }
    }

    private fun readCapped(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        private val META_CHARSET = Regex("""<meta[^>]+charset\s*=\s*["']?\s*([A-Za-z0-9_\-:.]+)""", RegexOption.IGNORE_CASE)

        /** Header charset, else `<meta charset>` sniffed in the first 4 KB, else UTF-8. */
        fun decode(bytes: ByteArray, headerCharset: Charset?): String {
            val cs = headerCharset ?: run {
                val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
                META_CHARSET.find(head)?.groupValues?.get(1)?.let { runCatching { Charset.forName(it) }.getOrNull() }
            } ?: Charsets.UTF_8
            return String(bytes, cs)
        }
    }
}

data class AnalysisResult(val title: String?, val items: List<PageItem>, val pagesVisited: Int)

/**
 * Analyses a page and, for [depth] > 0, HTML pages of the same host linked from it
 * (breadth-first, visited set, at most [MAX_PAGES] pages in total).
 */
class DeepAnalyzer(
    private val fetch: suspend (String) -> FetchedPage?,
    private val concurrency: Int = 4,
) {
    suspend fun analyze(startUrl: String, depth: Int, maxPages: Int = MAX_PAGES): AnalysisResult? {
        val root = fetch(startUrl) ?: return null
        val visited = mutableSetOf(startUrl, root.url)
        val rootResult = PageAnalyzer.analyze(root.html, root.url)
        val items = LinkedHashMap<String, PageItem>()
        rootResult.items.forEach { items.putIfAbsent(it.url, it) }
        var pages = 1
        var frontier = rootResult.pageLinks
        val gate = Semaphore(concurrency)

        for (level in 1..depth.coerceIn(0, 2)) {
            val room = maxPages - pages
            if (room <= 0) break
            val batch = frontier.filter { visited.add(it) }.take(room)
            if (batch.isEmpty()) break
            val fetched = coroutineScope {
                batch.map { u -> async { gate.withPermit { runCatching { fetch(u) }.getOrNull() } } }.awaitAll()
            }
            val next = LinkedHashSet<String>()
            for (p in fetched) {
                if (p == null) continue
                visited.add(p.url)
                pages++
                val r = PageAnalyzer.analyze(p.html, p.url)
                r.items.forEach { items.putIfAbsent(it.url, it) }
                next.addAll(r.pageLinks)
            }
            frontier = next.toList()
        }
        return AnalysisResult(rootResult.title, items.values.toList(), pages)
    }

    companion object { const val MAX_PAGES = 50 }
}

package app.grappin

import app.grappin.engine.newpipe.NewPipeEngine
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NpPage
import app.grappin.explorer.DailymotionNewsSource
import app.grappin.explorer.DeviceTier
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.KioskNewsSource
import app.grappin.explorer.NewsBudget
import app.grappin.explorer.NewsCacheCodec
import app.grappin.explorer.NewsCacheStore
import app.grappin.explorer.NewsCatalog
import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsChannels
import app.grappin.explorer.NewsHttp
import app.grappin.explorer.NewsKiosk
import app.grappin.explorer.NewsLocale
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsMorePage
import app.grappin.explorer.NewsRepository
import app.grappin.explorer.NewsRows
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsSourceClient
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsStep
import app.grappin.explorer.NewsTopics
import app.grappin.explorer.OkHttpNewsHttp
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.YoutubeFeedParser
import app.grappin.explorer.YoutubeFeedsSource
import app.grappin.explorer.YoutubeSearchNewsSource
import app.grappin.explorer.YoutubeTvNewsSource
import app.grappin.streaming.SearchSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * OPT-IN live smoke test of the Actus (news) side, with the real sources on the real network. Skipped unless the environment variable
 * GRAPPIN_LIVE=1 is set, so CI stays offline. It wires the real [NewsRepository] with the same OkHttp client configuration as the app, the real
 * NewPipe engine (plain JVM), the real catalogues, and prints, per locale / category / source, what came back and what the first screen and the
 * "Tout voir" pages would show. The report goes to the file named by GRAPPIN_LIVE_OUT (default build/news-live.txt). Nothing is sent but the
 * public requests the app itself makes; TLS is verified as usual (the proxy's CA comes from the JVM trust store).
 */
class NewsLiveSmokeTest {
    private val out = Collections.synchronizedList(ArrayList<String>())
    private fun say(s: String) { out += s }

    private fun asset(name: String): String = listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.isFile }.readText()

    private class MemoryStore : NewsCacheStore {
        override fun load(category: NewsCategory, locale: NewsLocale): NewsCacheCodec.Snapshot? = null
        override fun save(category: NewsCategory, locale: NewsLocale, snapshot: NewsCacheCodec.Snapshot) {}
    }

    private class Rec(val what: String, val ms: Long, val result: String)

    /** Every request of the plain HTTP sources, with its status / error, time and size. */
    private inner class RecHttp(private val d: NewsHttp) : NewsHttp {
        val recs = Collections.synchronizedList(ArrayList<Rec>())

        private suspend fun rec(kind: String, url: String, label: String, block: suspend () -> String): String {
            val t = System.currentTimeMillis()
            try {
                val text = block()
                val extra = when {
                    url.contains("videos.xml") -> {
                        val entries = Regex("<entry>").findAll(text).count()
                        val kept = YoutubeFeedParser.parse(text).size
                        "entries=$entries kept=$kept"
                    }
                    url.contains("youtubei") -> "tiles=${Regex("\"tileRenderer\"").findAll(text).count()} kb=${text.length / 1024}"
                    else -> "kb=${text.length / 1024}"
                }
                recs += Rec("$kind $label", System.currentTimeMillis() - t, "OK $extra")
                return text
            } catch (e: Throwable) {
                recs += Rec("$kind $label", System.currentTimeMillis() - t, "ERR ${e.javaClass.simpleName}: ${e.message}")
                throw e
            }
        }

        override suspend fun getText(url: String) = rec("GET", url, url.removePrefix("https://")) { d.getText(url) }
        override suspend fun postJson(url: String, body: String) = rec("POST", url, Regex("\"(browseId|continuation)\":\"([^\"]{0,24})").find(body)?.value ?: "browse") { d.postJson(url, body) }
    }

    private inner class RecGateway(private val d: NewPipeGateway, val recs: MutableList<Rec>) : NewPipeGateway {
        override suspend fun search(source: SearchSource, query: String, limit: Int) = d.search(source, query, limit)
        override suspend fun streams(url: String) = d.streams(url)

        private suspend fun timed(what: String, block: suspend () -> NpPage<StreamInfoItem>): NpPage<StreamInfoItem> {
            val t = System.currentTimeMillis()
            try {
                val p = block()
                val kept = p.items.mapNotNull { NewsKiosk.result(it, ExplorerSource.YOUTUBE) }.size
                recs += Rec(what, System.currentTimeMillis() - t, "OK raw=${p.items.size} kept=$kept next=${p.next != null}")
                return p
            } catch (e: Throwable) {
                recs += Rec(what, System.currentTimeMillis() - t, "ERR ${e.javaClass.simpleName}: ${e.message?.take(100)}")
                throw e
            }
        }

        override suspend fun searchStreamsPage(source: SearchSource, query: String, after: Any?, keepLive: Boolean) =
            timed("SEARCH \"$query\" ${if (after == null) "p1" else "p+"}${if (keepLive) " live" else ""}") { d.searchStreamsPage(source, query, after, keepLive) }

        override suspend fun searchStreamsPage(source: SearchSource, query: String, after: Any?) = searchStreamsPage(source, query, after, false)

        override suspend fun kiosk(source: SearchSource, kioskId: String, after: Any?) =
            timed("KIOSK ${source.name} $kioskId ${if (after == null) "p1" else "p+"}") { d.kiosk(source, kioskId, after) }
    }

    /** One line per call of a source (shelves / more): time, shelves and items, or the exception the repository would have swallowed. */
    private inner class RecSource(private val d: NewsSourceClient, val recs: MutableList<Rec>) : NewsSourceClient {
        override val id = d.id

        override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> {
            val t = System.currentTimeMillis()
            try {
                val s = d.shelves(step, locale, pageSize)
                recs += Rec("${id.name} shelves ${step.arg}", System.currentTimeMillis() - t, "OK shelves=${s.size} items=${s.sumOf { it.items.size }} ${s.joinToString(",") { "${it.id}:${it.items.size}" }.take(160)}")
                return s
            } catch (e: Throwable) {
                recs += Rec("${id.name} shelves ${step.arg}", System.currentTimeMillis() - t, "ERR ${e.javaClass.simpleName}: ${e.message}")
                throw e
            }
        }

        override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int): NewsMorePage {
            val t = System.currentTimeMillis()
            try {
                val m = d.more(more, locale, pageSize)
                recs += Rec("${id.name} more ${more.arg} p${more.page}${if (more.token != null) " tok" else ""}", System.currentTimeMillis() - t, "OK items=${m.items.size} next=${m.next != null}")
                return m
            } catch (e: Throwable) {
                recs += Rec("${id.name} more ${more.arg} p${more.page}", System.currentTimeMillis() - t, "ERR ${e.javaClass.simpleName}: ${e.message}")
                throw e
            }
        }
    }

    private fun dump(title: String, recs: MutableList<Rec>) {
        val copy = synchronized(recs) { recs.toList() }
        recs.clear()
        if (copy.isEmpty()) return
        say("    -- $title: ${copy.size} calls, ${copy.count { it.result.startsWith("ERR") }} errors")
        // Feeds are summarised (dozens of them); the rest is listed.
        val feeds = copy.filter { it.what.contains("videos.xml") }
        if (feeds.isNotEmpty()) {
            val ok = feeds.filter { it.result.startsWith("OK") }
            val entries = ok.sumOf { Regex("entries=(\\d+)").find(it.result)?.groupValues?.get(1)?.toInt() ?: 0 }
            val kept = ok.sumOf { Regex("kept=(\\d+)").find(it.result)?.groupValues?.get(1)?.toInt() ?: 0 }
            say("       feeds: ${feeds.size} requested, ${ok.size} OK, entries=$entries kept(after Shorts filter)=$kept, max ${feeds.maxOf { it.ms }} ms, avg ${feeds.sumOf { it.ms } / feeds.size} ms")
            feeds.filter { !it.result.startsWith("OK") }.forEach { say("       feed FAIL ${it.what.removePrefix("GET www.youtube.com/feeds/videos.xml?channel_id=")} ${it.ms} ms ${it.result}") }
        }
        copy.filter { !it.what.contains("videos.xml") }.forEach { say("       %-58s %6d ms  %s".format(it.what.take(58), it.ms, it.result)) }
    }

    @Test fun liveNews() {
        Assume.assumeTrue("GRAPPIN_LIVE=1 to run the live smoke test", System.getenv("GRAPPIN_LIVE") == "1")
        // The same client as the app's plain one (GrappinApp.plainClient: 15 s connect, 30 s read, redirects followed), through the JVM's proxy settings.
        val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).followRedirects(true).followSslRedirects(true).build()
        val tier = (System.getenv("GRAPPIN_LIVE_TIER") ?: "MID").let { DeviceTier.valueOf(it) }
        val budget = NewsBudget.of(tier)
        val catalog = NewsCatalog(NewsTopics.parse(asset(NewsTopics.ASSET)), NewsChannels.parse(asset(NewsChannels.ASSET)))
        val locales = (System.getenv("GRAPPIN_LIVE_LOCALES") ?: "fr/FR,en/US,en/FR").split(',').map { it.split('/').let { p -> NewsLocale(p[0], p[1]) } }
        val onlyCats = System.getenv("GRAPPIN_LIVE_CATS")?.split(',')?.mapNotNull { NewsCategory.byId(it) } ?: NewsCategory.entries.toList()
        val topicProbes = listOf("news/politics", "sport/football", "gaming/esport", "music/clips")
        val ua = "Grappin/test"
        say("NewsLiveSmokeTest tier=$tier budget=$budget rowItems=${NewsRows.rowItems(tier)} channels=${catalog.channels.size}")
        for (locale in locales) {
            // NewPipe is a singleton: its localization follows the scenario (the engine initialises it on first use).
            val engine = NewPipeEngine(client) { app.grappin.i18n.ContentLocale.of(locale.lang, null, null, locale.gl) }
            runBlocking { runCatching { engine.search(SearchSource.YOUTUBE, "test", 1) } }
            NewPipe.setupLocalization(Localization(locale.lang, locale.gl), ContentCountry(locale.gl))
            val httpRecs = RecHttp(OkHttpNewsHttp(client, ua))
            val gwRecs = Collections.synchronizedList(ArrayList<Rec>())
            val srcRecs = Collections.synchronizedList(ArrayList<Rec>())
            val gateway = RecGateway(engine, gwRecs)
            val feeds = YoutubeFeedsSource(httpRecs, { catalog }, budget, log = { say("       [log] $it") })
            val sources = listOf<NewsSourceClient>(
                YoutubeTvNewsSource(httpRecs, log = { say("       [log] $it") }),
                KioskNewsSource(NewsSourceId.YOUTUBE_KIOSK, { gateway }, log = { say("       [log] $it") }),
                KioskNewsSource(NewsSourceId.SOUNDCLOUD_KIOSK, { gateway }, log = { say("       [log] $it") }),
                DailymotionNewsSource(httpRecs, log = { say("       [log] $it") }),
                feeds,
                YoutubeSearchNewsSource({ gateway }, { catalog }, feeds, log = { say("       [log] $it") }),
            ).map { RecSource(it, srcRecs) }
            val repo = NewsRepository(sources, MemoryStore(), 50, catalog = { catalog }, parallel = budget.parallel, topicRows = budget.topicRows)
            say("")
            say("=================== LOCALE hl=${locale.hl} gl=${locale.gl}  channel list=${catalog.channels.listCountry(locale)} ===================")
            for (cat in onlyCats) {
                say("")
                say("##### ${cat.id}")
                val t0 = System.currentTimeMillis()
                val page = runBlocking { repo.ask(cat, locale) }
                val ms = System.currentTimeMillis() - t0
                val shelves = page?.shelves.orEmpty()
                val row = NewsRows.rowItems(tier)
                val first = shelves.sumOf { it.items.take(row).size }
                say("  ask() took $ms ms: ${shelves.size} shelves, first screen (rows capped at $row) = $first videos, total in shelves = ${shelves.sumOf { it.items.size }}, distinct = ${shelves.flatMap { it.items }.map { it.url }.toSet().size}, from=${page?.from}")
                shelves.forEach { sh -> say("    shelf %-22s %-24s items=%3d more=%s".format(sh.id.take(22), (sh.title ?: sh.key?.name).orEmpty().take(24), sh.items.size, sh.more?.let { "${it.source.name}:${it.arg}" } ?: "-")) }
                dump("HTTP", httpRecs.recs); dump("NEWPIPE", gwRecs); dump("SOURCES", srcRecs)
                say("    -- DIAGNOSTIC PAGE: " + app.grappin.explorer.NewsDiagnostics.snapshot().joinToString(" | ") { "${it.source.name}=${it.code ?: "${it.items}"}${if (it.total > 1) " (${it.ok}/${it.total})" else ""}" })
                // "Tout voir" of every shelf that continues (pages 1..5 after the shelf's own items).
                for (sh in shelves.filter { it.more != null }.take(6)) {
                    var items = sh.items.distinctBy { it.url }
                    val sizes = ArrayList<Int>(); sizes += items.size
                    var next = sh.more
                    var n = 0
                    while (next != null && n < 5) {
                        val mp = runBlocking { repo.more(next!!, locale) } ?: break
                        val had = items.map { it.url }.toHashSet()
                        items = items + mp.items.filter { had.add(it.url) }
                        sizes += items.size
                        next = mp.next; n++
                    }
                    say("    Tout voir [${sh.id.take(20)}]: sizes after page 0..$n = $sizes ${if (next == null) "(end)" else "(more)"}")
                }
                dump("HTTP(more)", httpRecs.recs); dump("NEWPIPE(more)", gwRecs); dump("SOURCES(more)", srcRecs)
                for (probe in topicProbes.filter { it.startsWith(cat.id + "/") }) {
                    var items = emptyList<ExplorerResult>()
                    var next: NewsMore? = NewsMore(NewsSourceId.YOUTUBE_SEARCH, probe, page = 0)
                    val sizes = ArrayList<Int>(); var n = 0
                    while (next != null && n < 5) {
                        val mp = runBlocking { repo.more(next!!, locale) }
                        if (mp == null) { sizes += -1; break }
                        val had = items.map { it.url }.toHashSet()
                        items = items + mp.items.filter { had.add(it.url) }
                        sizes += items.size; next = mp.next; n++
                    }
                    say("    TOPIC CHIP $probe: sizes after batch 0..${n - 1} = $sizes")
                }
                dump("HTTP(topic)", httpRecs.recs); dump("NEWPIPE(topic)", gwRecs); dump("SOURCES(topic)", srcRecs)
            }
        }
        val target = File(System.getenv("GRAPPIN_LIVE_OUT") ?: "build/news-live.txt")
        target.parentFile?.mkdirs()
        target.writeText(out.joinToString("\n"))
    }
}

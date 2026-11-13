package app.grappin

import app.grappin.engine.CandidateCache
import app.grappin.engine.DeepAnalyzer
import app.grappin.engine.FileOutput
import app.grappin.engine.FileTransfer
import app.grappin.engine.FatalDownloadException
import app.grappin.engine.HttpChunkFetcher
import app.grappin.engine.LinkMatcher
import app.grappin.engine.LinkRepair
import app.grappin.engine.LinkResolver
import app.grappin.engine.PageFetcher
import app.grappin.engine.RefreshBudget
import app.grappin.engine.RefreshedLink
import app.grappin.engine.RepairCandidate
import app.grappin.engine.RepairWanted
import app.grappin.engine.TransferState
import app.grappin.engine.TransferStore
import app.grappin.util.FileNames
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Renewing an expired download link: the matching rules, the attempt budget, and the whole thing against a server whose link expires. */
class LinkRepairTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val client = OkHttpClient()

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun bytes(n: Int, seed: Int) = ByteArray(n) { ((it * 31 + seed) % 251).toByte() }

    // ------------------------------------------------------------------ pure matching

    private fun cand(url: String, name: String, size: Long = -1, key: String? = null) = RepairCandidate(url, name, size, key)
    private fun want(name: String = "movie.mkv", size: Long = 1000, key: String? = null, old: String = "https://h/old?sig=1") = RepairWanted(name, size, key, old)

    @Test fun theSameNameAndSizeIsTheFile() {
        val hit = LinkMatcher.pick(want(), listOf(cand("https://h/other", "other.mkv", 1000), cand("https://h/new?sig=2", "movie.mkv", 1000)))
        assertEquals("https://h/new?sig=2", hit?.url)
    }

    @Test fun aKnownEqualSizeBeatsAnUnknownOneAndADifferentSizeIsNotTheFile() {
        val a = cand("https://h/a", "movie.mkv", -1)
        val b = cand("https://h/b", "movie.mkv", 1000)
        val c = cand("https://h/c", "movie.mkv", 2000)
        assertEquals("https://h/b", LinkMatcher.pick(want(), listOf(a, c, b))?.url)
        assertEquals("https://h/a", LinkMatcher.pick(want(), listOf(c, a))?.url)
        assertNull(LinkMatcher.pick(want(), listOf(c)))
    }

    @Test fun namesAreComparedWithoutCaseAndTheSameLinkThatJustFailedIsNeverTheAnswer() {
        assertEquals("https://h/n", LinkMatcher.pick(want(), listOf(cand("https://h/n", "MOVIE.MKV", 1000)))?.url)
        assertNull(LinkMatcher.pick(want(), listOf(cand("https://h/old?sig=1", "movie.mkv", 1000))))
    }

    @Test fun anItemIdWinsOverTheName() {
        val byKey = cand("https://h/k", "renamed.mp3", 5, key = "soundcloud:42")
        val byName = cand("https://h/n", "song.mp3", 5, key = "soundcloud:7")
        assertEquals("https://h/k", LinkMatcher.pick(want("song.mp3", 5, key = "soundcloud:42"), listOf(byName, byKey))?.url)
        // Another id with the same name is another file.
        assertNull(LinkMatcher.pick(want("song.mp3", 5, key = "soundcloud:99"), listOf(byName)))
    }

    @Test fun anUnknownWantedSizeMatchesOnTheNameAlone() {
        assertEquals("https://h/n", LinkMatcher.pick(want(size = -1), listOf(cand("https://h/n", "movie.mkv", 777)))?.url)
    }

    // ------------------------------------------------------------------ the budget

    @Test fun twoRenewalsPerDownloadPerHourThenTheWindowSlides() {
        var now = 0L
        val b = RefreshBudget(2, 3_600_000, { now })
        assertTrue(b.tryAcquire(1)); now += 10
        assertTrue(b.tryAcquire(1)); now += 10
        assertFalse(b.tryAcquire(1))
        assertTrue("another download has its own budget", b.tryAcquire(2))
        now += 3_600_000 - 20 - 1
        assertFalse("still inside the hour of the first one", b.tryAcquire(1))
        now += 1
        assertTrue("the first attempt left the window", b.tryAcquire(1))
        assertFalse(b.tryAcquire(1))
        b.forget(1); assertTrue(b.tryAcquire(1))
    }

    // ------------------------------------------------------------------ LinkRepair with fakes

    private fun state(src: String? = "https://h/page", key: String? = null, size: Long = 1000) =
        TransferState("https://h/old?sig=1", emptyMap(), true, size, 1, "0", 0, null, fileName = "movie.mkv", sourceUrl = src, sourceKey = key)

    @Test fun withoutASourcePageNothingIsRenewedAndNoAttemptIsSpent() = runBlocking {
        val budget = RefreshBudget(1)
        val repair = LinkRepair(1, budget, { fail("no page to analyse"); null }, { null }, { "renewed" })
        assertNull(repair.refresh(state(src = null), 403))
        assertTrue(budget.tryAcquire(1))
    }

    @Test fun aMatchOnThePageGivesTheNewLinkAndTheNote() = runBlocking {
        val repair = LinkRepair(1, RefreshBudget(), { listOf(cand("https://h/new?sig=2", "movie.mkv", 1000)) }, { null }, { "Lien renouvelé" })
        assertEquals(RefreshedLink("https://h/new?sig=2", emptyMap(), "Lien renouvelé"), repair.refresh(state(), 403))
    }

    @Test fun aLinkThatOnlyHasAnUrlIsCheckedBySizeBeforeItIsTrusted() = runBlocking {
        val probed = ArrayList<String>()
        val repair = LinkRepair(1, RefreshBudget(5), { listOf(cand("https://h/dl/movie.mkv?t=2", "movie.mkv")) }, { c -> probed += c.url; c.copy(size = 999) }, { null })
        assertNull("same name but another size: not the file", repair.refresh(state(), 403))
        assertEquals(1, probed.size)
        val ok = LinkRepair(1, RefreshBudget(5), { listOf(cand("https://h/dl/movie.mkv?t=2", "movie.mkv")) }, { c -> c.copy(size = 1000) }, { null })
        assertEquals("https://h/dl/movie.mkv?t=2", ok.refresh(state(), 403)?.url)
    }

    @Test fun whenTheLinksCarryNoUsefulNameLookAlikesAreProbedForTheirRealOne() = runBlocking {
        // Links like /dl/1.mkv whose real file name only the server knows (Content-Disposition): same extension, so they are worth a look.
        val cands = listOf(cand("https://h/dl/1.mkv", "1.mkv"), cand("https://h/dl/2.mkv", "2.mkv"), cand("https://h/dl/3.zip", "3.zip"))
        val real = mapOf("https://h/dl/1.mkv" to ("other.mkv" to 500L), "https://h/dl/2.mkv" to ("movie.mkv" to 1000L), "https://h/dl/3.zip" to ("movie.mkv" to 1000L))
        val probed = ArrayList<String>()
        val repair = LinkRepair(1, RefreshBudget(), { cands }, { c -> probed += c.url; real[c.url]?.let { c.copy(fileName = it.first, size = it.second) } }, { null })
        assertEquals("https://h/dl/2.mkv", repair.refresh(state(), 403)?.url)
        assertTrue("the .zip link was never probed", "https://h/dl/3.zip" !in probed)
    }

    @Test fun lookAlikesAreProbedOnlyUpToALimit() = runBlocking {
        val cands = (1..50).map { cand("https://h/dl/$it.mkv", "$it.mkv") }
        var probes = 0
        val repair = LinkRepair(1, RefreshBudget(), { cands }, { probes++; null }, { null })
        assertNull(repair.refresh(state(), 403))
        assertEquals(LinkRepair.MAX_PROBES, probes)
    }

    @Test fun aSourceThatFailsOrFindsNothingLeavesTheFailureStanding() = runBlocking {
        assertNull(LinkRepair(1, RefreshBudget(), { throw java.io.IOException("page down") }, { null }, { null }).refresh(state(), 403))
        assertNull(LinkRepair(1, RefreshBudget(), { emptyList() }, { null }, { null }).refresh(state(), 403))
        assertNull(LinkRepair(1, RefreshBudget(), { null }, { null }, { null }).refresh(state(), 410))
    }

    @Test fun theBudgetStopsTheThirdAttemptWithinTheHour() = runBlocking {
        val repair = LinkRepair(1, RefreshBudget(2), { listOf(cand("https://h/new", "movie.mkv", 1000)) }, { null }, { null })
        assertNotNull(repair.refresh(state(), 403)); assertNotNull(repair.refresh(state(), 403))
        assertNull(repair.refresh(state(), 403))
    }

    // ------------------------------------------------------------------ the whole thing: engine-level

    private class Store(@Volatile var state: TransferState) : TransferStore {
        val log = CopyOnWriteArrayList<String>()
        @Volatile var note: String? = null
        override suspend fun load() = state
        override suspend fun setChunkCount(n: Int) { state = state.copy(chunkCount = n) }
        override suspend fun setProgress(bytes: Long, chunks: String) { state = state.copy(downloadedBytes = bytes, chunkProgress = chunks) }
        override suspend fun renewSource(url: String, headers: Map<String, String>, note: String?) { log += "renew:$url"; this.note = note; state = state.copy(url = url, headers = headers) }
        override suspend fun setValidator(v: String?) { state = state.copy(validator = v) }
        override suspend fun restartFresh(total: Long) { log += "restartFresh"; state = state.copy(downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null, totalBytes = total) }
        override suspend fun disableRanges() { log += "disableRanges"; state = state.copy(acceptRanges = false, downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null) }
        override suspend fun setTotal(total: Long) { state = state.copy(totalBytes = total) }
    }

    /**
     * The file is offered by /page as a link with a token; the first link (/old/...) delivers half of the file and then every request
     * for it is refused with 403 (expired), the page now lists /new/... which serves the whole file.
     */
    private class ExpiringSite(val body: ByteArray, val pageLinks: () -> String, var etag: String? = "\"v1\"") : Dispatcher() {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val oldHits = AtomicInteger()
        override fun dispatch(request: RecordedRequest): MockResponse {
            requests += request
            val path = request.path!!
            if (path.startsWith("/page")) return MockResponse().setHeader("Content-Type", "text/html").setBody("<html><title>Pack</title><body>${pageLinks()}</body></html>")
            if (path.startsWith("/old/")) {
                // The first request delivers half of the file, then the connection drops; afterwards the token is expired.
                if (oldHits.incrementAndGet() == 1) {
                    val half = body.size / 2
                    return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-${body.size - 1}/${body.size}")
                        .setHeader("Content-Length", body.size.toString()).apply { etag?.let { setHeader("ETag", it) } }.setHeader("Accept-Ranges", "bytes")
                        .setBody(Buffer().write(body, 0, half)).setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
                }
                return MockResponse().setResponseCode(403)
            }
            if (request.method == "HEAD") return MockResponse().setHeader("Content-Length", body.size.toString()).setHeader("Accept-Ranges", "bytes")
            val range = request.getHeader("Range")
            val ifRange = request.getHeader("If-Range")
            fun hdr(r: MockResponse) = r.apply { etag?.let { setHeader("ETag", it) } }.setHeader("Accept-Ranges", "bytes")
            if (range == null || (ifRange != null && ifRange != etag)) return hdr(MockResponse().setBody(Buffer().write(body)))
            val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(range)!!
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toIntOrNull()?.coerceAtMost(body.size - 1) ?: (body.size - 1)
            return hdr(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $a-$b/${body.size}").setBody(Buffer().write(body, a, b - a + 1)))
        }
    }

    private fun realRepair(id: Long, budget: RefreshBudget) = PageFetcher(client).let { f ->
        val analyzer = DeepAnalyzer({ f.fetch(it) })
        val resolver = LinkResolver(client)
        LinkRepair(
            id, budget,
            candidatesFor = { src -> analyzer.analyze(src, 0)?.items?.map { RepairCandidate(it.url, FileNames.fromUrl(it.url)) } },
            probe = { c -> resolver.resolve(c.url, c.headers).let { r -> if (r.online) c.copy(fileName = r.fileName, size = r.size) else null } },
            note = { "Lien renouvelé" },
        )
    }

    private fun download(site: ExpiringSite, part: java.io.File, budget: RefreshBudget, sourceUrl: String?, total: Int): Store {
        server.dispatcher = site
        val oldUrl = server.url("/old/movie.zip?token=1").toString()
        val store = Store(TransferState(oldUrl, emptyMap(), true, total.toLong(), 0, "", 0, null, fileName = "movie.zip", sourceUrl = sourceUrl))
        runBlocking {
            FileTransfer(store, FileOutput(part), HttpChunkFetcher(client), chunksFor = { 1 }, minChunkSize = 1000, progressIntervalMs = 50, backoff = {},
                refresher = realRepair(7, budget)).run()
        }
        return store
    }

    @Test fun anExpiredLinkIsRenewedFromTheSourcePageAndTheDownloadCompletesWithCorrectBytes() {
        val body = bytes(40_000, 9)
        val site = ExpiringSite(body, { """<a href="/new/movie.zip?token=2">movie</a>""" })
        val part = tmp.newFile("e.part")
        val store = download(site, part, RefreshBudget(), server.url("/page").toString(), body.size)
        assertArrayEquals(body, part.readBytes())
        assertEquals(1, store.log.count { it.startsWith("renew:") })
        assertTrue(store.state.url.contains("/new/movie.zip?token=2"))
        assertEquals("Lien renouvelé", store.note)
        // It continued where it stopped, and the validator went along as If-Range.
        val resumed = site.requests.last { it.path!!.startsWith("/new/") }
        assertTrue("resumed from the stored offset, was ${resumed.getHeader("Range")}", resumed.getHeader("Range")!!.let { it.startsWith("bytes=") && !it.startsWith("bytes=0-") })
        assertEquals("\"v1\"", resumed.getHeader("If-Range"))
        assertFalse("not restarted", store.log.contains("restartFresh"))
    }

    @Test fun ifTheNewLinkIsAnotherVersionOfTheFileTheDownloadRestartsByTheNormalRules() {
        val body = bytes(40_000, 10)
        val site = ExpiringSite(body, { """<a href="/new/movie.zip?token=2">movie</a>""" })
        site.etag = "\"v1\""
        val part = tmp.newFile("v.part")
        val store = run {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    // After the first (truncated) delivery the server's file got a new version (another ETag): the If-Range of the resume fails.
                    if (request.path!!.startsWith("/new/")) site.etag = "\"v2\""
                    return site.dispatch(request)
                }
            }
            val s = Store(TransferState(server.url("/old/movie.zip?token=1").toString(), emptyMap(), true, body.size.toLong(), 0, "", 0, null, fileName = "movie.zip", sourceUrl = server.url("/page").toString()))
            runBlocking { FileTransfer(s, FileOutput(part), HttpChunkFetcher(client), chunksFor = { 1 }, minChunkSize = 1000, progressIntervalMs = 50, backoff = {}, refresher = realRepair(8, RefreshBudget())).run() }
            s
        }
        assertArrayEquals(body, part.readBytes())
        assertTrue("the changed file restarted from zero", store.log.contains("restartFresh"))
    }

    @Test fun withoutASourcePageThe403StaysAFatalError() {
        val body = bytes(20_000, 11)
        val site = ExpiringSite(body, { "" })
        val part = tmp.newFile("n.part")
        try {
            download(site, part, RefreshBudget(), sourceUrl = null, total = body.size)
            fail("expected the 403 to stand")
        } catch (e: FatalDownloadException) {
            assertEquals("HTTP 403", e.message)
        }
    }

    @Test fun aPageThatDoesNotListTheFileAnymoreLeavesTheFailureStanding() {
        val body = bytes(20_000, 12)
        val site = ExpiringSite(body, { """<a href="/new/other.zip">other</a>""" })
        val part = tmp.newFile("o.part")
        try { download(site, part, RefreshBudget(), server.url("/page").toString(), body.size); fail() } catch (e: FatalDownloadException) { assertEquals("HTTP 403", e.message) }
    }

    @Test fun aLinkThatKeepsExpiringIsRenewedAtMostTwiceThenFails() {
        val body = bytes(20_000, 13)
        // Every "new" link is refused too (another expired token each time).
        val refusing = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                if (p.startsWith("/page")) return MockResponse().setHeader("Content-Type", "text/html").setBody("""<html><body><a href="/new/movie.zip?t=${refusing.incrementAndGet()}">m</a></body></html>""")
                if (request.method == "HEAD") return MockResponse().setHeader("Content-Length", body.size.toString())
                return MockResponse().setResponseCode(403)
            }
        }
        val store = Store(TransferState(server.url("/old/movie.zip?token=1").toString(), emptyMap(), true, body.size.toLong(), 0, "", 5000, null, fileName = "movie.zip", sourceUrl = server.url("/page").toString()))
        try {
            runBlocking { FileTransfer(store, FileOutput(tmp.newFile("k.part")), HttpChunkFetcher(client), chunksFor = { 1 }, minChunkSize = 1000, progressIntervalMs = 50, backoff = {}, refresher = realRepair(9, RefreshBudget(2))).run() }
            fail("expected a failure after the budget")
        } catch (e: FatalDownloadException) {
            assertEquals("HTTP 403", e.message)
        }
        assertEquals("two renewals, not more", 2, store.log.count { it.startsWith("renew:") })
    }

    @Test fun a404OnALinkThatNeverDeliveredAnythingIsADeadLinkNotAnExpiredOne() {
        val body = bytes(20_000, 14)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = if (request.path!!.startsWith("/page")) MockResponse().setBody("""<a href="/new/movie.zip">m</a>""") else MockResponse().setResponseCode(404)
        }
        val store = Store(TransferState(server.url("/old/movie.zip").toString(), emptyMap(), true, body.size.toLong(), 0, "", 0, null, fileName = "movie.zip", sourceUrl = server.url("/page").toString()))
        try {
            runBlocking { FileTransfer(store, FileOutput(tmp.newFile("d.part")), HttpChunkFetcher(client), chunksFor = { 1 }, minChunkSize = 1000, progressIntervalMs = 50, backoff = {}, refresher = realRepair(10, RefreshBudget())).run() }
            fail()
        } catch (e: FatalDownloadException) { assertEquals("HTTP 404", e.message) }
        assertTrue(store.log.none { it.startsWith("renew:") })
    }

    @Test fun a404AfterBytesWereReceivedIsAnExpiredLink() {
        val body = bytes(40_000, 15)
        // Like the 403 case but the old link answers 404 once it is gone.
        val site = object : Dispatcher() {
            val old = AtomicInteger()
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                if (p.startsWith("/page")) return MockResponse().setHeader("Content-Type", "text/html").setBody("""<html><body><a href="/new/movie.zip?token=2">m</a></body></html>""")
                if (p.startsWith("/old/")) {
                    if (old.incrementAndGet() > 1) return MockResponse().setResponseCode(404)
                    return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-${body.size - 1}/${body.size}").setHeader("Content-Length", body.size.toString())
                        .setBody(Buffer().write(body, 0, body.size / 2)).setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
                }
                if (request.method == "HEAD") return MockResponse().setHeader("Content-Length", body.size.toString())
                val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(request.getHeader("Range") ?: "bytes=0-")!!
                val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toIntOrNull()?.coerceAtMost(body.size - 1) ?: (body.size - 1)
                return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $a-$b/${body.size}").setBody(Buffer().write(body, a, b - a + 1))
            }
        }
        server.dispatcher = site
        val part = tmp.newFile("g.part")
        val store = Store(TransferState(server.url("/old/movie.zip?token=1").toString(), emptyMap(), true, body.size.toLong(), 0, "", 0, null, fileName = "movie.zip", sourceUrl = server.url("/page").toString()))
        runBlocking { FileTransfer(store, FileOutput(part), HttpChunkFetcher(client), chunksFor = { 1 }, minChunkSize = 1000, progressIntervalMs = 50, backoff = {}, refresher = realRepair(11, RefreshBudget())).run() }
        assertArrayEquals(body, part.readBytes())
        assertEquals(1, store.log.count { it.startsWith("renew:") })
    }

    // ------------------------------------------------------------------ review fixes

    @Test fun fiftyExpiredRowsOfOnePageCauseOneAnalysis() = runBlocking {
        val cache = CandidateCache(ttlMs = 120_000, now = { 0L })
        val loads = AtomicInteger()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val results = (1..50).map {
            async(kotlinx.coroutines.Dispatchers.Default) {
                cache.get("https://h/page") { loads.incrementAndGet(); gate.await(); listOf(cand("https://h/new", "movie.zip", 1000)) }
            }
        }
        kotlinx.coroutines.delay(50) // all fifty are waiting on the one analysis that is running
        gate.complete(Unit)
        assertTrue(results.all { it.await()?.single()?.url == "https://h/new" })
        assertEquals(1, loads.get())
        // and a later one is served from the cache
        assertNotNull(cache.get("https://h/page") { loads.incrementAndGet(); null })
        assertEquals(1, loads.get())
    }

    @Test fun theCacheExpiresAndNeverKeepsAFailure() = runBlocking {
        var now = 0L
        val cache = CandidateCache(ttlMs = 120_000, now = { now })
        var loads = 0
        assertNull(cache.get("p") { loads++; null })
        assertNull(cache.get("p") { loads++; null })
        assertEquals("a failure is asked again", 2, loads)
        assertNotNull(cache.get("p") { loads++; listOf(cand("u", "a.zip")) })
        now += 119_999; cache.get("p") { loads++; null }
        assertEquals(3, loads)
        now += 1
        assertNotNull(cache.get("p") { loads++; listOf(cand("u2", "a.zip")) })
        assertEquals(4, loads)
        try { cache.get("q") { throw java.io.IOException("page down") }; fail() } catch (e: java.io.IOException) { /* the owner sees it */ }
        assertNotNull("and the next one is not stuck behind it", cache.get("q") { listOf(cand("u", "a.zip")) })
    }

    @Test fun aProbeThatThrowsIsJustNoAnswer() = runBlocking {
        val repair = LinkRepair(1, RefreshBudget(), { listOf(cand("https://h/dl/movie.mkv?t=2", "movie.mkv")) }, { throw java.io.IOException("reset") }, { null })
        assertNull(repair.refresh(state().copy(validator = null), 403))
        // With a validator the size need not be probed: If-Range vouches for the bytes.
        assertNotNull(repair.refresh(state().copy(validator = "\"v\""), 403))
    }

    @Test fun anUnknownSizeIsOnlyAcceptedWithAKnownCandidateSizeAndRestartsFromZero() = runBlocking {
        val known = LinkRepair(1, RefreshBudget(), { listOf(cand("https://h/n", "movie.mkv", 777)) }, { null }, { "n" })
        val r = known.refresh(state(size = -1), 403)!!
        assertTrue(r.restart); assertEquals(777L, r.newTotal)
        val unknown = LinkRepair(1, RefreshBudget(), { listOf(cand("https://h/n", "movie.mkv", -1)) }, { c -> c.copy(size = -1) }, { null })
        assertNull("nothing to compare: not taken", unknown.refresh(state(size = -1), 403))
        val probed = LinkRepair(1, RefreshBudget(), { listOf(cand("https://h/n", "movie.mkv", -1)) }, { c -> c.copy(size = 640) }, { null })
        assertEquals(640L, probed.refresh(state(size = -1), 403)!!.newTotal)
    }

    @Test fun aKnownSizeWithoutAValidatorResumesOnlyOnAnEqualCandidateSize() = runBlocking {
        fun repair(candSize: Long, probeSize: Long) = LinkRepair(1, RefreshBudget(), { listOf(cand("https://h/n", "movie.mkv", candSize)) }, { c -> c.copy(size = probeSize) }, { null })
        assertNull(repair(-1, -1).refresh(state(), 403))        // cannot tell: no
        assertNull(repair(-1, 999).refresh(state(), 403))       // probed, other size: no
        assertNull(repair(2000, 2000).refresh(state(), 403))    // other size on the page: no
        val ok = repair(1000, 1000).refresh(state(), 403)!!
        assertFalse("the same size resumes", ok.restart)
        assertFalse(repair(-1, 1000).refresh(state(), 403)!!.restart)
    }

    @Test fun anUnknownLengthWithAValidatorAcceptsTheSameNameAndResumes() = runBlocking {
        val r = LinkRepair(1, RefreshBudget(), { listOf(cand("https://h/n", "movie.mkv", -1)) }, { null }, { null }).refresh(state().copy(validator = "\"v\""), 403)
        assertNotNull(r); assertFalse(r!!.restart)
    }

    @Test fun aRenewedLinkWithoutHeadersKeepsTheRowsHeaders() {
        val body = bytes(40_000, 21)
        val site = ExpiringSite(body, { """<a href="/new/movie.zip?token=2">movie</a>""" })
        server.dispatcher = site
        val store = Store(TransferState(server.url("/old/movie.zip?token=1").toString(), mapOf("Referer" to "https://site/"), true, body.size.toLong(), 0, "", 0, null, fileName = "movie.zip", sourceUrl = server.url("/page").toString()))
        runBlocking { FileTransfer(store, FileOutput(tmp.newFile("h.part")), HttpChunkFetcher(client), chunksFor = { 1 }, minChunkSize = 1000, progressIntervalMs = 50, backoff = {}, refresher = realRepair(30, RefreshBudget())).run() }
        assertEquals("https://site/", store.state.headers["Referer"])
        assertEquals("https://site/", site.requests.last { it.path!!.startsWith("/new/") }.getHeader("Referer"))
    }

    @Test fun aRestartLinkStartsTheDownloadOverFromZero() {
        val body = bytes(20_000, 22)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path!!.startsWith("/old/")) MockResponse().setResponseCode(403) else MockResponse().setBody(Buffer().write(body))
        }
        val store = Store(TransferState(server.url("/old/movie.zip?token=1").toString(), emptyMap(), true, -1, 0, "", 0, null, fileName = "movie.zip", sourceUrl = "https://x/page"))
        val part = tmp.newFile("r.part")
        val refresher = app.grappin.engine.LinkRefresher { _, _ -> RefreshedLink(server.url("/new/movie.zip?token=2").toString(), restart = true, newTotal = body.size.toLong()) }
        runBlocking { FileTransfer(store, FileOutput(part), HttpChunkFetcher(client), chunksFor = { 1 }, minChunkSize = 1000, progressIntervalMs = 50, backoff = {}, refresher = refresher).run() }
        assertTrue(store.log.contains("restartFresh"))
        assertArrayEquals(body, part.readBytes())
    }
}

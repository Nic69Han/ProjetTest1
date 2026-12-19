package app.grappin.explorer

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.tryFast
import app.grappin.streaming.SearchSource
import java.io.IOException

/**
 * The topics of the Actus through the extractor's own video search (the engine the Explorer already uses): one row of the page per topic (its first
 * page) and, behind "Tout voir" or a chip, an infinite list that follows the search's pages. The words searched come from the bundled catalogue,
 * in the person's language. The list of a chip begins with the curated channels that cover the topic (when [feeds] is there), newest first.
 * [NewsMore.arg] is "category/topic"; [NewsMore.page] is 0 for the first batch of a chip's list and 1 for the pages that follow.
 */
class YoutubeSearchNewsSource(
    private val gateway: () -> NewPipeGateway?,
    private val catalog: suspend () -> NewsCatalog,
    private val feeds: YoutubeFeedsSource? = null,
    // A page asks for up to a dozen topic rows at once: a few slow answers on a mobile network must not pause them all for a minute.
    private val breaker: NewPipeBreaker = NewPipeBreaker(maxFailures = 8, pauseMs = 30_000L),
    private val throttle: RequestThrottle = RequestThrottle(3, 16, 10_000L),
    private val log: (String) -> Unit = {},
) : NewsSourceClient {
    override val id = NewsSourceId.YOUTUBE_SEARCH

    override suspend fun reset() = breaker.success()

    private class Target(val category: NewsCategory, val topic: NewsTopic, val topics: NewsTopics)

    private suspend fun target(arg: String): Target {
        val p = arg.split('/')
        val c = (if (p.size == 2) NewsCategory.byId(p[0]) else null) ?: throw IOException("unknown topic")
        val topics = catalog().topics
        return Target(c, topics.find(c, p[1]) ?: throw IOException("unknown topic"), topics)
    }

    private suspend fun page(t: Target, locale: NewsLocale, after: Any?) = gateway()?.let { g ->
        breaker.tryFast("news search ${t.category.id}/${t.topic.id}", log) {
            throttle.run { g.searchStreamsPage(SearchSource.YOUTUBE, t.topics.query(t.topic, locale), after, keepLive = t.category == NewsCategory.LIVE) }
        }
    } ?: throw NewsDiagnostics.unavailable(breaker)

    private fun cards(p: app.grappin.engine.newpipe.NpPage<org.schabi.newpipe.extractor.stream.StreamInfoItem>) =
        NewsMerge.dedupe(p.items.mapNotNull { NewsKiosk.result(it, ExplorerSource.YOUTUBE) })

    override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> {
        val t = target(step.arg)
        val p = page(t, locale, null)
        val items = cards(p)
        if (items.isEmpty()) return emptyList()
        return listOf(NewsShelf("topic-${t.topic.id}", t.topics.label(t.topic, locale.lang), null, items, p.next?.let { NewsMore(id, step.arg, page = 1, handle = it) }))
    }

    override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int): NewsMorePage {
        val t = target(more.arg)
        if (more.page == 0) {
            // The first batch of a chip's list: the curated channels of the topic, then the search's first page.
            val curated = runCatching { feeds?.items(t.category, locale, t.topic.id).orEmpty() }.getOrDefault(emptyList())
            val first = try { page(t, locale, null) } catch (e: IOException) { if (curated.isEmpty()) throw e else null }
            val items = NewsMerge.dedupe(curated + first?.let(::cards).orEmpty())
            return NewsMorePage(items, NewsMore(id, more.arg, page = 1, handle = first?.next))
        }
        // A row read from the cache has no handle (it lives in memory only): the first page is asked again, then the one after it.
        val first = if (more.handle == null) page(t, locale, null) else null
        val after = more.handle ?: first?.next
        val p = if (after != null) page(t, locale, after) else first ?: return NewsMorePage(emptyList(), null)
        val items = NewsMerge.dedupe((first?.takeIf { p !== it }?.let(::cards).orEmpty()) + cards(p))
        return NewsMorePage(items, p.next?.let { more.copy(handle = it) })
    }
}

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.explorer.ExplorerFormat
import app.grappin.explorer.ExplorerMark
import app.grappin.explorer.ExplorerNowPlaying
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsShelfKey
import app.grappin.explorer.NewsUi
import app.grappin.ui.settings.GlyphIcon

/** The red of the "DIRECT" badge (the same on both themes: it sits on a picture). */
private val LiveRed = Color(0xFFE5484D)

@Composable
internal fun NewsCategory.label(): String = stringResource(labelRes())

internal fun NewsCategory.labelRes(): Int = when (this) {
    NewsCategory.NEWS -> R.string.news_cat_news
    NewsCategory.SPORT -> R.string.news_cat_sport
    NewsCategory.GAMING -> R.string.news_cat_gaming
    NewsCategory.LIVE -> R.string.news_cat_live
    NewsCategory.MUSIC -> R.string.news_cat_music
    NewsCategory.PODCASTS -> R.string.news_cat_podcasts
    NewsCategory.FILMS -> R.string.news_cat_films
}

/** The title of a shelf: the one its source gives (in the person's language), else ours. */
@Composable
internal fun NewsShelf.heading(): String = title ?: newsKeyTitle(key)

@Composable
internal fun newsKeyTitle(key: NewsShelfKey?): String = stringResource(newsKeyRes(key))

/** The title of a keyed shelf (the one the page shows when the source gave none). */
internal fun newsKeyRes(key: NewsShelfKey?): Int =
    when (key) {
        NewsShelfKey.LIVE_NOW -> R.string.news_shelf_live_now
        NewsShelfKey.TOP -> R.string.news_shelf_top
        NewsShelfKey.MOST_VIEWED -> R.string.news_shelf_most_viewed
        NewsShelfKey.NEW_HOT -> R.string.news_shelf_new_hot
        NewsShelfKey.MORE -> R.string.news_shelf_more
        NewsShelfKey.LATEST -> R.string.news_shelf_latest
        NewsShelfKey.POPULAR -> R.string.news_shelf_popular
        NewsShelfKey.TRENDING, null -> R.string.news_shelf_trending
    }

/** "480 k vues", "1,2 M spectateurs": what the source says about the audience, else its number said in words; null when it says nothing. */
@Composable
internal fun audienceLabel(r: ExplorerResult): String? =
    r.viewsText ?: r.viewCount?.takeIf { it > 0 }?.let { stringResource(if (r.live) R.string.news_watching else R.string.news_views, ExplorerFormat.fans(it)) }

/** "il y a 2 h": how long ago the video was published (the date when the source gives one, else the source's own words); null when unknown or on air. */
@Composable
internal fun ageLabel(r: ExplorerResult): String? {
    if (r.live) return null
    val at = r.publishedMs ?: return r.agoText
    return remember(at) {
        val now = System.currentTimeMillis()
        android.text.format.DateUtils.getRelativeTimeSpanString(at.coerceAtMost(now), now, android.text.format.DateUtils.MINUTE_IN_MILLIS, android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE).toString().replaceFirstChar { it.lowercase() }
    }
}

/** True for a video published in the last three hours (it carries the amber dot). */
internal fun isFresh(r: ExplorerResult, nowMs: Long = System.currentTimeMillis()): Boolean = !r.live && r.publishedMs?.let { nowMs - it in 0..FRESH_MS } == true

private const val FRESH_MS = 3 * 3_600_000L

/** "il y a 2 h · 480 k vues": the age (first: it is what tells a fresh video) and the audience; null when the source says neither. */
@Composable
internal fun viewsLabel(r: ExplorerResult): String? = listOfNotNull(ageLabel(r), audienceLabel(r)).joinToString(" · ").ifEmpty { null }

/**
 * The categories of the second row, under the type row (shown on the online side of the Actus type, with no text typed), and under them the topics
 * of the chosen category ("Tout", then one chip per topic: a topic opens its own endless list).
 */
@Composable
internal fun NewsCategoryChips(news: NewsUi, actions: ExplorerActions) {
    val cd = stringResource(R.string.news_categories_cd)
    DiscoverChips(Modifier.semantics { contentDescription = cd }) {
        NewsCategory.ROW.forEach { c -> DiscoverChip(c.label(), c == news.category, { actions.newsCategory(c) }) }
    }
    val topics = news.topics.of(news.category)
    if (topics.isNotEmpty()) {
        val lang = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]?.language ?: "en"
        val topicsCd = stringResource(R.string.news_topics_cd)
        DiscoverChips(Modifier.semantics { contentDescription = topicsCd }) {
            DiscoverChip(stringResource(R.string.news_topic_all), news.topic == null, { actions.newsTopic(null) })
            topics.forEach { t -> DiscoverChip(news.topics.label(t, lang), t.id == news.topic, { actions.newsTopic(t.id) }) }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ the home of the Actus

/**
 * The Actus type with no text: the shelves of the category (a row of 200 dp cards each, with "Tout voir ›"), or the vertical list of one shelf,
 * or the offline card when nothing could be had.
 */
internal fun LazyListScope.newsHomeItems(state: ExplorerUiState, actions: ExplorerActions) {
    val ui = state.news
    val listing = ui.listing
    if (listing != null) {
        // The way back to the shelves is on the page (not only the back button): the list of a shelf or of a topic is never a dead end.
        item(key = "news-list-back", contentType = "news-back") { NewsBackRow { actions.newsTopic(null) } }
        item(key = "news-list-title", contentType = "title") {
            SectionTitle(listing.title ?: newsKeyTitle(listing.key), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp))
        }
        items(listing.items, key = { "nl-" + it.key }, contentType = { "row" }) { r -> ResultRow(r, actions) }
        // The footer says it all: a spinner or a retry while pages remain, else the end (it must not be said twice).
        listFooter(listing.hasMore || listing.loadingMore, listing.loadFailed && !listing.loadingMore, actions::newsMore)
        return
    }
    val shelves = ui.shelves
    when {
        shelves == null && ui.failed -> item(key = "news-failed") { DiscoverProblem(stringResource(R.string.news_offline), { actions.newsHome(true) }) }
        shelves == null -> item(key = "news-loading") { DiscoverSpinner() }
        else -> {
            // Only part of the page could be built: the line says so with one "Réessayer" (it takes the place of the refresh affordance), never "that's everything".
            if (ui.partial) item(key = "news-partial", contentType = "news-partial") { NewsPartialRow(ui.refreshing, actions) }
            else item(key = "news-refresh", contentType = "news-refresh") { NewsRefreshRow(ui.refreshing, actions) }
            // English news shown because nothing was found in the language of the app: said once, in one line (never a silent switch of language).
            if (ui.fallback) item(key = "news-fallback", contentType = "news-fallback") { NewsFallbackRow() }
            shelves.forEach { shelf ->
            item(key = "news-title-" + shelf.id, contentType = "news-title") { NewsShelfTitle(shelf) { actions.newsOpenShelf(shelf) } }
            item(key = "news-row-" + shelf.id, contentType = "news-row") {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(shelf.items.take(ui.rowItems), key = { it.key }, contentType = { "news-card" }) { r -> NewsCard(r, actions) }
                }
            }
            }
        }
    }
}

/** "‹ All shelves": back from a list to the shelves of the category. */
@Composable
private fun NewsBackRow(onBack: () -> Unit) {
    val g = grappin
    val label = stringResource(R.string.news_back_all)
    val cd = stringResource(R.string.news_back_all_cd)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClickLabel = cd, onClick = onBack).padding(horizontal = 8.dp).semantics { contentDescription = cd },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            GlyphIcon(LibGlyphs.ChevronLeft, if (g.dark) g.amber else g.navy, 18.dp)
            Text(label, color = if (g.dark) g.amber else g.navy, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
    }
}

/** The refresh affordance at the top of the shelves: "Actualiser" (a small spinner while the shelves are being renewed; the old ones stay meanwhile). */
@Composable
private fun NewsRefreshRow(refreshing: Boolean, actions: ExplorerActions) {
    val g = grappin
    val label = stringResource(R.string.news_refresh)
    val cd = stringResource(R.string.news_refresh_cd)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        if (refreshing) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = g.amber, strokeWidth = 2.dp)
        Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(enabled = !refreshing, role = Role.Button, onClickLabel = cd) { actions.newsRefresh() }.padding(horizontal = 8.dp).semantics { contentDescription = cd }, contentAlignment = Alignment.Center) {
            Text("↻ $label", color = if (g.dark) g.amber else g.navy, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
    }
}

/** "Showing English news: nothing found in your language yet.": the page is the English one because the language of the app gave nothing. */
@Composable
private fun NewsFallbackRow() {
    Text(stringResource(R.string.news_fallback), color = grappin.muted, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp))
}

/** "Only part of the news could be loaded. ↻ Try again": an honest line when a source failed, with one retry (a small spinner while it runs). */
@Composable
private fun NewsPartialRow(refreshing: Boolean, actions: ExplorerActions) {
    val g = grappin
    val label = stringResource(R.string.disc_retry)
    val note = stringResource(R.string.news_partial)
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(note, color = g.muted, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
        if (refreshing) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = g.amber, strokeWidth = 2.dp)
        Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(enabled = !refreshing, role = Role.Button, onClickLabel = label) { actions.newsHome(true) }.padding(horizontal = 8.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            Text("↻ $label", color = if (g.dark) g.amber else g.navy, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
    }
}

@Composable
private fun NewsShelfTitle(shelf: NewsShelf, onSeeAll: () -> Unit) {
    val title = shelf.heading()
    val cd = stringResource(R.string.news_see_all_cd, title)
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(title, Modifier.weight(1f))
        Box(Modifier.clearAndSetSemantics { contentDescription = cd; role = Role.Button }) { SeeAll(stringResource(R.string.ex_see_all), onSeeAll) }
    }
}

/**
 * A video of a shelf: the picture with a red "DIRECT" badge (a broadcast) or its length, two lines of title, "Channel · views" and the cloud /
 * tick mark. A tap plays it (a spinner while its sound is found, bars while it plays), a long press opens the link preview, ↓ keeps it (never a broadcast).
 */
@Composable
private fun NewsCard(r: ExplorerResult, actions: ExplorerActions) {
    val g = grappin
    val playback = LocalExplorerPlaybackState.current
    val finding = LocalExplorerFindingState.current
    val mark by remember(r.key) { derivedStateOf { ExplorerNowPlaying.markOf(r, playback.value, finding.value) } }
    val active = mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED
    val marks = LocalExplorerMarks.current
    val marked = marks.marked(r)
    val onPhone = remember(marks, r.key) { marked && marks.isOnPhone(r) }
    val where = if (marked) stringResource(if (onPhone) R.string.stream_cd_local else R.string.stream_cd_cloud) else null
    val views = viewsLabel(r)
    val fresh = remember(r.key) { isFresh(r) }
    val newWord = stringResource(R.string.news_new_cd)
    val liveWord = stringResource(R.string.ex_live)
    val said = r.title + (r.subtitle?.let { ", $it" } ?: "") + (views?.let { ", $it" } ?: "") + (if (r.live) ", $liveWord" else "") + (if (fresh) ", $newWord" else "") + (where?.let { ", $it" } ?: "")
    val keep = stringResource(R.string.ex_keep_cd, r.title)
    Box(Modifier.width(200.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).resultTap(r, actions, tapLabel(r, mark), markText(mark)).clearAndSetSemantics { contentDescription = said },
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(Modifier.fillMaxWidth().height(112.dp)) {
                Cover(r.coverUrl, r.title, Modifier.matchParentSize(), RoundedCornerShape(12.dp))
                if (r.live) Box(Modifier.align(Alignment.TopStart).padding(6.dp).height(20.dp).clip(RoundedCornerShape(5.dp)).background(LiveRed).padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.news_live_badge), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                else ExplorerFormat.duration(r.durationSec)?.let { d ->
                    Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).height(20.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = 0.75f)).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                        Text(d, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    }
                }
                when (mark) {
                    ExplorerMark.FINDING -> androidx.compose.material3.CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), color = g.amber, strokeWidth = 3.dp)
                    ExplorerMark.PLAYING, ExplorerMark.PAUSED -> Box(Modifier.align(Alignment.BottomStart).padding(6.dp).height(20.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = 0.75f)).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                        NowPlayingBars(mark == ExplorerMark.PLAYING, Modifier, Color(0xFFFFB547))
                    }
                    ExplorerMark.IDLE -> Unit
                }
            }
            Text(
                r.title, color = if (active) g.accent else g.ink, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (marked && !r.live) SourceMark(onPhone, describe = false, size = 12.sp)
                Text(r.subtitle.orEmpty(), color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
            if (views != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                // The amber dot: published in the last three hours.
                if (fresh) Box(Modifier.size(7.dp).clip(CircleShape).background(g.amber))
                Text(views, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // ♥ the video is liked by its address (a broadcast has no heart, like it has no ↓).
        Box(Modifier.align(Alignment.TopEnd).padding(end = 44.dp)) { ResultHeart(r, actions, onScrim = true) }
        // ↓ "Garder": a broadcast has no end and cannot be kept.
        if (!r.live) Box(
            Modifier.align(Alignment.TopEnd).size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = keep) { actions.keep(r) }.semantics { contentDescription = keep },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) { GlyphIcon(LibGlyphs.Download, Color.White, 16.dp) }
        }
    }
}

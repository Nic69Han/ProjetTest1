package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.explorer.EpisodeOrder
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerMark
import app.grappin.explorer.ExplorerNowPlaying
import app.grappin.explorer.PodcastCategory
import app.grappin.explorer.PodcastEpisodes
import app.grappin.explorer.PodcastLanguages
import app.grappin.explorer.PodcastMixer
import app.grappin.explorer.PodcastShow
import app.grappin.explorer.PodcastShowState
import app.grappin.explorer.PodcastUi
import app.grappin.streaming.PodcastEpisode
import app.grappin.ui.settings.Glyphs
import app.grappin.ui.settings.GlyphIcon

// ------------------------------------------------------------------------------------------------------------------------------ names

/** The name of a top-level category in the person's language (the string of the app); sub-categories use the name the directory gives. */
private fun PodcastCategory.nameRes(): Int? = when (id) {
    1301 -> R.string.pod_cat_1301; 1321 -> R.string.pod_cat_1321; 1303 -> R.string.pod_cat_1303; 1304 -> R.string.pod_cat_1304; 1483 -> R.string.pod_cat_1483
    1511 -> R.string.pod_cat_1511; 1512 -> R.string.pod_cat_1512; 1487 -> R.string.pod_cat_1487; 1305 -> R.string.pod_cat_1305; 1502 -> R.string.pod_cat_1502
    1310 -> R.string.pod_cat_1310; 1489 -> R.string.pod_cat_1489; 1314 -> R.string.pod_cat_1314; 1533 -> R.string.pod_cat_1533; 1324 -> R.string.pod_cat_1324
    1545 -> R.string.pod_cat_1545; 1309 -> R.string.pod_cat_1309; 1318 -> R.string.pod_cat_1318; 1488 -> R.string.pod_cat_1488
    else -> null
}

@Composable
private fun categoryLabel(c: PodcastCategory): String = c.nameRes()?.let { stringResource(it) } ?: c.name

/** [list] sorted by the names shown, in the person's language. */
@Composable
private fun sortedByLabel(list: List<PodcastCategory>): List<Pair<PodcastCategory, String>> {
    val locale = LocalContext.current.resources.configuration.locales[0] ?: java.util.Locale.getDefault()
    val labels = list.map { it to categoryLabel(it) }
    return remember(labels, locale) { val c = java.text.Collator.getInstance(locale); labels.sortedWith { a, b -> c.compare(a.second, b.second) } }
}

// ------------------------------------------------------------------------------------------------------------------------------ the lists

/** The language chips: the app's language, "all languages", then the others. Each name is in its own language. */
@Composable
internal fun PodcastLanguageChips(ui: PodcastUi, actions: ExplorerActions, modifier: Modifier = Modifier) {
    DiscoverChips(modifier) {
        PodcastLanguages.chips(ui.defaultLanguage).forEach { code ->
            val label = if (code == PodcastLanguages.ALL) stringResource(R.string.pod_all_languages) else nativeLanguageName(code)
            DiscoverChip(label, code == ui.language, { actions.podcastLanguage(code) })
        }
    }
}

/** The "Podcasts" page of a search: the language chips and the shows found, page after page. */
internal fun LazyListScope.podcastSearchItems(ui: PodcastUi, query: String, actions: ExplorerActions) {
    item(key = "pod-langs", contentType = "chips") { PodcastLanguageChips(ui, actions) }
    podcastShowsItems(ui, stringNone = { stringResource(R.string.pod_none, query.trim()) }, actions = actions)
}

/** The shows of the list (search or category), the spinner while the first answers come, the retry offline, the end of the list. */
private fun LazyListScope.podcastShowsItems(ui: PodcastUi, stringNone: @Composable () -> String, actions: ExplorerActions) {
    val shows = ui.shows.orEmpty()
    if (shows.isNotEmpty()) {
        item(key = "pod-title", contentType = "title") { SectionTitle(stringResource(R.string.pod_shows), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp)) }
        items(shows, key = { it.id }, contentType = { "podcast" }) { s -> PodcastShowRow(s, s.id in ui.unresolved, actions) }
        listFooter(ui.hasMore || ui.loadingMore, ui.loadFailed && !ui.loadingMore, actions::loadMorePodcasts)
    } else when {
        ui.loadFailed -> item(key = "pod-offline") { DiscoverProblem(stringResource(R.string.ex_offline), actions::loadMorePodcasts) }
        !ui.started -> item(key = "pod-loading") { DiscoverSpinner() }
        else -> item(key = "pod-none") { Text(stringNone(), color = grappin.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp)) }
    }
}

/** The right chevron, turned round in a right-to-left language. */
@Composable
private fun Chevron() {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(Modifier.graphicsLayer { scaleX = if (rtl) -1f else 1f }) { GlyphIcon(Glyphs.Chevron, grappin.muted, 18.dp) }
}

/** A show of a list: cover 60 dp, name, producer, "468 épisodes", chevron. A show whose feed was not found is greyed out and does not open. */
@Composable
internal fun PodcastShowRow(show: PodcastShow, grey: Boolean, actions: ExplorerActions) {
    val g = grappin
    val count = show.episodes?.let { pluralStringResource(R.plurals.pod_n_episodes, it, it) }
    val cd = if (grey) stringResource(R.string.pod_unavailable_cd, show.title) else listOfNotNull(show.title, show.producer, count).joinToString(", ")
    val open = stringResource(R.string.pod_open_cd, show.title)
    // The row opens the page; the heart beside it follows the show without opening it (a show that cannot open has none).
    val follow = remember(show.id, show.title, show.coverUrl, show.episodes) { if (grey) null else app.grappin.explorer.LikedPages.refOf(show) }
    Row(Modifier.fillMaxWidth().alpha(if (grey) 0.45f else 1f), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 76.dp)
                .clickable(enabled = !grey, role = Role.Button, onClickLabel = open) { actions.openPodcast(show) }
                .semantics(mergeDescendants = true) { contentDescription = cd }.padding(start = 20.dp, end = if (follow != null) 4.dp else 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Cover(show.coverUrl, show.title, Modifier.size(60.dp), RoundedCornerShape(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(show.title, color = g.ink, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (show.producer != null) Text(show.producer, color = g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (count != null) Text(count, color = g.muted, fontSize = 12.sp, maxLines = 1)
            }
            Chevron()
        }
        if (follow != null) HeartButton(app.grappin.explorer.LikedPages.isLiked(LocalLikedKeys.current, follow), { actions.toggleLike(follow) }, Modifier.padding(end = 8.dp), title = show.title)
    }
}

/** The row of the "All" page: a few covers with the name under each; "See all ›" opens the Podcasts page. */
internal fun LazyListScope.podcastRowItems(shows: List<PodcastShow>, actions: ExplorerActions) {
    item(key = "pod-row-title") { PartTitle(stringResource(R.string.ex_filter_podcasts), true) { actions.filter(ExplorerFilter.PODCASTS) } }
    item(key = "pod-row") {
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shows.take(PodcastMixer.ROW_SIZE), key = { it.id }) { s -> PodcastCard(s, actions) }
        }
    }
}

@Composable
private fun PodcastCard(show: PodcastShow, actions: ExplorerActions) {
    val g = grappin
    val cd = listOfNotNull(show.title, show.producer).joinToString(", ")
    Column(
        Modifier.width(104.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = stringResource(R.string.pod_open_cd, show.title)) { actions.openPodcast(show) }
            .semantics(mergeDescendants = true) { contentDescription = cd },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Cover(show.coverUrl, show.title, Modifier.size(104.dp), RoundedCornerShape(12.dp))
        Text(show.title, color = g.ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (show.producer != null) Text(show.producer, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ categories

/** The home of the Podcasts chip: the grid of categories, or the open category (its sub-category chips, the language chips and its top shows). */
internal fun LazyListScope.podcastHomeItems(ui: PodcastUi, actions: ExplorerActions) {
    val open = ui.category
    if (open == null) {
        item(key = "pod-cats-title", contentType = "title") { SectionTitle(stringResource(R.string.pod_categories), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp)) }
        item(key = "pod-cats", contentType = "categories") { CategoryGrid(ui, actions) }
        return
    }
    item(key = "pod-cat-title", contentType = "title") { SectionTitle(categoryLabel(open), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 2.dp)) }
    item(key = "pod-cat-subs", contentType = "chips") { SubCategoryChips(ui, open, actions) }
    item(key = "pod-langs", contentType = "chips") { PodcastLanguageChips(ui, actions) }
    podcastShowsItems(ui, stringNone = { stringResource(R.string.pod_category_none) }, actions = actions)
}

@Composable
private fun SubCategoryChips(ui: PodcastUi, open: PodcastCategory, actions: ExplorerActions) {
    val subs = sortedByLabel(ui.tree.subs(open.id))
    if (subs.isEmpty()) return
    DiscoverChips {
        DiscoverChip(stringResource(R.string.pod_sub_all), ui.sub == null, { actions.podcastSub(null) })
        subs.forEach { (c, label) -> DiscoverChip(label, ui.sub?.id == c.id, { actions.podcastSub(c) }) }
    }
}

/** The 19 top-level categories as tiles of three columns; every tile has a cover (the top show of the category) or, until it is found, its colour and name. */
@Composable
private fun CategoryGrid(ui: PodcastUi, actions: ExplorerActions) {
    val tops = sortedByLabel(ui.tree.tops)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tops.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (c, label) -> CategoryTile(c, label, ui.covers[c.id], { actions.podcastCategory(c) }, Modifier.weight(1f)) }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun CategoryTile(c: PodcastCategory, label: String, cover: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cd = stringResource(R.string.pod_category_cd, label)
    Box(
        modifier.height(72.dp).clip(RoundedCornerShape(14.dp)).background(Color(c.fallbackColor))
            .clickable(role = Role.Button, onClickLabel = cd, onClick = onClick).semantics { contentDescription = cd },
    ) {
        // The colour is always there: it is the tile while the cover is looked for, or when there is none.
        if (cover != null) ArtImage(cover, null, Modifier.matchParentSize(), ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Black.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.8f))))
        Text(
            label, color = Color(0xFFF2F3F7), fontSize = 13.sp, lineHeight = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 8.dp, bottom = 8.dp),
        )
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ the page of a show

/**
 * The page of a show, built like the page of an artist: the cover under a veil, the name, "Europe 1 · 1 496 épisodes · Histoire", "Écouter" and
 * "Garder les 10"; then Récents / Plus anciens / Rechercher and the episodes, page after page.
 */
@Composable
internal fun PodcastShowContent(st: PodcastShowState, lookahead: Int, actions: ExplorerActions) {
    val g = grappin
    val list = rememberLazyListState()
    ScrollEndEffect(list, lookahead, st.loading, st.episodes.size) { if (st.hasMore) actions.podcastMoreEpisodes() }
    LazyColumn(Modifier.fillMaxSize().background(g.ground), state = list, contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "header", contentType = "header") { PodcastHeader(st, actions) }
        item(key = "chips", contentType = "chips") {
            DiscoverChips(Modifier.padding(top = 8.dp)) {
                DiscoverChip(stringResource(R.string.pod_order_recent), st.order == EpisodeOrder.RECENT, { actions.podcastOrder(EpisodeOrder.RECENT) })
                DiscoverChip(stringResource(R.string.pod_order_older), st.order == EpisodeOrder.OLDEST, { actions.podcastOrder(EpisodeOrder.OLDEST) })
                DiscoverChip(stringResource(R.string.pod_search), st.searching, { actions.podcastSearching(!st.searching) })
            }
        }
        if (st.searching) item(key = "search", contentType = "search") { EpisodeSearchField(st.query, actions, Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
        item(key = "title", contentType = "title") { SectionTitle(stringResource(R.string.pod_episodes), Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp)) }
        items(st.episodes, key = { "ep:" + (it.guid ?: it.audioUrl) }, contentType = { "episode" }) { e -> EpisodeRow(st, e, actions) }
        when {
            st.failed -> item(key = "failed") { DiscoverProblem(stringResource(R.string.pod_feed_failed), actions::podcastRetry) }
            st.episodes.isEmpty() && st.loading -> item(key = "loading") { DiscoverSpinner() }
            st.episodes.isEmpty() -> item(key = "none") {
                Text(
                    if (st.query.isNotBlank()) stringResource(R.string.pod_episodes_search_none, st.query.trim()) else stringResource(R.string.pod_episodes_none),
                    color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp),
                )
            }
            else -> {
                listFooter(st.hasMore || st.loading, false, actions::podcastMoreEpisodes)
                if (st.truncated && !st.hasMore && !st.loading) item(key = "truncated") {
                    Text(stringResource(R.string.pod_truncated), color = g.muted, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp))
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PodcastHeader(st: PodcastShowState, actions: ExplorerActions) {
    val g = grappin
    val show = st.show
    val count = show.episodes ?: st.matching.takeIf { !st.loading && !st.failed && st.query.isEmpty() && it > 0 }
    val countLine = count?.let { pluralStringResource(R.plurals.pod_n_episodes, it, it) }
    val meta = listOfNotNull(show.producer, countLine, show.genre).joinToString(" · ")
    val listen = stringResource(R.string.pod_listen)
    val listenCd = stringResource(R.string.pod_listen_cd, show.title)
    val keep = stringResource(R.string.pod_keep_latest)
    val keepCd = stringResource(R.string.pod_keep_latest_cd, show.title)
    val canAct = st.episodes.isNotEmpty()
    Box(Modifier.fillMaxWidth().background(g.ground)) {
        if (st.cover != null) ArtImage(st.cover, null, Modifier.matchParentSize(), ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(g.ground.copy(alpha = 0.72f), g.ground.copy(alpha = 0.93f), g.ground))))
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 6.dp)) {
            RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), { actions.back() })
            Text(show.title, color = g.ink, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp, top = 56.dp).semantics { heading() })
            if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp, top = 2.dp))
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(start = 12.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.amber).clickable(enabled = canAct, role = Role.Button, onClickLabel = listenCd) { actions.podcastListen() }
                        .padding(horizontal = 18.dp).semantics { contentDescription = listenCd },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GlyphIcon(LibGlyphs.Play, g.onAmber, 16.dp)
                    Text(listen, color = g.onAmber, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                Row(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.card).clickable(enabled = canAct, role = Role.Button, onClickLabel = keepCd) { actions.podcastKeepLatest() }
                        .padding(horizontal = 18.dp).semantics { contentDescription = keepCd },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GlyphIcon(LibGlyphs.Download, g.ink, 16.dp)
                    Text(keep, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                // "♡ Suivre" → "♥ Suivi": the show's page is found again in the Favourites.
                val follow = remember(show.id, show.title, show.coverUrl, show.episodes) { app.grappin.explorer.LikedPages.refOf(show) }
                if (follow != null) FollowButton(app.grappin.explorer.LikedPages.isLiked(LocalLikedKeys.current, follow), show.title, { actions.toggleLike(follow) })
            }
        }
    }
}

@Composable
private fun EpisodeSearchField(query: String, actions: ExplorerActions, modifier: Modifier = Modifier) {
    val g = grappin
    val keyboard = LocalSoftwareKeyboardController.current
    val hint = stringResource(R.string.pod_search_hint)
    val clear = stringResource(R.string.st_search_clear)
    Row(
        modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).background(g.card).border(1.5.dp, if (query.isNotEmpty()) g.amber else g.divider, RoundedCornerShape(24.dp)).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlyphIcon(LibGlyphs.Search, g.muted, 18.dp)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                query, { actions.podcastEpisodeQuery(it) }, singleLine = true, textStyle = TextStyle(fontFamily = Figtree, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = g.ink),
                cursorBrush = SolidColor(g.accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                decorationBox = { inner -> if (query.isEmpty()) Text(hint, color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); inner() },
            )
        }
        if (query.isNotEmpty()) Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = clear) { actions.podcastEpisodeQuery("") }.semantics { contentDescription = clear },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(LibGlyphs.Close, g.muted, 14.dp) }
    }
}

/** "Hier · 52 min": how long ago the episode came out, and how long it is. */
@Composable
private fun episodeMeta(e: PodcastEpisode): String {
    val context = LocalContext.current
    val now = remember { System.currentTimeMillis() }
    val ageText = when (val a = PodcastEpisodes.age(e.publishedMs, now)) {
        null -> null
        PodcastEpisodes.Age.Today -> stringResource(R.string.pod_today)
        PodcastEpisodes.Age.Yesterday -> stringResource(R.string.pod_yesterday)
        is PodcastEpisodes.Age.Days -> pluralStringResource(R.plurals.pod_days_ago, a.n, a.n)
        is PodcastEpisodes.Age.Weeks -> pluralStringResource(R.plurals.pod_weeks_ago, a.n, a.n)
        is PodcastEpisodes.Age.On -> remember(a.epochMs) {
            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, context.resources.configuration.locales[0] ?: java.util.Locale.getDefault()).format(java.util.Date(a.epochMs))
        }
    }
    val len = PodcastEpisodes.lengthParts(e.durationSec)?.let { (h, m) -> if (h > 0) stringResource(R.string.pod_hours_minutes, h, m) else stringResource(R.string.pod_minutes, m) }
    return listOfNotNull(ageText, len).joinToString(" · ")
}

/** An episode: the show's cover, the title, "Hier · 52 min", and the round ▶ and ↓ buttons. A tap on the row plays (or pauses) it. */
@Composable
private fun EpisodeRow(st: PodcastShowState, e: PodcastEpisode, baseActions: ExplorerActions) {
    val g = grappin
    val playback = LocalExplorerPlaybackState.current
    val markState = remember(e.audioUrl) { derivedStateOf { ExplorerNowPlaying.episodeMarkOf(e.audioUrl, playback.value) } }
    val mark by markState
    val active = mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED
    // The episode that plays opens in its row like a song (a large cover, the bar, the buttons): see InlineRow.
    val inline = rememberInlineRow("ep-" + (e.guid ?: e.audioUrl), active, expandable = true)
    val actions = remember(baseActions, inline?.id, inline?.host) {
        if (inline == null) baseActions else OpeningEpisodeActions(baseActions, inline.id, inline.host) { markState.value }
    }
    var everOpen by remember(e.audioUrl) { mutableStateOf(false) }
    if (inline?.open == true) everOpen = true
    val meta = episodeMeta(e)
    val play = if (mark == ExplorerMark.PLAYING) stringResource(R.string.play_pause_cd, e.title) else stringResource(R.string.ex_play_cd, e.title)
    val keep = stringResource(R.string.ex_keep_cd, e.title)
    val state = if (mark == ExplorerMark.PLAYING) stringResource(R.string.disc_chart_row_playing) else if (mark == ExplorerMark.PAUSED) stringResource(R.string.lib_paused) else null
    Column(Modifier.inlineAnimated(everOpen)) {
    if (inline != null && inline.open) {
        val ref0 = remember(e.audioUrl, e.title, st.show.title, st.cover) {
            app.grappin.explorer.PodcastHosts.audioUrl(e.audioUrl)?.let { url -> app.grappin.player.FavoriteRef(url, e.title, st.show.title, st.cover, false, (e.durationSec ?: 0) * 1000L) }
        }
        val spec = remember(e, st.cover) { InlineSpec(e.title, st.show.title, meta.ifBlank { null }, false, false) { m -> Cover(st.cover, st.show.title, m, RoundedCornerShape(0.dp)) } }
        InlineOpenRegion(
            inline, spec, active,
            heart = { if (ref0 != null) HeartButton(app.grappin.player.Favorites.isFavorite(LocalFavoriteKeys.current, ref0.key), { actions.toggleFavorite(ref0) }, title = e.title) },
            onKeep = { actions.keepEpisode(e) },
            onReplay = { baseActions.playEpisode(e) },
        )
        return@Column
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(role = Role.Button, onClickLabel = play) { actions.playEpisode(e) }.padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = e.title + ", " + meta; if (state != null) stateDescription = state },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Cover(st.cover, st.show.title, Modifier.size(52.dp), RoundedCornerShape(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (active) NowPlayingBars(mark == ExplorerMark.PLAYING, Modifier, g.accent)
                    Text(e.title, color = if (active) g.accent else g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                }
                if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // An episode is liked by its audio address (the one the player streams it from); the Favourites list plays it from there.
        val ref = remember(e.audioUrl, e.title, st.show.title, st.cover) {
            app.grappin.explorer.PodcastHosts.audioUrl(e.audioUrl)?.let { url -> app.grappin.player.FavoriteRef(url, e.title, st.show.title, st.cover, false, (e.durationSec ?: 0) * 1000L) }
        }
        if (ref != null) HeartButton(app.grappin.player.Favorites.isFavorite(LocalFavoriteKeys.current, ref.key), { actions.toggleFavorite(ref) }, title = e.title)
        RowButton(LibGlyphs.Play, play, mark = mark) { actions.playEpisode(e) }
        RowButton(LibGlyphs.Download, keep) { actions.keepEpisode(e) }
    }
    }
}

/** An episode that starts or resumes also opens its row; the ▶ keeps its meaning (a pause stays closed). */
private class OpeningEpisodeActions(
    private val base: ExplorerActions, private val id: String, private val host: PlayerHost, private val mark: () -> ExplorerMark,
) : ExplorerActions by base {
    override fun playEpisode(e: PodcastEpisode) {
        val m = mark()
        val o = app.grappin.player.InlineTap.opens(starts = m == ExplorerMark.IDLE, resumes = m == ExplorerMark.PAUSED)
        base.playEpisode(e)
        if (o) InlineRows.tapped(id, host.playerFailureSeq.value)
    }
}

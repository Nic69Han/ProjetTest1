package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicVideo
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.TheaterComedy
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.explorer.ExplorerAllHome
import app.grappin.explorer.ExplorerKind
import app.grappin.explorer.VideoCategory
import java.util.Locale

/** The symbol drawn on the tile of a category, by the name the catalogue gives it (a play mark for a name the app does not know). */
internal fun videoGlyph(name: String): ImageVector = when (name) {
    "comedy" -> Icons.Filled.TheaterComedy
    "clips" -> Icons.Filled.MusicVideo
    "gaming" -> Icons.Filled.SportsEsports
    "live" -> Icons.Filled.Sensors
    "sport" -> Icons.Filled.SportsSoccer
    "trailers" -> Icons.Filled.Movie
    "tutorials" -> Icons.Filled.School
    "kids" -> Icons.Filled.ChildCare
    "cooking" -> Icons.Filled.Restaurant
    "tech" -> Icons.Filled.Memory
    "travel" -> Icons.Filled.Flight
    "documentaries" -> Icons.Filled.Public
    "animation" -> Icons.Filled.Animation
    "vlogs" -> Icons.Filled.Videocam
    "beauty" -> Icons.Filled.Face
    "cars" -> Icons.Filled.DirectionsCar
    "science" -> Icons.Filled.Science
    "animals" -> Icons.Filled.Pets
    "fitness" -> Icons.Filled.FitnessCenter
    "diy" -> Icons.Filled.Handyman
    "esports" -> Icons.Filled.EmojiEvents
    "anime" -> Icons.Filled.AutoAwesome
    "interviews" -> Icons.Filled.Mic
    "asmr" -> Icons.Filled.Headphones
    else -> Icons.Filled.PlayArrow
}

/** The names of the symbols the app draws (the catalogue's glyphs are checked against it). */
internal val VIDEO_GLYPH_NAMES: List<String> = listOf(
    "comedy", "clips", "gaming", "live", "sport", "trailers", "tutorials", "kids", "cooking", "tech", "travel", "documentaries",
    "animation", "vlogs", "beauty", "cars", "science", "animals", "fitness", "diy", "esports", "anime", "interviews", "asmr",
)

@Composable
private fun categoryLocale(): Locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()

private fun gradientOf(c: VideoCategory) = Brush.linearGradient(listOf(Color(c.colors.first), Color(c.colors.second)), Offset(0f, 0f), Offset(400f, 500f))

/** A tile of a category: its gradient and symbol, covered by its picture once it is known; the name sits at the bottom. */
@Composable
internal fun VideoCategoryTile(c: VideoCategory, cover: String?, onClick: () -> Unit, onVisible: () -> Unit, modifier: Modifier = Modifier) {
    val label = c.label(categoryLocale())
    val cd = stringResource(R.string.ex_video_category_cd, label)
    LaunchedEffect(c.key) { onVisible() }
    Box(
        modifier.height(72.dp).clip(RoundedCornerShape(14.dp)).background(gradientOf(c))
            .clickable(role = Role.Button, onClickLabel = cd, onClick = onClick).semantics { contentDescription = cd },
    ) {
        // The gradient and the symbol are always there: they are the tile while the picture loads, or when there is none.
        if (cover != null) ArtImage(cover, null, Modifier.matchParentSize(), ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.3f to Color.Black.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.82f))))
        Icon(videoGlyph(c.glyph), null, Modifier.align(Alignment.TopStart).padding(8.dp).size(18.dp), tint = Color.White.copy(alpha = 0.92f))
        Text(
            label, color = Color(0xFFF2F3F7), fontSize = 14.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 8.dp, bottom = 8.dp),
        )
    }
}

/**
 * The Videos type with no text: the grid of categories (three tiles a row, like the music genres), or, once one is open, its page: a title with a
 * back button, then its videos page after page (▶ plays, a tap streams, ↓ keeps, ♥ favourites; the same rows as everywhere else).
 */
internal fun LazyListScope.videoHomeItems(
    state: ExplorerUiState, actions: ExplorerActions,
    /** The rows of the open category in the order and period chosen (worked out once by the caller), and whether its next page is asked by itself. */
    shown: List<app.grappin.explorer.ExplorerResult>? = state.videos.rows?.let { app.grappin.explorer.ExplorerSorting.apply(it, state.sort, System.currentTimeMillis()) },
    autoMore: Boolean = true,
) {
    val v = state.videos
    val open = v.category
    if (open != null) {
        item(key = "video-cat-title", contentType = "title") { VideoCategoryTitle(open, actions) }
        // The order and the period (the same row as under a search of videos).
        if (state.scope == app.grappin.explorer.ExplorerScope.ONLINE && !state.searching) item(key = "video-cat-sort", contentType = "chips") { ExplorerSortRow(state, actions, withPeriod = true, albumYears = emptyList()) }
        val rows = if (v.rows == null) null else shown.orEmpty()
        when {
            v.failed -> item(key = "video-cat-failed") { DiscoverProblem(stringResource(R.string.ex_offline), actions::retryVideoCategory) }
            rows == null -> item(key = "video-cat-loading") { DiscoverSpinner() }
            rows.isEmpty() && narrows(state.sort) && v.rows.orEmpty().isNotEmpty() -> {
                periodEmptyItem(actions)
                if (v.hasMore || v.loadingMore) listFooter(true, !v.loadingMore, actions::loadMoreVideoCategory)
            }
            rows.isEmpty() -> item(key = "video-cat-none") { Text(stringResource(R.string.ex_video_cat_none), color = grappin.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp)) }
            else -> {
                resultItems(rows, state.sort.sort, java.time.LocalDate.now().year, "video-row") { r -> ResultRow(r, actions, stacked = true) }
                listFooter(v.hasMore || v.loadingMore, (v.loadFailed || !autoMore) && !v.loadingMore, actions::loadMoreVideoCategory)
            }
        }
        return
    }
    item(key = "video-cats-title", contentType = "title") { SectionTitle(stringResource(R.string.ex_video_categories), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp)) }
    items(v.categories.chunked(3), key = { row -> "vc-" + row.first().key }, contentType = { "video-tiles" }) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { c -> VideoCategoryTile(c, v.covers[c.key], { actions.openVideoCategory(c) }, { actions.videoCategoryCover(c.key) }, Modifier.weight(1f)) }
            repeat(3 - row.size) { Box(Modifier.weight(1f)) }
        }
    }
}

/** The header of a category's page: the back button, the symbol on its colours, the name. */
@Composable
private fun VideoCategoryTitle(c: VideoCategory, actions: ExplorerActions) {
    val g = grappin
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), { actions.closeVideoCategory() })
        Box(Modifier.size(36.dp).clip(CircleShape).background(gradientOf(c)), contentAlignment = Alignment.Center) {
            Icon(videoGlyph(c.glyph), null, Modifier.size(20.dp), tint = Color.White)
        }
        Text(c.label(categoryLocale()), color = g.ink, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() })
    }
}

/**
 * The "All" type with no text: two short rows, the music genres and the video categories, each with its title and a "See all ›" that switches the
 * type. The rows are lazy (a tile asks for its picture only when it is on screen) and ask nothing else.
 */
internal fun LazyListScope.allHomeItems(state: ExplorerUiState, actions: ExplorerActions) {
    val genres = ExplorerAllHome.musicRow(state.genres)
    if (genres.isNotEmpty()) {
        item(key = "all-music-title", contentType = "title") { AllSectionTitle(stringResource(R.string.ex_kind_music), stringResource(R.string.ex_all_see_music_cd)) { actions.kind(ExplorerAllHome.seeAll(ExplorerAllHome.Section.MUSIC)) } }
        item(key = "all-music-row", contentType = "tiles") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(genres, key = { it.key }) { gn -> GenreTile(gn, { actions.openGenre(gn) }, Modifier.width(ROW_TILE_WIDTH)) }
            }
        }
    }
    val categories = ExplorerAllHome.videosRow(state.videos.categories)
    if (categories.isNotEmpty()) {
        item(key = "all-videos-title", contentType = "title") { AllSectionTitle(stringResource(R.string.ex_filter_videos), stringResource(R.string.ex_all_see_videos_cd)) { actions.kind(ExplorerAllHome.seeAll(ExplorerAllHome.Section.VIDEOS)) } }
        item(key = "all-videos-row", contentType = "tiles") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(categories, key = { it.key }) { c ->
                    VideoCategoryTile(
                        c, state.videos.covers[c.key], { actions.kind(ExplorerKind.VIDEOS); actions.openVideoCategory(c) }, { actions.videoCategoryCover(c.key) }, Modifier.width(ROW_TILE_WIDTH),
                    )
                }
            }
        }
    }
}

private val ROW_TILE_WIDTH = 132.dp

@Composable
private fun AllSectionTitle(title: String, seeAllCd: String, onSeeAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(title, Modifier.weight(1f))
        SeeAll(stringResource(R.string.ex_see_all), onSeeAll, seeAllCd)
    }
}

package app.grappin.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.ui.settings.Glyph
import app.grappin.ui.settings.GlyphIcon
import kotlin.math.sqrt

/** The tile colours of one type: the background and the symbol / accent on it. */
class TypeColors(val tile: Color, val accent: Color)

@Composable
fun typeColors(t: LibraryType): TypeColors {
    val dark = grappin.dark
    return when (t) {
        LibraryType.MUSIC -> if (dark) TypeColors(Color(0xFF3A2A10), Color(0xFFFFCF85)) else TypeColors(Color(0xFFFFF1D6), Color(0xFF9A6200))
        LibraryType.VIDEOS -> if (dark) TypeColors(Color(0xFF1E2A55), Color(0xFFA9B8F2)) else TypeColors(Color(0xFFE3E8FF), Color(0xFF1D2B6B))
        LibraryType.PHOTOS -> if (dark) TypeColors(Color(0xFF12341F), Color(0xFF6FD99A)) else TypeColors(Color(0xFFE4F4EC), Color(0xFF1E6B3A))
        LibraryType.PODCASTS -> if (dark) TypeColors(Color(0xFF3A1A22), Color(0xFFFF9AA6)) else TypeColors(Color(0xFFFDECEC), Color(0xFFB3262B))
        LibraryType.BOOKS -> if (dark) TypeColors(Color(0xFF3A2416), Color(0xFFF4B88A)) else TypeColors(Color(0xFFFDE9DA), Color(0xFF9A4A1A))
        LibraryType.DOCUMENTS -> if (dark) TypeColors(Color(0xFF2A1F3A), Color(0xFFC9B9FF)) else TypeColors(Color(0xFFEEE8FA), Color(0xFF5A3FA0))
        LibraryType.ARCHIVES -> if (dark) TypeColors(Color(0xFF262A38), Color(0xFFC3C8D8)) else TypeColors(Color(0xFFE9EBF1), Color(0xFF4A5063))
        LibraryType.OTHERS -> if (dark) TypeColors(Color(0xFF1A1C24), Color(0xFF9AA0B4)) else TypeColors(Color(0xFFF0F1F5), Color(0xFF5A6072))
    }
}

fun typeLabel(t: LibraryType): Int = when (t) {
    LibraryType.MUSIC -> R.string.lib_type_music
    LibraryType.VIDEOS -> R.string.lib_type_videos
    LibraryType.PHOTOS -> R.string.lib_type_photos
    LibraryType.PODCASTS -> R.string.lib_type_podcasts
    LibraryType.BOOKS -> R.string.lib_type_books
    LibraryType.DOCUMENTS -> R.string.lib_type_documents
    LibraryType.ARCHIVES -> R.string.lib_type_archives
    LibraryType.OTHERS -> R.string.lib_type_others
}

// ------------------------------------------------------------------ covers

private val CoverPalettes = listOf(
    0xFFC96A3A to 0xFF7A3F8F, 0xFF2E7D8C to 0xFFA9B8F2, 0xFF1F5B57 to 0xFF6FD99A, 0xFFFFB547 to 0xFFC96A3A, 0xFF1D2B6B to 0xFF2E7D8C,
    0xFF7A3F8F to 0xFFFF6B7A, 0xFF2E4C8C to 0xFFC9B9CF, 0xFF4A1420 to 0xFFFF9AA6, 0xFF0B3D2E to 0xFF8CE99A, 0xFF5F3DC4 to 0xFFFFA94D,
)

/** The colours of the generated cover of [seed]: always the same pair for the same title. */
fun coverColors(seed: String): Pair<Color, Color> {
    val (a, b) = CoverPalettes[(seed.hashCode() and 0x7fffffff) % CoverPalettes.size]
    return Color(a) to Color(b)
}

/** A cover made of the title's colours (a 135° gradient with a soft dot), for what has no picture of its own. */
@Composable
fun GeneratedCover(seed: String, modifier: Modifier = Modifier, dot: Boolean = true, content: @Composable BoxScope.() -> Unit = {}) {
    val (a, b) = remember(seed) { coverColors(seed) }
    Box(
        modifier.drawBehind {
            drawRect(Brush.linearGradient(listOf(a, b), start = Offset.Zero, end = Offset(size.width, size.height)))
            if (dot) {
                val c = Offset(size.width * 0.35f, size.height * 0.60f)
                val far = maxOf(
                    sqrt(c.x * c.x + c.y * c.y), sqrt((size.width - c.x) * (size.width - c.x) + c.y * c.y),
                    sqrt(c.x * c.x + (size.height - c.y) * (size.height - c.y)), sqrt((size.width - c.x) * (size.width - c.x) + (size.height - c.y) * (size.height - c.y)),
                )
                drawCircle(Color.White.copy(alpha = 0.22f), far * 0.14f, c)
            }
        },
        content = content,
    )
}

/** Where the cover of a file comes from when it has no picture in the library itself: an EPUB's cover, a PDF's first page. Null = none. */
interface EntryCovers {
    suspend fun cover(e: LibraryEntry): Any?
}

val LocalCovers = staticCompositionLocalOf<EntryCovers?> { null }

/** The picture of [e]: its thumbnail, the photo itself, an EPUB / PDF cover when it has one, null otherwise. */
@Composable
fun rememberCover(e: LibraryEntry): Any? {
    val covers = LocalCovers.current
    var cover by remember(e.location, e.thumbnailUrl, e.sizeBytes) { mutableStateOf<Any?>(e.thumbnailUrl ?: if (e.type == LibraryType.PHOTOS) e.location else null) }
    LaunchedEffect(e.location, e.thumbnailUrl, e.sizeBytes, covers) { if (cover == null && covers != null) cover = runCatching { covers.cover(e) }.getOrNull() }
    return cover
}

/** The cover of any entry: its picture or the generated one; [content] draws on it (badges, progress). */
@Composable
fun EntryArt(e: LibraryEntry, modifier: Modifier, shape: Shape, book: Boolean = false, content: @Composable BoxScope.() -> Unit = {}) {
    val cover = rememberCover(e)
    val local = remember(e.location, e.type, e.fileName, e.mime) { e.localThumb() }
    val seed = e.title.ifBlank { e.fileName }
    GeneratedCover(seed, modifier.clip(shape)) {
        // A sound or a video: the library's picture, else the one made from the file, over a generated cover (initials / film mark).
        if (local != null) {
            CoverMark(seed, video = local.video)
            ArtImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, fallback = local)
        }
        else if (cover != null) ArtImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (book) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            // The title sits under the format badge across the whole cover, so that words fit on a line (no break inside a word);
            // the small covers of the grid use a smaller font.
            val small = maxWidth < 120.dp
            Text(
                e.title, color = Color.White.copy(alpha = 0.92f), fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                fontSize = if (small) 11.sp else 13.sp, lineHeight = if (small) 14.sp else 16.sp,
                style = androidx.compose.ui.text.TextStyle(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading),
                maxLines = 4, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = if (small) 34.dp else 38.dp),
            )
        }
        content()
    }
}

/** The small dark disc with a type symbol on the corner of a recent tile. */
@Composable
fun TypeCorner(t: LibraryType, modifier: Modifier = Modifier) {
    Box(modifier.size(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
        GlyphIcon(LibGlyphs.of(t), Color.White, 13.dp)
    }
}

/** "EPUB" / "PDF" on the corner of a book cover. */
@Composable
fun FormatBadge(text: String, modifier: Modifier = Modifier) {
    Text(
        text, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/** The thin reading / playing progress along the foot of a cover. */
@Composable
fun BoxScope.CoverProgress(fraction: Float, height: Dp = 3.dp, color: Color = Color(0xFFFFB547)) {
    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(height).background(Color.White.copy(alpha = 0.25f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(color))
    }
}

// ------------------------------------------------------------------ headers, chips

@Composable
fun RoundGlyphButton(glyph: Glyph, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 42.dp) {
    val g = grappin
    Box(modifier.heightIn(min = 48.dp).width(48.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(size).clip(CircleShape).background(g.card)
                .clickable(role = Role.Button, onClickLabel = description, onClick = onClick).semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(glyph, if (g.dark) Color(0xFFC3C8D8) else g.ink, 20.dp) }
    }
}

/**
 * The header of the Bibliothèque pages: the title (30 sp), then the round ⌕ search and ⚙ settings buttons; a back button before the
 * title on the pages opened from the Bibliothèque.
 */
@Composable
fun LibraryHeader(
    title: String, onSearch: () -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, onSecondary: (@Composable () -> Unit)? = null,
) {
    val g = grappin
    Row(modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), onBack, Modifier.padding(end = 2.dp))
        Text(
            title, color = g.ink, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        onSecondary?.invoke()
        RoundGlyphButton(LibGlyphs.Search, stringResource(R.string.lib_search_all), onSearch)
        RoundGlyphButton(LibGlyphs.Settings, stringResource(R.string.tab_settings), onSettings)
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null, size: Int = 18) {
    Row(modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, color = grappin.ink, fontSize = size.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
        if (action != null) Text(
            action, color = grappin.amber, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.heightIn(min = 32.dp).clickable(role = Role.Button, onClick = { onAction?.invoke() }).padding(start = 12.dp), maxLines = 1,
        )
    }
}

/** A row of 32 dp filter pills (the selected one light, the others on the card colour); each has a 48 dp touch target. */
@Composable
fun <T> FilterPills(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (key, label) ->
            val sel = key == selected
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Tab) { onSelect(key) }.semantics { this.selected = sel }.padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(if (sel) (if (g.dark) Color(0xFFF2F3F7) else g.ink) else g.card).padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label, color = if (sel) (if (g.dark) Color(0xFF12141F) else Color.White) else (if (g.dark) Color(0xFFC3C8D8) else g.ink),
                        fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    )
                }
            }
        }
    }
}

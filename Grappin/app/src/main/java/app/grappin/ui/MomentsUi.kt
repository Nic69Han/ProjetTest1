package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.library.LibraryEntry
import app.grappin.moments.MomentKind
import app.grappin.moments.MusicChoice
import app.grappin.moments.MusicSource
import app.grappin.moments.RenderState
import app.grappin.ui.settings.GlyphIcon

/** One suggested film, as the Home and the Moments page draw it. */
data class MomentCard(
    val id: String,
    val title: String,
    /** The date of a "year ago" moment; null for the others. */
    val subtitle: String?,
    /** The best pictures first (at most three): the cover mosaic. */
    val covers: List<LibraryEntry>,
    val seconds: Int,
    val photos: Int,
    val videos: Int,
    val kind: MomentKind,
    val music: MusicSource,
    val items: Int,
)

data class MomentsData(
    val suggestions: List<MomentCard> = emptyList(),
    /** The films already made (Download/Grappin/Moments), newest first. */
    val films: List<LibraryEntry> = emptyList(),
    val choices: List<MusicChoice> = emptyList(),
)

/** What the Moments page and the Home card do; nothing by default (the screenshot tests). */
interface MomentsActions {
    fun make(id: String) {}
    fun cancel() {}
    fun dismiss(id: String) {}
    fun watch(film: LibraryEntry) {}
    fun share(film: LibraryEntry) {}
    fun delete(film: LibraryEntry) {}
    fun setMusic(id: String, location: String?) {}
    fun open() {}
    fun back() {}
}

internal class VmMomentsActions(private val vm: MainViewModel, private val ctx: android.content.Context) : MomentsActions {
    override fun make(id: String) = vm.moments.make(id)
    override fun cancel() = vm.moments.cancel()
    override fun dismiss(id: String) = vm.moments.dismiss(id)
    override fun watch(film: LibraryEntry) = vm.openEntry(ctx, film)
    override fun share(film: LibraryEntry) = vm.moments.share(ctx, film)
    override fun delete(film: LibraryEntry) = vm.askDelete(film.location)
    override fun setMusic(id: String, location: String?) = vm.moments.setMusic(id, location)
    override fun open() = vm.open(Screen.Moments)
    override fun back() = vm.back()
}

@Composable
fun rememberMomentsActions(vm: MainViewModel): MomentsActions {
    val ctx = LocalContext.current
    return remember(vm, ctx) { VmMomentsActions(vm, ctx) }
}

/** The Moments page, from the app's state. */
@Composable
fun MomentsScreen(vm: MainViewModel) {
    val data by vm.moments.data.collectAsStateWithLifecycle()
    val render by vm.moments.render.collectAsStateWithLifecycle()
    MomentsContent(data, render, rememberMomentsActions(vm))
}

/** A suggestion or a film: what the page lists and selects. */
private sealed interface Slot {
    val key: String
    data class Suggestion(val card: MomentCard) : Slot { override val key get() = "s:" + card.id }
    data class Film(val entry: LibraryEntry) : Slot { override val key get() = "f:" + entry.location }
}

/** The page of the mockup: a big card for the selected moment, the other moments below it. */
@Composable
fun MomentsContent(data: MomentsData, render: RenderState, actions: MomentsActions, modifier: Modifier = Modifier) {
    val g = grappin
    val slots = remember(data) { data.suggestions.map { Slot.Suggestion(it) } + data.films.map { Slot.Film(it) } }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val hero = slots.firstOrNull { it.key == selected } ?: slots.firstOrNull()
    RegisterSelectable { data.films.map { it.location } }
    Column(modifier.fillMaxSize().background(g.ground).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), actions::back)
            Text(stringResource(R.string.moments_title), color = g.ink, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 8.dp).weight(1f).semantics { heading() })
            Text(stringResource(R.string.moments_subtitle), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        if (hero == null) { MomentsEmpty(Modifier.padding(horizontal = 20.dp, vertical = 24.dp)); return@Column }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
            item(key = "hero") { Hero(hero, render, actions, data.choices, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) }
            val others = slots.filter { it.key != hero.key }
            if (others.isNotEmpty()) item(key = "others") {
                LazyRow(Modifier.padding(top = 16.dp), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(others, key = { it.key }) { s -> Tile(s) { selected = s.key } }
                }
            }
        }
    }
}

@Composable
private fun MomentsEmpty(modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(g.card).padding(22.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.moments_empty_title), color = g.ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.moments_empty_text), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

private fun mosaicColors(seed: String): List<Color> = listOf(Color(0xFF1F5B57), Color(0xFFC96A3A), Color(0xFF2E7D8C), Color(0xFF7A3F8F)).let { l ->
    val i = Math.floorMod(seed.hashCode(), l.size); listOf(l[i], l[(i + 1) % l.size])
}

@Composable
private fun CaptionLine(card: MomentCard): String {
    val counts = buildList {
        if (card.photos > 0) add(pluralStringResource(R.plurals.moments_photos, card.photos, card.photos))
        if (card.videos > 0) add(pluralStringResource(R.plurals.moments_clips, card.videos, card.videos))
    }.joinToString(" · ")
    return stringResource(R.string.moments_caption, card.seconds, counts).uppercase()
}

@Composable
private fun Hero(slot: Slot, render: RenderState, actions: MomentsActions, choices: List<MusicChoice>, modifier: Modifier = Modifier) {
    val g = grappin
    val covers: List<LibraryEntry>
    val title: String
    val caption: String
    val line: String?
    when (slot) {
        is Slot.Suggestion -> { covers = slot.card.covers; title = slot.card.title; caption = CaptionLine(slot.card); line = slot.card.subtitle }
        is Slot.Film -> { covers = listOf(slot.entry); title = slot.entry.title.substringBefore(" (").ifBlank { slot.entry.title }; line = null
            caption = stringResource(R.string.moments_film_caption, (slot.entry.durationMs / 1000).toInt()).uppercase() }
    }
    val music = (slot as? Slot.Suggestion)?.card?.music
    val musicText = when (music) {
        is MusicSource.Track -> stringResource(R.string.moments_music_line, listOfNotNull(music.title, music.artist).joinToString(" · "))
        MusicSource.Calm -> stringResource(R.string.moments_music_line, stringResource(R.string.moments_music_calm))
        null -> null
    }
    var pick by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth().height(420.dp).clip(RoundedCornerShape(26.dp)).background(Brush.linearGradient(mosaicColors(title)))) {
        covers.getOrNull(0)?.let { EntryArt(it, Modifier.fillMaxSize(), RoundedCornerShape(0.dp)) }
        covers.getOrNull(1)?.let { c ->
            EntryArt(c, Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 20.dp).size(width = 140.dp, height = 170.dp).rotate(4f).shadow(10.dp, RoundedCornerShape(14.dp)), RoundedCornerShape(14.dp))
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.8f))))
        // A fine edge, so that the dark bottom of the card does not melt into the black ground.
        Box(Modifier.fillMaxSize().border(1.dp, g.fieldBorder, RoundedCornerShape(26.dp)))
        if (slot is Slot.Film) {
            val del = stringResource(R.string.moments_delete)
            Box(
                Modifier.align(Alignment.TopStart).padding(12.dp).size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f))
                    .clickable(role = Role.Button, onClickLabel = del) { actions.delete(slot.entry) }.semantics { contentDescription = del },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(LibGlyphs.Trash, Color.White, 20.dp) }
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(caption, color = Color(0xFFFFCF85), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title, color = Color(0xFFF2F3F7), fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            if (line != null) Text(line, color = Color(0xFFC3C8D8), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (musicText != null && slot is Slot.Suggestion) {
                val change = stringResource(R.string.moments_music_change)
                Text(
                    musicText, color = Color(0xFFC3C8D8), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.heightIn(min = 48.dp).wrapMusicClick(change) { pick = true },
                )
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (slot) {
                    is Slot.Film -> {
                        PrimaryPill(stringResource(R.string.moments_watch), true, Modifier.weight(1f)) { actions.watch(slot.entry) }
                        OutlinePill(stringResource(R.string.moments_share), LibGlyphs.Share) { actions.share(slot.entry) }
                    }
                    is Slot.Suggestion -> {
                        val mine = when (render) { is RenderState.Running -> render.momentId == slot.card.id; is RenderState.Queued -> render.momentId == slot.card.id; else -> false }
                        val failed = render is RenderState.Failed && render.momentId == slot.card.id
                        val busy = !mine && (render is RenderState.Running || render is RenderState.Queued)
                        if (mine) {
                            val pct = (render as? RenderState.Running)?.percent ?: 0
                            ProgressPill(if (render is RenderState.Queued) stringResource(R.string.moments_queued) else stringResource(R.string.moments_rendering, pct), pct, Modifier.weight(1f))
                            OutlinePill(stringResource(R.string.moments_cancel), null) { actions.cancel() }
                        } else {
                            PrimaryPill(stringResource(if (busy) R.string.moments_busy else if (failed) R.string.moments_retry else R.string.moments_make), !busy, Modifier.weight(1f)) { actions.make(slot.card.id) }
                            OutlinePill(stringResource(R.string.moments_later), null) { actions.dismiss(slot.card.id) }
                        }
                    }
                }
            }
        }
    }
    if (pick && slot is Slot.Suggestion) MusicDialog(slot.card, choices, onPick = { actions.setMusic(slot.card.id, it); pick = false }, onDismiss = { pick = false })
}

private fun Modifier.wrapMusicClick(label: String, onClick: () -> Unit): Modifier = clickable(role = Role.Button, onClickLabel = label, onClick = onClick)

@Composable
private fun MusicDialog(card: MomentCard, choices: List<MusicChoice>, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.moments_music_sheet)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                TextButton(onClick = { onPick(null) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.moments_music_calm), Modifier.fillMaxWidth()) }
                for (c in choices) TextButton(onClick = { onPick(c.entry.location) }, Modifier.fillMaxWidth()) {
                    Text(listOfNotNull(c.entry.title, c.entry.artist).joinToString(" · "), Modifier.fillMaxWidth(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.moments_cancel)) } },
    )
}

@Composable
private fun PrimaryPill(text: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFFFFB547).copy(alpha = if (enabled) 1f else 0.4f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color(0xFF12141F), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
}

@Composable
private fun ProgressPill(text: String, percent: Int, modifier: Modifier = Modifier) {
    Box(modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).background(Color.White.copy(alpha = 0.18f)), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.androidx_fillHeight().fillFraction(percent / 100f).background(Color(0xFFFFB547).copy(alpha = 0.55f)))
        Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.padding(horizontal = 18.dp))
    }
}

private fun Modifier.androidx_fillHeight(): Modifier = this.then(Modifier.fillMaxHeight())
private fun Modifier.fillFraction(f: Float): Modifier = this.then(Modifier.fillMaxWidth(f.coerceIn(0f, 1f)))

@Composable
private fun OutlinePill(text: String, glyph: app.grappin.ui.settings.Glyph?, onClick: () -> Unit) {
    Row(
        Modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (glyph != null) GlyphIcon(glyph, Color.White, 16.dp)
        Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

@Composable
private fun Tile(slot: Slot, onClick: () -> Unit) {
    val (cover, label) = when (slot) {
        is Slot.Suggestion -> slot.card.covers.firstOrNull() to slot.card.title
        is Slot.Film -> slot.entry to slot.entry.title.substringBefore(" (")
    }
    val desc = stringResource(R.string.moments_tile_desc, label)
    // A film made by Moments is a file: a long press ticks it. A suggestion is not a file, nothing to delete.
    val ids = remember(slot.key) { if (slot is Slot.Film) listOf(slot.entry.location) else emptyList() }
    Box(Modifier.size(width = 110.dp, height = 140.dp).clip(RoundedCornerShape(14.dp)).pickable(ids, onClick = onClick).semantics { contentDescription = desc }.selectMark(ids, RoundedCornerShape(14.dp))) {
        if (cover != null) EntryArt(cover, Modifier.fillMaxSize(), RoundedCornerShape(14.dp))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f))))
        if (slot is Slot.Film) Box(Modifier.align(Alignment.TopStart).padding(7.dp).size(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) { GlyphIcon(LibGlyphs.Play, Color.White, 12.dp) }
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
    }
}

/** The card of the Home: the latest suggestion with its cover mosaic and "Créer le film", or its progress. */
@Composable
fun MomentHomeCard(card: MomentCard, render: RenderState, actions: MomentsActions, modifier: Modifier = Modifier) {
    val g = grappin
    val mine = when (render) { is RenderState.Running -> render.momentId == card.id; is RenderState.Queued -> render.momentId == card.id; else -> false }
    val busy = !mine && (render is RenderState.Running || render is RenderState.Queued)
    val desc = stringResource(R.string.moments_home_desc, card.title)
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = stringResource(R.string.moments_title)) { actions.open() }
            .semantics(mergeDescendants = true) { contentDescription = desc }.padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 112.dp, height = 132.dp)) {
            card.covers.getOrNull(1)?.let { EntryArt(it, Modifier.align(Alignment.TopEnd).size(66.dp, 80.dp).rotate(5f), RoundedCornerShape(10.dp)) }
            card.covers.getOrNull(2)?.let { EntryArt(it, Modifier.align(Alignment.BottomEnd).size(60.dp, 60.dp).rotate(-4f), RoundedCornerShape(10.dp)) }
            EntryArt(
                card.covers.firstOrNull() ?: return@Box, Modifier.align(Alignment.CenterStart).size(78.dp, 108.dp).shadow(6.dp, RoundedCornerShape(12.dp)), RoundedCornerShape(12.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.moments_title).uppercase(), color = g.amber, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.9.sp)
            Text(card.title, color = g.ink, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.moments_home_sub, card.seconds, card.items), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Row(Modifier.padding(top = 6.dp)) {
                if (mine) {
                    val pct = (render as? RenderState.Running)?.percent ?: 0
                    Box(Modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).background(g.surface2).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        Text(if (render is RenderState.Queued) stringResource(R.string.moments_queued) else stringResource(R.string.moments_rendering, pct), color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    }
                } else PrimaryPill(stringResource(if (busy) R.string.moments_busy else R.string.moments_make), !busy, Modifier.widthIn(min = 150.dp).height(44.dp)) { actions.make(card.id) }
            }
        }
    }
}

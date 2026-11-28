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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.audiobooks.AudioHit
import app.grappin.audiobooks.AudioSubject
import app.grappin.audiobooks.AudioWork
import app.grappin.audiobooks.AudiobookFormat
import app.grappin.player.Favorites
import app.grappin.ui.settings.GlyphIcon

/** What the Explorer's audio side can do (the screen wires it to the audiobook controller; the screenshot tests leave it empty). */
@androidx.compose.runtime.Stable
interface AudioActions {
    fun mode(m: BooksMode) {}
    fun sync(query: String, language: String) {}
    fun subject(s: AudioSubject) {}
    fun retry() {}
    fun more() {}
    /** The page of a reading (its readers, its chapters). */
    fun open(work: AudioWork) {}
    /** The ▶ of a row: starts the reading, or pauses / resumes it when it is the one that plays. */
    fun toggle(hit: AudioHit) {}
    fun keep(hit: AudioHit) {}
    fun heart(hit: AudioHit) {}
    fun openBooks() {}
}

/** The audio side of the Explorer and what plays now (so a row's ▶ shows pause). */
@Immutable
class AudioUi(
    val state: AudioExplorerState = AudioExplorerState(),
    val actions: AudioActions = object : AudioActions {},
    val playingId: String? = null,
    val isPlaying: Boolean = false,
    /** The readings kept on the phone (whole): their rows show ✓. */
    val kept: Set<String> = emptySet(),
    /** The readings found offline (kept ones), for the offline page. */
    val keptBooks: List<AudioHit> = emptyList(),
)

internal val LocalAudio = compositionLocalOf { AudioUi() }

/** The two chips of the Books page: Text and Audio (with the headphones). */
internal fun LazyListScope.audioModeChips(mode: BooksMode, onMode: (BooksMode) -> Unit) {
    item(key = "audio-mode", contentType = "chips") {
        DiscoverChips(Modifier.padding(top = 0.dp)) {
            DiscoverChip(stringResource(R.string.ab_mode_text), mode == BooksMode.TEXT, { onMode(BooksMode.TEXT) })
            AudioChip(stringResource(R.string.ab_mode_audio), mode == BooksMode.AUDIO) { onMode(BooksMode.AUDIO) }
        }
    }
}

/** The Audio chip: the same chip, with a headphone symbol. */
@Composable
private fun AudioChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val g = grappin
    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Tab, onClick = onClick).semantics { this.selected = selected }, contentAlignment = Alignment.Center) {
        Row(
            Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(if (selected) g.amber else g.card).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GlyphIcon(AudioGlyphs.Headphones, if (selected) g.onAmber else g.ink, 16.dp)
            Text(label, color = if (selected) g.onAmber else g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
    }
}

/** The language chips of the audio side (the same three as the text books). */
private fun LazyListScope.audioLanguageChips(language: String, onLanguage: (String) -> Unit) {
    item(key = "audio-langs") {
        DiscoverChips(Modifier.padding(top = 0.dp)) {
            app.grappin.explorer.BookLanguages.SUPPORTED.forEach { l -> DiscoverChip(nativeLanguageName(l), l == language, { onLanguage(l) }) }
        }
    }
}

/** Everything under the mode chips when Audio is chosen (the home when no text is typed, else the results). */
internal fun LazyListScope.audioItems(ui: AudioUi, bookLanguage: String, onBookLanguage: (String) -> Unit) {
    val st = ui.state
    audioLanguageChips(bookLanguage, onBookLanguage)
    when {
        st.offline && !st.listing && st.popular == null -> item(key = "audio-offline") { AudioOffline(ui) }
        st.listing -> audioListItems(ui)
        else -> audioShelves(ui)
    }
}

private fun LazyListScope.audioShelves(ui: AudioUi) {
    val st = ui.state
    item(key = "audio-subjects-title") { SectionTitle(stringResource(R.string.ab_subjects), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp)) }
    item(key = "audio-subjects") {
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AudioSubject.entries.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { s -> SubjectTile(s, { ui.actions.subject(s) }, Modifier.weight(1f)) }
                    repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
    when {
        st.shelvesFailed -> item(key = "audio-shelves-failed") { DiscoverProblem(stringResource(R.string.ex_offline), ui.actions::retry) }
        st.popular == null -> item(key = "audio-shelves-loading") { DiscoverSpinner() }
        else -> {
            val popular = st.popular
            if (popular.isNotEmpty()) {
                item(key = "audio-popular-title") { SectionTitle(stringResource(R.string.ab_listen_now), Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp)) }
                item(key = "audio-popular") { ShelfRow(popular, ui, 116) }
            }
            val newest = st.newest.orEmpty().filter { n -> popular.none { it.id == n.id } }
            if (newest.isNotEmpty()) {
                item(key = "audio-new-title") { SectionTitle(stringResource(R.string.ab_free_keep), Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp)) }
                item(key = "audio-new") { ShelfRow(newest, ui, 84) }
            }
            item(key = "audio-note") { AudioNote() }
        }
    }
}

@Composable
private fun ShelfRow(hits: List<AudioHit>, ui: AudioUi, width: Int) {
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(hits, key = { it.id }) { h -> ShelfCard(h, ui, width) }
    }
}

/** A cover of a shelf, with the headphone badge, the title and the author · length under it. */
@Composable
private fun ShelfCard(h: AudioHit, ui: AudioUi, width: Int) {
    val g = grappin
    val cd = stringResource(R.string.ab_open_cd, h.title, h.author.orEmpty())
    Column(
        Modifier.width(width.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = cd) { ui.actions.open(AudioWork(h.id, listOf(h))) }
            .semantics(mergeDescendants = true) { contentDescription = cd },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            Cover(h.coverUrl, h.title, Modifier.size(width.dp), RoundedCornerShape(10.dp))
            HeadphoneBadge(Modifier.align(Alignment.BottomEnd).padding(4.dp))
        }
        Text(h.title.replace("-", "-​"), color = g.ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val line = listOfNotNull(h.author?.substringAfterLast(' '), AudiobookFormat.length(h.durationSec)).joinToString(" · ")
        if (line.isNotEmpty()) Text(line, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The small round headphone mark of an audiobook over its cover. */
@Composable
internal fun HeadphoneBadge(modifier: Modifier = Modifier, size: Int = 22) {
    val cd = stringResource(R.string.ab_badge_cd)
    Box(modifier.size(size.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.72f)).semantics { contentDescription = cd }, contentAlignment = Alignment.Center) {
        GlyphIcon(AudioGlyphs.Headphones, grappin.amber, (size * 0.6f).dp)
    }
}

@Composable
private fun SubjectTile(s: AudioSubject, onClick: () -> Unit, modifier: Modifier) {
    val label = stringResource(subjectLabel(s))
    val cd = stringResource(R.string.ab_subject_cd, label)
    val colors = when (s) {
        AudioSubject.NOVELS -> listOf(Color(0xFF5B2A6B), Color(0xFFB04A8F)); AudioSubject.CRIME -> listOf(Color(0xFF16223F), Color(0xFF3F4FA8))
        AudioSubject.POETRY -> listOf(Color(0xFF0F3B36), Color(0xFF2FA58F)); AudioSubject.PHILOSOPHY -> listOf(Color(0xFF4A3410), Color(0xFFC08A35))
        AudioSubject.KIDS -> listOf(Color(0xFF8B0F14), Color(0xFFD8323A))
    }
    Box(
        modifier.height(72.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(colors)).clickable(role = Role.Button, onClickLabel = cd, onClick = onClick).semantics { contentDescription = cd },
    ) {
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f))))
        Text(label, color = Color(0xFFF2F3F7), fontSize = 14.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 8.dp, bottom = 8.dp))
    }
}

internal fun subjectLabel(s: AudioSubject): Int = when (s) {
    AudioSubject.NOVELS -> R.string.ab_subject_novels; AudioSubject.CRIME -> R.string.ab_subject_crime; AudioSubject.POETRY -> R.string.ab_subject_poetry
    AudioSubject.PHILOSOPHY -> R.string.ab_subject_philosophy; AudioSubject.KIDS -> R.string.ab_subject_kids
}

@Composable
private fun AudioNote() {
    Text(
        stringResource(R.string.ab_note), color = grappin.muted, fontSize = 12.sp, lineHeight = 18.sp,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
    )
}

// ------------------------------------------------------------------------------------------------------------------------------ the list

private fun LazyListScope.audioListItems(ui: AudioUi) {
    val st = ui.state
    st.subject?.let { s -> item(key = "audio-subject-title") { SectionTitle(stringResource(subjectLabel(s)), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)) } }
    if (st.works.isNotEmpty()) {
        item(key = "audio-results-title") { SectionTitle(stringResource(R.string.ab_audiobooks), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)) }
        items(st.works, key = { it.key }, contentType = { "audio-row" }) { w -> AudioRow(w, ui) }
        item(key = "audio-footer") { AudioNote() }
        if (st.hasMore || st.loadingMore) listFooter(st.hasMore || st.loadingMore, st.failed && !st.loadingMore, ui.actions::more)
    }
    when {
        !st.started && st.loading -> item(key = "audio-loading") { DiscoverSpinner() }
        st.failed && st.works.isEmpty() -> item(key = "audio-failed") {
            if (st.offline) AudioOffline(ui) else DiscoverProblem(stringResource(R.string.ab_failed), ui.actions::retry)
        }
        st.started && st.works.isEmpty() -> item(key = "audio-none") {
            Text(stringResource(R.string.ab_none, st.query.trim().ifEmpty { stringResource(subjectLabel(st.subject ?: AudioSubject.NOVELS)) }), color = grappin.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp))
        }
    }
}

/** A reading of the list: cover (with the heart), title, "author · read by", length and where it is (☁ / ✓), the ▶ (pause when it plays) and "Keep". */
@Composable
internal fun AudioRow(work: AudioWork, ui: AudioUi) {
    val g = grappin
    val h = work.best
    val kept = h.id in ui.kept
    val playing = ui.playingId == h.id && ui.isPlaying
    val open = stringResource(R.string.ab_open_cd, h.title, h.author.orEmpty())
    val by = h.narrator?.let { stringResource(R.string.ab_read_by, it) }
    val line2 = listOfNotNull(h.author, by).joinToString(" · ")
    val versions = work.versions.size
    Row(
        Modifier.fillMaxWidth().heightIn(min = 80.dp).clickable(role = Role.Button, onClickLabel = open) { ui.actions.open(work) }.padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box {
            Cover(h.coverUrl, h.title, Modifier.size(64.dp), RoundedCornerShape(10.dp))
            LocalHeart(h, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-10).dp))
        }
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(h.title, color = if (playing) g.amber else g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (line2.isNotEmpty()) Text(line2, color = if (g.dark) Color(0xFFC3C8D8) else g.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Wraps instead of cutting: "Sur votre téléphone" and "2 versions" do not fit on one line in every language.
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AudiobookFormat.length(h.durationSec)?.let { Text(it, color = g.muted, fontSize = 12.sp, maxLines = 1, modifier = Modifier.align(Alignment.CenterVertically)) }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.CenterVertically)) {
                    SourceMark(kept, size = 12.sp)
                    Text(stringResource(if (kept) R.string.ab_on_phone else R.string.ab_streaming), color = if (kept) SourceColors.Local else SourceColors.Stream, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                if (versions > 1) Text(pluralStringResource(R.plurals.ab_versions, versions, versions), color = g.muted, fontSize = 12.sp, maxLines = 1, modifier = Modifier.align(Alignment.CenterVertically))
            }
        }
        RoundAction(
            if (playing) AudioGlyphs.Pause else LibGlyphs.Play, stringResource(if (playing) R.string.ab_pause_cd else R.string.ab_play_cd, h.title), playing,
        ) { ui.actions.toggle(h) }
        if (kept) { val cd = stringResource(R.string.ab_kept_on_phone); Box(Modifier.size(48.dp).semantics { contentDescription = cd }, contentAlignment = Alignment.Center) { GlyphIcon(LibGlyphs.Check, SourceColors.Local, 18.dp) } }
        else RoundAction(LibGlyphs.Download, stringResource(R.string.ab_keep_cd, h.title), false) { ui.actions.keep(h) }
    }
}

@Composable
private fun LocalHeart(h: AudioHit, modifier: Modifier) {
    val ui = LocalAudio.current
    val keys = LocalFavoriteKeys.current
    val on = Favorites.isFavorite(keys, Favorites.streamKey(h.detailsUrl))
    HeartButton(on, { ui.actions.heart(h) }, modifier, title = h.title, onScrim = true)
}

/** A round 40 dp button of a row (amber when it is the one that plays). */
@Composable
internal fun RoundAction(glyph: app.grappin.ui.settings.Glyph, description: String, active: Boolean, onClick: () -> Unit) {
    val g = grappin
    Box(Modifier.size(48.dp).semantics { contentDescription = description }.clip(CircleShape).clickable(role = Role.Button, onClickLabel = description, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(if (active) g.amber else g.card), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, if (active) g.onAmber else g.ink, 18.dp)
        }
    }
}

/** The offline page (B8xAudOffline): said simply, with what was kept. */
@Composable
internal fun AudioOffline(ui: AudioUi) {
    val g = grappin
    // The rows of what was kept bring their own side padding: the column only pads the card and the title.
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(g.card).padding(vertical = 22.dp, horizontal = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(g.surface2), contentAlignment = Alignment.Center) { GlyphIcon(AudioGlyphs.Offline, g.ink, 30.dp) }
            Text(stringResource(R.string.ab_offline_title), color = g.ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 12.dp))
            Text(stringResource(R.string.ab_offline_text), color = g.muted, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
            // One above the other: "Ouvrir les Livres" does not fit half the card in every language.
            Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DiscoverButton(stringResource(R.string.ab_try_again), LibGlyphs.Retry, primary = true, onClick = ui.actions::retry, modifier = Modifier.fillMaxWidth())
                DiscoverButton(stringResource(R.string.ab_open_books), LibGlyphs.Book, primary = false, onClick = ui.actions::openBooks, modifier = Modifier.fillMaxWidth())
            }
        }
        if (ui.keptBooks.isNotEmpty()) {
            SectionTitle(stringResource(R.string.ab_kept_on_phone), Modifier.padding(top = 8.dp).padding(horizontal = 20.dp))
            ui.keptBooks.forEach { h -> AudioRow(AudioWork(h.id, listOf(h)), ui) }
        }
    }
}

/** The "Audiobooks" entry of the text books' home: one tap switches the page to the free readings. */
@Composable
internal fun AudiobooksEntry() {
    val g = grappin
    val ui = LocalAudio.current
    val label = stringResource(R.string.ab_tile)
    val cd = stringResource(R.string.ab_tile_cd)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).heightIn(min = 72.dp).clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF5B2A6B), Color(0xFFB04A8F)))).clickable(role = Role.Button, onClickLabel = cd) { ui.actions.mode(BooksMode.AUDIO) }
            .padding(horizontal = 16.dp).semantics { contentDescription = cd },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlyphIcon(AudioGlyphs.Headphones, g.amber, 26.dp)
        Column(Modifier.weight(1f)) {
            Text(label, color = Color(0xFFF2F3F7), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Text(stringResource(R.string.ab_tile_sub), color = Color(0xFFE6D5F0), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        GlyphIcon(app.grappin.ui.settings.Glyphs.Chevron, Color(0xFFF2F3F7), 16.dp)
    }
}

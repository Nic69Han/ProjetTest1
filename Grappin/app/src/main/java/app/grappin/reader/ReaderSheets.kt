@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.data.BookmarkEntity
import org.readium.r2.shared.publication.Locator

@Composable
private fun Sheet(pal: ReaderPalette, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), containerColor = pal.sheet, contentColor = pal.text,
    ) { content() }
}

@Composable
private fun Label(text: String, pal: ReaderPalette) =
    Text(text, color = pal.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))

@Composable
private fun Chip(label: String, selected: Boolean, pal: ReaderPalette, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp))
            .background(if (selected) pal.amber else pal.card)
            .clickable(role = Role.RadioButton, onClick = onClick).semantics { this.selected = selected }.padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) pal.onAmber else pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun themeLabel(t: ReaderTheme) = stringResource(when (t) {
    ReaderTheme.PAPER -> R.string.reader_theme_paper; ReaderTheme.LIGHT -> R.string.reader_theme_light
    ReaderTheme.SEPIA -> R.string.reader_theme_sepia; ReaderTheme.NIGHT -> R.string.reader_theme_night
})

/** The "Aa" sheet: size, font, theme, line spacing, margins, pages or scroll, volume keys. Each change applies at once. */
@Composable
internal fun TextSettingsSheet(pal: ReaderPalette, s: ReaderSettings, onChange: ((ReaderSettings) -> ReaderSettings) -> Unit, onDismiss: () -> Unit) {
    Sheet(pal, onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text(stringResource(R.string.reader_text_settings), color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)

            Label(stringResource(R.string.reader_theme), pal)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ReaderTheme.entries.forEach { t ->
                    val name = themeLabel(t)
                    Column(
                        Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.RadioButton, onClickLabel = name) { onChange { it.copy(theme = t) } }
                            .semantics { selected = t == s.theme }.padding(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(52.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(t.bg))
                                .border(if (t == s.theme) 3.dp else 1.dp, if (t == s.theme) pal.amber else pal.muted.copy(alpha = 0.5f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { Text("Aa", color = androidx.compose.ui.graphics.Color(t.text), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                        Text(name, color = pal.text, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }

            val sizeLabel = stringResource(R.string.reader_font_size)
            val lineLabel = stringResource(R.string.reader_line_spacing)
            val marginsLabel = stringResource(R.string.reader_margins)
            Label(sizeLabel, pal)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val smaller = stringResource(R.string.reader_font_smaller)
                TextButton(onClick = { onChange { it.copy(fontSizePct = it.fontSizePct - ReaderSettings.SIZE_STEP) } }, modifier = Modifier.semantics { contentDescription = smaller }) {
                    Text("A", color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                CommitSlider(
                    value = s.fontSizePct.toFloat(), onCommit = { v -> onChange { it.copy(fontSizePct = v.toInt()) } },
                    valueRange = ReaderSettings.MIN_SIZE.toFloat()..ReaderSettings.MAX_SIZE.toFloat(), colors = sliderColors(pal),
                    modifier = Modifier.weight(1f).semantics { contentDescription = sizeLabel },
                )
                val larger = stringResource(R.string.reader_font_larger)
                TextButton(onClick = { onChange { it.copy(fontSizePct = it.fontSizePct + ReaderSettings.SIZE_STEP) } }, modifier = Modifier.semantics { contentDescription = larger }) {
                    Text("A", color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                Text(stringResource(R.string.reader_percent, s.fontSizePct), color = pal.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }

            Label(stringResource(R.string.reader_font), pal)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ReaderFont.ORIGINAL to R.string.reader_font_original, ReaderFont.SERIF to R.string.reader_font_serif,
                    ReaderFont.SANS to R.string.reader_font_sans, ReaderFont.DYSLEXIC to R.string.reader_font_dyslexic,
                ).forEach { (f, label) -> Chip(stringResource(label), s.font == f, pal) { onChange { it.copy(font = f) } } }
            }

            Label(stringResource(R.string.reader_line_spacing), pal)
            CommitSlider(
                value = s.lineSpacing.toFloat(), onCommit = { v -> onChange { it.copy(lineSpacing = v.toDouble()) } },
                valueRange = ReaderSettings.MIN_LINE.toFloat()..ReaderSettings.MAX_LINE.toFloat(), colors = sliderColors(pal),
                modifier = Modifier.semantics { contentDescription = lineLabel },
            )
            Label(marginsLabel, pal)
            CommitSlider(
                value = s.margins.toFloat(), onCommit = { v -> onChange { it.copy(margins = v.toDouble()) } },
                valueRange = ReaderSettings.MIN_MARGINS.toFloat()..ReaderSettings.MAX_MARGINS.toFloat(), colors = sliderColors(pal),
                modifier = Modifier.semantics { contentDescription = marginsLabel },
            )

            Label(stringResource(R.string.reader_layout), pal)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(stringResource(R.string.reader_layout_pages), !s.scroll, pal) { onChange { it.copy(scroll = false) } }
                Chip(stringResource(R.string.reader_layout_scroll), s.scroll, pal) { onChange { it.copy(scroll = true) } }
            }

            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.reader_volume_keys), color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.reader_volume_keys_hint), color = pal.muted, fontSize = 12.sp)
                }
                Switch(
                    checked = s.volumeKeysTurnPages, onCheckedChange = { v -> onChange { it.copy(volumeKeysTurnPages = v) } },
                    colors = SwitchDefaults.colors(checkedTrackColor = pal.amber, checkedThumbColor = pal.onAmber),
                )
            }
        }
    }
}

/** A slider that moves freely while dragged and applies the setting once, when the finger lifts (the book is laid out again only then). */
@Composable
private fun CommitSlider(value: Float, onCommit: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float>, colors: androidx.compose.material3.SliderColors, modifier: Modifier) {
    var drag by remember { mutableStateOf<Float?>(null) }
    Slider(
        value = drag ?: value, onValueChange = { drag = it },
        onValueChangeFinished = { drag?.let(onCommit); drag = null },
        valueRange = valueRange, colors = colors, modifier = modifier,
    )
}

@Composable
private fun sliderColors(pal: ReaderPalette) = SliderDefaults.colors(thumbColor = pal.amber, activeTrackColor = pal.amber, inactiveTrackColor = pal.track)

/** Table of contents and bookmarks, in two tabs. */
@Composable
internal fun ContentsSheet(
    pal: ReaderPalette, toc: List<TocLine>, bookmarks: List<BookmarkEntity>, currentChapter: String?,
    onToc: (TocLine) -> Unit, onBookmark: (BookmarkEntity) -> Unit, onDeleteBookmark: (BookmarkEntity) -> Unit, onAddBookmark: () -> Unit, onDismiss: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) }
    Sheet(pal, onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(stringResource(R.string.reader_tab_contents), tab == 0, pal) { tab = 0 }
                Chip(stringResource(R.string.reader_tab_bookmarks), tab == 1, pal) { tab = 1 }
            }
            if (tab == 0) {
                if (toc.isEmpty()) Text(stringResource(R.string.reader_no_toc), color = pal.muted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 24.dp))
                else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(top = 8.dp)) {
                    items(toc) { line ->
                        val here = line.title == currentChapter
                        Text(
                            line.title, color = if (here) pal.amber.takeIf { pal.theme.isDark } ?: pal.text else pal.text, fontSize = 15.sp,
                            fontWeight = if (here) FontWeight.ExtraBold else FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onToc(line) }
                                .padding(start = (line.depth * 16).dp, top = 12.dp, bottom = 12.dp),
                        )
                    }
                }
            } else {
                TextButton(onClick = onAddBookmark, modifier = Modifier.padding(top = 4.dp)) {
                    Text(stringResource(R.string.reader_bookmark_add), color = pal.text, fontWeight = FontWeight.Bold)
                }
                if (bookmarks.isEmpty()) Text(stringResource(R.string.reader_no_bookmarks), color = pal.muted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 16.dp))
                else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                    items(bookmarks, key = { it.id }) { b ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable(role = Role.Button) { onBookmark(b) }.padding(vertical = 8.dp)) {
                                Text(b.label, color = pal.text, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(stringResource(R.string.reader_percent, ReadingEstimate.percent(b.progress)), color = pal.muted, fontSize = 12.sp)
                            }
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.reader_bookmark_delete)) { onDeleteBookmark(b) },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Delete, stringResource(R.string.reader_bookmark_delete), Modifier.size(22.dp), tint = pal.muted) }
                        }
                    }
                }
            }
        }
    }
}

/** Search in the book: a field, then the matches with the words around them. A tap goes to the match. */
@Composable
internal fun SearchPanel(
    pal: ReaderPalette, state: SearchState, topInset: androidx.compose.ui.unit.Dp,
    onQuery: (String) -> Unit, onClose: () -> Unit, onPick: (Locator) -> Unit,
) {
    var text by remember { mutableStateOf(state.query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxSize().background(pal.bg).padding(top = topInset)) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.reader_search_close), onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reader_search_close), Modifier.size(22.dp), tint = pal.text)
            }
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(pal.card).padding(horizontal = 12.dp, vertical = 12.dp)) {
                if (text.isEmpty()) Text(stringResource(R.string.reader_search_hint), color = pal.muted, fontSize = 15.sp)
                BasicTextField(
                    value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    textStyle = TextStyle(color = pal.text, fontSize = 15.sp), cursorBrush = SolidColor(pal.amber),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onQuery(text) }),
                )
            }
            if (text.isNotEmpty()) Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.reader_search_clear)) { text = ""; onQuery("") }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, stringResource(R.string.reader_search_clear), Modifier.size(20.dp), tint = pal.muted)
            }
        }
        when {
            state.failed -> Text(stringResource(R.string.reader_search_failed), color = pal.muted, fontSize = 14.sp, modifier = Modifier.padding(20.dp))
            state.running && state.results.isEmpty() -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = pal.amber) }
            state.query.isNotEmpty() && !state.running && state.results.isEmpty() -> Text(stringResource(R.string.reader_search_none, state.query), color = pal.muted, fontSize = 14.sp, modifier = Modifier.padding(20.dp))
            else -> LazyColumn(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)) {
                items(state.results) { l ->
                    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(l) }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        l.title?.takeIf { it.isNotBlank() }?.let { Text(it, color = pal.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Text(
                            buildAnnotatedString {
                                append(l.text.before.orEmpty().takeLast(60))
                                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, background = pal.amber.copy(alpha = 0.35f))) { append(l.text.highlight.orEmpty()) }
                                append(l.text.after.orEmpty().take(60))
                            },
                            color = pal.text, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (state.truncated) item { Text(stringResource(R.string.reader_search_truncated, ReaderViewModel.MAX_RESULTS), color = pal.muted, fontSize = 12.sp, modifier = Modifier.padding(20.dp)) }
            }
        }
    }
}

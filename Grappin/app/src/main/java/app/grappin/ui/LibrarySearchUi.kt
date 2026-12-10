package app.grappin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.library.LibrarySearch
import app.grappin.ui.settings.GlyphIcon

/** The search over every file of the library (music, videos, photos, books, documents...); [initialQuery]: the Explorer's text ("see all"). */
@Composable
fun LibrarySearchScreen(vm: MainViewModel, initialQuery: String = "") {
    val g = grappin
    val entries by vm.index.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    val results = remember(entries, query) { LibrarySearch.filter(entries, query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BackHandler { vm.back() }
    Column(Modifier.fillMaxSize().background(g.ground).statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), { vm.back() })
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.card).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlyphIcon(LibGlyphs.Search, g.muted, 18.dp)
                val hint = stringResource(R.string.lib_search_hint)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    BasicTextField(
                        query, { query = it }, singleLine = true, textStyle = TextStyle(fontFamily = Figtree, fontSize = 16.sp, color = g.ink), cursorBrush = SolidColor(g.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint },
                        decorationBox = { inner -> if (query.isEmpty()) Text(hint, color = g.muted, fontSize = 16.sp, maxLines = 1); inner() },
                    )
                }
                val clearLabel = stringResource(R.string.st_search_clear)
                if (query.isNotEmpty()) Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = clearLabel) { query = "" }.semantics { contentDescription = clearLabel },
                    contentAlignment = Alignment.Center,
                ) { GlyphIcon(LibGlyphs.Close, g.muted, 14.dp) }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (query.isNotBlank() && results.isEmpty()) item(key = "none") {
                Text(stringResource(R.string.lib_no_match, query.trim()), color = g.muted, fontSize = 14.sp, modifier = Modifier.padding(20.dp))
            }
            items(results, key = { it.location }) { e ->
                val c = typeColors(e.type)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClickLabel = stringResource(R.string.action_open)) { vm.openEntryIn(ctx, e, results, query.trim()) }
                        .semantics(mergeDescendants = true) { contentDescription = e.title }.padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    EntryArt(e, Modifier.size(48.dp), RoundedCornerShape(12.dp), book = false)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(e.title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            stringResource(typeLabel(e.type)) + (e.artist ?: e.folder.ifBlank { null }).let { if (it == null) "" else " · $it" }, color = c.accent, fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

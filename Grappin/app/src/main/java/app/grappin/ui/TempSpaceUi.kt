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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import app.grappin.tempspace.TempBook
import app.grappin.ui.settings.GlyphIcon

@androidx.compose.runtime.Stable
interface TempSpaceActions {
    fun back() {}
    fun keepBook(key: String) {}
    fun deleteBook(key: String) {}
    fun keepAudio(id: String) {}
    fun deleteAudio(id: String) {}
    fun clear() {}
    fun openSettings() {}
}

/** The temporary space (B8xTempSpace): what was opened without downloading, to keep or delete; "Nothing you kept is ever removed". */
@Composable
fun TempSpaceScreen(vm: MainViewModel) {
    val ui by vm.tempSpace.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.tempSpace.refresh() }
    TempSpaceContent(
        ui,
        object : TempSpaceActions {
            override fun back() = vm.back()
            override fun keepBook(key: String) = vm.tempSpace.keepKey(key)
            override fun deleteBook(key: String) = vm.tempSpace.delete(key)
            override fun keepAudio(id: String) = vm.tempSpace.keepAudio(id)
            override fun deleteAudio(id: String) = vm.tempSpace.deleteAudio(id)
            override fun clear() = vm.tempSpace.clear()
            override fun openSettings() { vm.back(); vm.open(Screen.Settings) }
        },
    )
}

@Composable
fun TempSpaceContent(ui: TempSpaceUi, actions: TempSpaceActions) {
    val g = grappin
    BackHandler(onBack = actions::back)
    val count = ui.books.size + ui.audio.size
    LazyColumn(Modifier.fillMaxSize().background(g.ground).statusBarsPadding(), contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "head") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), actions::back)
                Text(stringResource(R.string.tmp_title), color = g.ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f).semantics { heading() })
            }
        }
        ui.keptTitle?.let { t ->
            item(key = "kept") {
                Row(
                    Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(g.successSoft).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlyphIcon(LibGlyphs.Check, SourceColors.Local, 18.dp)
                    Text(stringResource(R.string.tmp_kept, t), color = g.onSuccessSoft, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        item(key = "usage") {
            val used = app.grappin.util.Format.size(ui.usedBytes)
            val limit = app.grappin.util.Format.size(ui.limitBytes)
            val frac = if (ui.limitBytes <= 0) 0f else (ui.usedBytes.toFloat() / ui.limitBytes).coerceIn(0f, 1f)
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(g.card).padding(14.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.tmp_copies), color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.tmp_of, used, limit), color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                }
                Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(g.divider)) {
                    Box(Modifier.fillMaxWidth(frac).height(8.dp).background(if (frac > 0.95f) g.amber else SourceColors.Stream))
                }
                if (ui.removedNow > 0) Text(
                    pluralStringResource(R.plurals.tmp_removed, ui.removedNow, ui.removedNow), color = if (g.dark) Color(0xFFC3C8D8) else g.ink, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 10.dp),
                )
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.tmp_limit_note), color = g.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text(
                        stringResource(R.string.tmp_change), color = g.amber, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = actions::openSettings).padding(start = 8.dp).wrapMiddle(),
                    )
                }
            }
        }
        if (count == 0) item(key = "empty") { Text(stringResource(R.string.tmp_empty), color = g.muted, fontSize = 14.sp, modifier = Modifier.padding(20.dp)) }
        else {
            item(key = "section") { SectionTitle(stringResource(R.string.tmp_section, count), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp)) }
            items(ui.books, key = { "b" + it.key }) { b -> TempBookRow(b, actions) }
            items(ui.audio, key = { "a" + it.id }) { a -> TempAudioRow(a, actions) }
            item(key = "clear") {
                Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    DiscoverButton(stringResource(R.string.tmp_clear), LibGlyphs.Trash, primary = false, onClick = actions::clear)
                }
            }
        }
        item(key = "never") { Text(stringResource(R.string.tmp_never_removed), color = g.muted, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }
    }
}

private fun Modifier.wrapMiddle(): Modifier = this.then(Modifier.padding(top = 12.dp))

@Composable
private fun TempBookRow(b: TempBook, actions: TempSpaceActions) {
    val g = grappin
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Cover(b.coverUrl, b.title, Modifier.size(width = 44.dp, height = 60.dp), RoundedCornerShape(6.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(b.title, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                SourceMark(false, size = 12.sp)
                Text(app.grappin.library.FileClassifier.formatLabel(b.fileName) + " · " + app.grappin.util.Format.size(b.sizeBytes), color = g.muted, fontSize = 12.sp, maxLines = 1)
            }
        }
        SmallPill(stringResource(R.string.tmp_keep), stringResource(R.string.tmp_keep_title_cd, b.title), LibGlyphs.Download) { actions.keepBook(b.key) }
        RoundAction(LibGlyphs.Trash, stringResource(R.string.tmp_delete_cd, b.title), false) { actions.deleteBook(b.key) }
    }
}

@Composable
private fun TempAudioRow(a: TempAudio, actions: TempSpaceActions) {
    val g = grappin
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box {
            Cover(a.cover, a.title, Modifier.size(44.dp), RoundedCornerShape(8.dp))
            HeadphoneBadge(Modifier.align(Alignment.BottomEnd).padding(2.dp), 16)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(a.title, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                SourceMark(false, size = 12.sp)
                Text(stringResource(R.string.tmp_audio_kind) + " · " + app.grappin.util.Format.size(a.bytes), color = g.muted, fontSize = 12.sp, maxLines = 1)
            }
        }
        SmallPill(stringResource(R.string.tmp_keep), stringResource(R.string.tmp_keep_title_cd, a.title), LibGlyphs.Download) { actions.keepAudio(a.id) }
        RoundAction(LibGlyphs.Trash, stringResource(R.string.tmp_delete_cd, a.title), false) { actions.deleteAudio(a.id) }
    }
}

@Composable
private fun SmallPill(label: String, description: String, glyph: app.grappin.ui.settings.Glyph, onClick: () -> Unit) {
    val g = grappin
    Row(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClickLabel = description, onClick = onClick).semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(g.card).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            GlyphIcon(glyph, g.ink, 14.dp)
            Text(label, color = g.ink, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
    }
}

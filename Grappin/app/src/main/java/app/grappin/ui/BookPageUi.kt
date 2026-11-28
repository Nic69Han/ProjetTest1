package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.audiobooks.AudioWork
import app.grappin.audiobooks.AudiobookFormat
import app.grappin.discover.BookPhase
import app.grappin.discover.FreeBookState
import app.grappin.explorer.ExplorerResult
import app.grappin.tempspace.TempBook
import app.grappin.tempspace.TempCachePolicy
import app.grappin.ui.settings.GlyphIcon

/** What the buttons of a text book's page do. */
@androidx.compose.runtime.Stable
interface BookPageActions {
    fun back() {}
    fun read() {}
    fun keep() {}
    fun listen(work: AudioWork) {}
    fun openTempSpace() {}
}

/**
 * The page of a text book of the Explorer (B8xBookRead): "☁ Read" opens it at once from a temporary copy, "Keep" puts it in Books. Nothing is kept by
 * itself, at no reading percentage. When the same book exists as a free reading, "Also as an audiobook" says so.
 */
@Composable
fun BookPageScreen(vm: MainViewModel, r: ExplorerResult) {
    val ctx = LocalContext.current
    val rows by vm.downloads.collectAsStateWithLifecycle()
    val live by vm.discoverProgress.collectAsStateWithLifecycle()
    val temp by vm.tempSpace.state.collectAsStateWithLifecycle()
    val busy by vm.tempSpace.busy.collectAsStateWithLifecycle()
    val language = r.book?.language ?: "en"
    LaunchedEffect(Unit) { vm.tempSpace.refresh() }
    val state = vm.explorerBookState(r, rows, live)
    val also by produceState<AudioWork?>(null, r.book?.ref) { value = vm.audiobooks.readingsOf(r.title, r.book?.authors?.firstOrNull(), language) }
    val copy = temp.books.firstOrNull { it.ref == r.book?.ref }
    BookPageContent(
        r, state, reading = r.book?.ref in busy, copy = copy, also = also, usedBytes = temp.usedBytes, limitBytes = temp.limitBytes,
        actions = object : BookPageActions {
            override fun back() = vm.back()
            override fun read() = vm.tempSpace.read(ctx, r)
            override fun keep() = vm.tempSpace.keep(ctx, r)
            override fun listen(work: AudioWork) { vm.audiobooks.remember(work); vm.audiobooks.openPage(work.best.id, work.best); vm.open(Screen.Audiobook(work.best.id)) }
            override fun openTempSpace() = vm.open(Screen.TempSpace)
        },
    )
}

@Composable
fun BookPageContent(
    r: ExplorerResult, state: FreeBookState, reading: Boolean, copy: TempBook?, also: AudioWork?, usedBytes: Long, limitBytes: Long, actions: BookPageActions,
) {
    val g = grappin
    val authors = r.book?.authors.orEmpty().joinToString(", ").ifEmpty { r.subtitle.orEmpty() }
    val onPhone = state is FreeBookState.Ready
    val downloading = state is FreeBookState.Downloading
    Box(Modifier.fillMaxSize().background(g.ground)) {
        Box(Modifier.fillMaxWidth().height(300.dp)) {
            Cover(r.coverUrl, r.title, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.55f), 1f to g.ground)))
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = LocalBottomBarInset.current + 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp)) { RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), actions::back) }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Cover(r.coverUrl, r.title, Modifier.size(width = 120.dp, height = 176.dp), RoundedCornerShape(8.dp))
                Column(Modifier.weight(1f).padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(r.title, color = g.ink, fontSize = 24.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (authors.isNotEmpty()) Text(authors, color = if (g.dark) Color(0xFFC3C8D8) else g.ink, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val meta = listOfNotNull("EPUB", r.book?.pages?.let { pluralStringResource(R.plurals.ex_n_pages, it, it) }).joinToString(" · ")
                    Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SourceMark(onPhone, size = 12.sp)
                        Text(
                            when {
                                onPhone -> stringResource(R.string.ab_on_phone)
                                copy != null -> stringResource(R.string.tmp_copy_ready)
                                else -> stringResource(R.string.tmp_not_on_phone)
                            },
                            color = if (onPhone) SourceColors.Local else SourceColors.Stream, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.weight(1f).heightIn(min = 50.dp).clip50().background(g.amber).clickable(enabled = !reading, role = Role.Button, onClickLabel = stringResource(R.string.tmp_read_cd, r.title), onClick = actions::read),
                    contentAlignment = Alignment.Center,
                ) {
                    if (reading) androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), color = g.onAmber, strokeWidth = 2.5.dp)
                    else Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("☁", color = g.onAmber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                        Text(stringResource(R.string.tmp_read), color = g.onAmber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    }
                }
                Box(
                    Modifier.weight(1f).heightIn(min = 50.dp).clip50().background(g.card).clickable(enabled = !downloading, role = Role.Button, onClickLabel = stringResource(R.string.tmp_keep_cd), onClick = actions::keep),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlyphIcon(LibGlyphs.Download, g.ink, 18.dp)
                        Text(if (downloading) bookLabel(state) else stringResource(R.string.tmp_keep), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Text(
                stringResource(R.string.tmp_note), color = if (g.dark) Color(0xFFC3C8D8) else g.ink, fontSize = 13.sp, lineHeight = 19.sp,
                modifier = Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(g.card).padding(horizontal = 14.dp, vertical = 12.dp),
            )
            if (also != null) {
                val cd = stringResource(R.string.tmp_also_audio_cd)
                Row(
                    Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = cd) { actions.listen(also) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlyphIcon(AudioGlyphs.Headphones, g.amber, 22.dp)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.tmp_also_audio), color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                        val sub = listOfNotNull(AudiobookFormat.length(also.best.durationSec), also.versions.size.takeIf { it > 1 }?.let { pluralStringResource(R.plurals.ab_versions, it, it) }).joinToString(" · ")
                        if (sub.isNotEmpty()) Text(sub, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(stringResource(R.string.tmp_listen), color = g.amber, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            if (limitBytes > 0) TempBar(usedBytes, limitBytes, Modifier.padding(top = 10.dp), actions::openTempSpace)
        }
    }
}

private fun Modifier.clip50(): Modifier = this.then(Modifier.clip(RoundedCornerShape(25.dp)))

/** "Temporary space · 1.4 of 2 GB" with its bar: a tap opens the temporary space. */
@Composable
internal fun TempBar(usedBytes: Long, limitBytes: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val g = grappin
    val used = app.grappin.util.Format.size(usedBytes)
    val limit = app.grappin.util.Format.size(limitBytes)
    val cd = stringResource(R.string.tmp_space_cd, used, limit)
    val fraction = if (limitBytes <= 0) 0f else (usedBytes.toFloat() / limitBytes).coerceIn(0f, 1f)
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = cd, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics { contentDescription = cd },
    ) {
        Text(stringResource(R.string.tmp_space, used, limit), color = g.muted, fontSize = 12.sp, maxLines = 1)
        Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(g.divider)) {
            Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(if (fraction > 0.95f) g.amber else SourceColors.Stream))
        }
    }
}

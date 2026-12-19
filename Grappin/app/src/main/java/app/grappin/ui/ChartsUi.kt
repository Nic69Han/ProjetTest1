package app.grappin.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.discover.Chart
import app.grappin.discover.ChartKey
import app.grappin.discover.ChartMarks
import app.grappin.discover.ChartPlaying
import app.grappin.discover.ChartRows
import app.grappin.discover.ChartRegion
import app.grappin.discover.ChartSource
import app.grappin.discover.ChartWork
import app.grappin.streaming.StreamTrack
import app.grappin.ui.settings.GlyphIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** What the chart under the cards shows. */
sealed interface ChartLoad {
    data object Loading : ChartLoad
    data object Failed : ChartLoad
    /** [offline]: the network failed, this is the copy kept on the phone. */
    data class Ready(val chart: Chart, val offline: Boolean) : ChartLoad
}

data class ChartsState(
    val regions: List<ChartRegion>,
    val region: ChartRegion,
    val source: ChartSource,
    val load: ChartLoad,
    /** True for a title that is already among the music of the phone. */
    val onPhone: (StreamTrack) -> Boolean = { false },
    val work: ChartWork? = null,
    /** The row waiting for its title to be found (tapped), the titles being kept or queued. */
    val rows: ChartRows = ChartRows(),
    /** The title of a chart that plays right now. */
    val playing: ChartPlaying? = null,
)

interface ChartsActions {
    fun back() {}
    fun region(r: ChartRegion) {}
    fun source(s: ChartSource) {}
    fun retry() {}
    fun playAll() {}
    fun playFrom(index: Int) {}
    fun keepAll() {}
    /** The download button of one row. */
    fun keepOne(index: Int) {}
    fun cancelWork() {}
}

/** What the page does to the player and the download queue (the controller, or a fake in tests). */
interface ChartsSink {
    fun play(chart: Chart, start: Int, fromRow: Boolean)
    fun keepAll(chart: Chart)
    fun keepOne(chart: Chart, index: Int)
    fun cancel()
}

/**
 * The actions of the charts page. [shown] is read at the moment of each tap: it is the chart that is on screen NOW (null while another chart is
 * loading), never the one that was there when the actions were made, so a tap after a change of country or of service acts on the right chart.
 */
class ChartsPageActions(
    private val shown: () -> Chart?,
    private val sink: ChartsSink,
    private val onBack: () -> Unit = {},
    private val onRegion: (ChartRegion) -> Unit = {},
    private val onSource: (ChartSource) -> Unit = {},
    private val onRetry: () -> Unit = {},
) : ChartsActions {
    override fun back() = onBack()
    override fun region(r: ChartRegion) = onRegion(r)
    override fun source(s: ChartSource) = onSource(s)
    override fun retry() = onRetry()
    override fun playAll() { shown()?.let { sink.play(it, 0, false) } }
    override fun playFrom(index: Int) { shown()?.let { sink.play(it, index, true) } }
    override fun keepAll() { shown()?.let(sink::keepAll) }
    override fun keepOne(index: Int) { shown()?.let { sink.keepOne(it, index) } }
    override fun cancelWork() = sink.cancel()
}

private val sourceColors = mapOf(
    ChartSource.SPOTIFY to listOf(Color(0xFF8B0F14), Color(0xFFD8323A), Color(0xFF1A1A1A)),
    ChartSource.DEEZER to listOf(Color(0xFFC9D6DC), Color(0xFF8FA3AC), Color(0xFF1B2A30)),
    ChartSource.APPLE to listOf(Color(0xFF0F4A44), Color(0xFF2FA58F), Color(0xFF3B3A28)),
)

/** The charts page, from the app's state. */
@Composable
fun ChartsScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    // The charts of the phone's own country (the content region of the app, see ContentLocale).
    val country = remember(ctx) { app.grappin.i18n.ContentLocales.current(ctx).region }
    val regions = remember(country) { ChartRegion.chips(country) }
    var regionName by rememberSaveable { mutableStateOf(regions.first().name) }
    val region = ChartRegion.valueOf(regionName)
    var sourceName by rememberSaveable { mutableStateOf(ChartSource.SPOTIFY.name) }
    val source = ChartSource.valueOf(sourceName).takeIf { region.offers(it) } ?: region.sources.first()
    val key = ChartKey(source, region)
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember(key) { mutableStateOf<ChartLoad>(ChartLoad.Loading) }
    LaunchedEffect(key, attempt) {
        load = ChartLoad.Loading
        load = try {
            vm.discover.chart(key, force = attempt > 0)?.let { ChartLoad.Ready(it.chart, it.offline) } ?: ChartLoad.Failed
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ChartLoad.Failed
        }
    }
    val entries by vm.index.collectAsStateWithLifecycle()
    // Matching the library takes a moment on a big one: off the main thread.
    val marks by produceState<ChartMarks?>(null, entries) { value = withContext(Dispatchers.Default) { vm.discover.marksFor() } }
    val work by vm.discover.chartWork.collectAsStateWithLifecycle()
    val rows by vm.discover.chartRows.collectAsStateWithLifecycle()
    val playing by vm.discover.chartPlaying.collectAsStateWithLifecycle(null)
    val state = ChartsState(regions, region, source, load, { t -> marks?.isOnPhone(t) == true }, work, rows, playing)
    // The actions live as long as the page, while `load` is a new state at each change of country or service: they read the chart on screen at the
    // time of the tap (and only a chart of the key on screen), never the one the first composition saw.
    val shown by rememberUpdatedState((load as? ChartLoad.Ready)?.chart?.takeIf { it.key == key })
    val actions = remember(vm) {
        ChartsPageActions(
            shown = { shown },
            sink = object : ChartsSink {
                override fun play(chart: Chart, start: Int, fromRow: Boolean) = vm.discover.playChart(chart, start, fromRow)
                override fun keepAll(chart: Chart) = vm.discover.keepChart(chart)
                override fun keepOne(chart: Chart, index: Int) = vm.discover.keepChartTrack(chart, index)
                override fun cancel() = vm.discover.cancelChartWork()
            },
            onBack = { vm.back() }, onRegion = { regionName = it.name }, onSource = { sourceName = it.name }, onRetry = { attempt++ },
        )
    }
    ChartsContent(state, actions)
}

/** The charts page drawn from plain data. */
@Composable
fun ChartsContent(state: ChartsState, actions: ChartsActions, modifier: Modifier = Modifier) {
    val g = grappin
    val region = regionLabel(state.region)
    val sources = state.region.sources
    LazyColumn(modifier.fillMaxSize().background(g.ground), contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "header") { DiscoverHeader(stringResource(R.string.disc_charts), stringResource(R.string.disc_charts_updated), actions::back) }
        item(key = "chips") {
            DiscoverChips(Modifier.padding(top = 8.dp)) { state.regions.forEach { r -> DiscoverChip(regionLabel(r), r == state.region, { actions.region(r) }) } }
        }
        item(key = "cards") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                sources.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { s -> ChartCard(s, region, s == state.source, { actions.source(s) }, Modifier.weight(1f)) }
                        if (pair.size == 1) Box(Modifier.weight(1f))
                    }
                }
            }
        }
        item(key = "title") {
            Text(
                stringResource(R.string.disc_chart_heading, chartTitle(state.source), state.source.label), color = g.ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(horizontal = 20.dp).padding(top = 14.dp, bottom = 8.dp).semantics { heading() },
            )
        }
        when (val l = state.load) {
            ChartLoad.Loading -> item(key = "loading") { DiscoverSpinner() }
            ChartLoad.Failed -> item(key = "failed") { DiscoverProblem(stringResource(R.string.disc_chart_unavailable), actions::retry) }
            is ChartLoad.Ready -> {
                item(key = "actions") { ChartButtons(state.work, actions, Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
                if (l.offline) item(key = "offline") { Text(stringResource(R.string.disc_offline_copy), color = g.muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)) }
                val url = l.chart.key.sourceUrl
                val pending = state.rows.pendingFor(url)
                val playing = state.playing?.takeIf { it.chartUrl == url }?.index
                itemsIndexed(l.chart.tracks, key = { i, _ -> "t$i" }) { i, t ->
                    val rowState = when {
                        i == pending -> ChartRowState.FINDING
                        i == playing -> ChartRowState.PLAYING
                        else -> ChartRowState.IDLE
                    }
                    val onPhone = state.onPhone(t)
                    ChartRow(
                        i + 1, t, onPhone, rowState,
                        keeping = state.rows.isKeeping(t), kept = state.rows.isKept(t),
                        onPlay = { actions.playFrom(i) }, onKeep = { actions.keepOne(i) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ChartCard(source: ChartSource, region: String, chosen: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val title = chartTitle(source)
    val sub = stringResource(R.string.disc_according_to, source.label, region)
    Box(
        modifier.height(130.dp).chosen(chosen, g.amber).clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(sourceColors.getValue(source), androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(400f, 700f)))
            .clickable(role = Role.Tab, onClickLabel = title, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "$title, $sub"; this.selected = chosen },
    ) {
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 10.dp, bottom = 12.dp)) {
            Text(title, color = Color(0xFFF2F3F7), fontSize = 18.sp, lineHeight = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(sub, color = Color(0xFFC3C8D8), fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun ChartButtons(work: ChartWork?, actions: ChartsActions, modifier: Modifier = Modifier) {
    val g = grappin
    if (work != null) {
        Row(modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), color = g.amber, strokeWidth = 2.5.dp)
            Text(stringResource(if (work.kind == ChartWork.Kind.PLAY) R.string.disc_chart_finding_play else R.string.disc_chart_finding_keep, work.done, work.total), color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 2)
            DiscoverButton(stringResource(R.string.disc_stop), LibGlyphs.Close, primary = false, onClick = actions::cancelWork)
        }
    } else {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DiscoverButton(stringResource(R.string.disc_play_all), LibGlyphs.Play, primary = true, onClick = actions::playAll, modifier = Modifier.weight(1f))
            DiscoverButton(stringResource(R.string.disc_keep_all), LibGlyphs.Download, primary = false, onClick = actions::keepAll, modifier = Modifier.weight(1f))
        }
    }
}

/** What the mark at the end of a row shows for the title: nothing special, its title is being found (tapped), or it plays. */
enum class ChartRowState { IDLE, FINDING, PLAYING }

@Composable
private fun ChartRow(
    rank: Int, t: StreamTrack, onPhone: Boolean, rowState: ChartRowState, keeping: Boolean, kept: Boolean,
    onPlay: () -> Unit, onKeep: () -> Unit,
) {
    val g = grappin
    val here = onPhone || kept
    val mark = stringResource(if (here) R.string.stream_cd_local else R.string.stream_cd_cloud)
    val desc = stringResource(R.string.disc_chart_row_cd, rank, t.title, t.artist, mark)
    val stateText = when (rowState) {
        ChartRowState.FINDING -> stringResource(R.string.disc_chart_row_finding)
        ChartRowState.PLAYING -> stringResource(R.string.disc_chart_row_playing)
        ChartRowState.IDLE -> null
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
        // The play area and the download button are two separate targets: the first is one merged item for screen readers, the button has its own label.
        Row(
            Modifier.weight(1f).heightIn(min = 60.dp).clickable(role = Role.Button, onClickLabel = stringResource(R.string.menu_play), onClick = onPlay)
                .padding(start = 20.dp, top = 6.dp, bottom = 6.dp)
                .semantics(mergeDescendants = true) { contentDescription = desc; if (stateText != null) stateDescription = stateText },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(rank.toString(), color = g.amber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.width(26.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            MediaArt(t.coverUrl, null, t.title, Modifier.size(46.dp).clip(RoundedCornerShape(8.dp)), video = false, dot = false)
            Column(Modifier.weight(1f)) {
                Text(t.title, color = if (rowState == ChartRowState.PLAYING) g.amber else g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t.artist.isNotBlank()) Text(t.artist, color = g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                when (rowState) {
                    ChartRowState.FINDING -> androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), color = g.amber, strokeWidth = 2.dp)
                    ChartRowState.PLAYING -> GlyphIcon(DiscoverGlyphs.Playing, g.amber, 20.dp)
                    ChartRowState.IDLE -> GlyphIcon(if (here) DiscoverGlyphs.Check else DiscoverGlyphs.Cloud, if (here) SourceColors.Local else SourceColors.Stream, 20.dp)
                }
            }
        }
        // Keep this title only: for a title that is not on the phone (the check stays for the others).
        Box(Modifier.size(width = 52.dp, height = 48.dp), contentAlignment = Alignment.Center) {
            when {
                keeping -> {
                    val finding = stringResource(R.string.disc_chart_row_finding)
                    androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = finding }, color = g.amber, strokeWidth = 2.dp)
                }
                !here -> {
                    val cd = keepCd(t.title)
                    Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = onKeep)
                        .semantics { contentDescription = cd },
                    contentAlignment = Alignment.Center,
                ) { GlyphIcon(LibGlyphs.Download, g.muted, 22.dp) }
                }
            }
        }
    }
}

@Composable
private fun keepCd(title: String): String = stringResource(R.string.disc_chart_keep_cd, title)

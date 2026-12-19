@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.reader

import android.content.Intent
import android.net.Uri
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.doOnAttach
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.GrappinApp
import app.grappin.R
import app.grappin.ui.CappedFontScale
import app.grappin.ui.PlayerArtwork
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.util.DirectionalNavigationAdapter
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.AbsoluteUrl

private const val NAVIGATOR_TAG = "grappin.reader.navigator"
private val TopBarHeight = 52.dp
private val FooterHeight = 44.dp
private val MiniHeight = 52.dp

/** Surface colours of the reader chrome (sheets, mini-player) derived from the reading theme, so nothing breaks the immersion. */
internal class ReaderPalette(val theme: ReaderTheme) {
    val bg = Color(theme.bg)
    val text = Color(theme.text)
    val muted = Color(theme.muted)
    val track = Color(theme.track)
    val amber = Color(0xFFFFB547)
    val onAmber = Color(0xFF1A1305)
    /** A sheet or card above the page. */
    val sheet = when (theme) { ReaderTheme.NIGHT -> Color(0xFF14161E); ReaderTheme.SEPIA -> Color(0xFFFBF6E9); else -> Color(0xFFFFFFFF) }
    val card = text.copy(alpha = 0.07f)
}

/** One screen: the page view (Readium), the chrome that tap hides, and the sheets. */
@Composable
fun ReaderScreen(vm: ReaderViewModel, holder: NavigatorHolder, onClose: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val pal = remember(settings.theme) { ReaderPalette(settings.theme) }
    // System bar icons follow the reading theme, not the app theme (a paper page under a dark app theme).
    val view = LocalView.current
    DisposableEffect(settings.theme) {
        val window = (view.context as? android.app.Activity)?.window
        if (window != null) {
            val c = WindowCompat.getInsetsController(window, view)
            c.isAppearanceLightStatusBars = !settings.theme.isDark
            c.isAppearanceLightNavigationBars = !settings.theme.isDark
        }
        onDispose { }
    }
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        when (val s = state) {
            ReaderState.Loading -> LoadingView(pal)
            is ReaderState.Failed -> FailedView(s.error, pal, onClose)
            is ReaderState.Ready -> BookView(vm, s.book, settings, pal, holder, onClose)
        }
    }
}

@Composable
private fun LoadingView(pal: ReaderPalette) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = pal.amber)
        Text(stringResource(R.string.reader_loading), color = pal.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 16.dp))
    }
}

@Composable
private fun FailedView(error: BookError, pal: ReaderPalette, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val protected = error == BookError.PROTECTED
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(if (protected) Icons.Filled.Lock else Icons.Filled.ErrorOutline, null, Modifier.size(40.dp), tint = pal.muted)
        Text(
            stringResource(if (protected) R.string.reader_error_protected else R.string.reader_error_unreadable),
            color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp),
        )
        if (protected) Text(stringResource(R.string.reader_error_protected_hint), color = pal.muted, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        OutlinedButton(onClick = onClose, modifier = Modifier.padding(top = 24.dp)) { Text(stringResource(R.string.reader_close), color = pal.text) }
    }
}

private enum class Panel { NONE, TEXT, CONTENTS, SEARCH }

@Composable
private fun BookView(vm: ReaderViewModel, book: OpenBook, settings: ReaderSettings, pal: ReaderPalette, holder: NavigatorHolder, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val position by vm.position.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    // What plays (music, podcast): the app's own player, shown as a slim bar. Opening a book never touches it.
    val player = remember { (ctx.applicationContext as GrappinApp).container.player }
    val playing by player.state.collectAsStateWithLifecycle()
    var chrome by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var navigator by remember { mutableStateOf<EpubNavigatorFragment?>(null) }
    val miniShown = playing.loaded

    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bookmarkIds = remember(bookmarks, position) { BookmarkMatch.idsAt(bookmarks, position?.locator) }
    val keep by vm.keep.collectAsStateWithLifecycle()
    // "Kept · title, in Books": said once for a few seconds, then the pill is gone (the book is in the library).
    val kept = keep as? KeepUi.Kept
    androidx.compose.runtime.LaunchedEffect(kept) { if (kept != null) { kotlinx.coroutines.delay(3500); vm.keptShown() } }

    BackHandler(enabled = panel == Panel.SEARCH) { panel = Panel.NONE; vm.clearSearch() }
    BackHandler(enabled = panel == Panel.NONE, onBack = onClose)

    fun goTo(l: Locator) { navigator?.go(l); chrome = false }
    fun goTo(l: Link) { navigator?.go(l); chrome = false }

    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
        // The page area keeps the same room whether the chrome shows or not, so the text never reflows on a tap.
        NavigatorHost(
            book = book, settings = settings,
            onNavigator = { navigator = it; holder.navigator = it },
            onLocator = vm::onLocator, onCenterTap = { chrome = !chrome },
            modifier = Modifier.fillMaxSize().padding(
                top = topInset + 8.dp, bottom = bottomInset + FooterHeight + (if (miniShown) MiniHeight + 4.dp else 0.dp),
            ),
        )
        CappedFontScale {
            AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
                TopBar(
                    pal, topInset, book.title, position?.chapter, bookmarked = bookmarkIds.isNotEmpty(), canSearch = book.searchable,
                    onBack = onClose,
                    onBookmark = { if (bookmarkIds.isEmpty()) vm.addBookmark() else bookmarkIds.forEach(vm::deleteBookmark) },
                    onText = { panel = Panel.TEXT }, onSearch = { panel = Panel.SEARCH },
                    keep = keep, onKeep = vm::keepBook,
                )
            }
            if (kept != null) KeptLine(pal, topInset, kept.title)
            Column(Modifier.align(Alignment.BottomCenter)) {
                AnimatedVisibility(chrome && miniShown, enter = fadeIn(), exit = fadeOut()) {
                    MiniPlayerBar(pal, player)
                }
                Footer(pal, position, bottomInset, onContents = { panel = Panel.CONTENTS })
            }
        }
        if (panel == Panel.SEARCH) SearchPanel(
            pal, search, topInset,
            onQuery = vm::search,
            onClose = { panel = Panel.NONE; vm.clearSearch() },
            onPick = { l -> panel = Panel.NONE; goTo(l) },
        )
    }
    if (panel == Panel.TEXT) TextSettingsSheet(pal, settings, onChange = { f -> (ctx.applicationContext as GrappinApp).container.readerSettings.update(f) }, onDismiss = { panel = Panel.NONE })
    if (panel == Panel.CONTENTS) ContentsSheet(
        pal, book.toc, bookmarks, position?.chapter,
        onToc = { line -> panel = Panel.NONE; (line.target as? Link)?.let(::goTo) },
        onBookmark = { b -> panel = Panel.NONE; BookLocators.decode(b.locator)?.let(::goTo) },
        onDeleteBookmark = { vm.deleteBookmark(it.id) },
        onAddBookmark = { vm.addBookmark() },
        onDismiss = { panel = Panel.NONE },
    )
}

/** Hosts Readium's navigator fragment (a classic Fragment) inside Compose. */
@Composable
private fun NavigatorHost(
    book: OpenBook, settings: ReaderSettings, onNavigator: (EpubNavigatorFragment?) -> Unit,
    onLocator: (Locator) -> Unit, onCenterTap: () -> Unit, modifier: Modifier,
) {
    val activity = LocalContext.current.let { c -> generateSequence(c) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<AppCompatActivity>().first() }
    val fm = activity.supportFragmentManager
    val currentSettings by rememberUpdatedState(settings)
    val tap by rememberUpdatedState(onCenterTap)
    val locatorSink by rememberUpdatedState(onLocator)
    var fragment by remember(book) { mutableStateOf<EpubNavigatorFragment?>(null) }

    AndroidView(
        modifier = modifier,
        factory = { c ->
            val container = FragmentContainerView(c).apply { id = View.generateViewId() }
            val factory = EpubNavigatorFactory(book.publication)
            fm.fragmentFactory = factory.createFragmentFactory(
                initialLocator = book.initialLocator,
                initialPreferences = currentSettings.toEpubPreferences(),
                listener = object : EpubNavigatorFragment.Listener {
                    override fun onExternalLinkActivated(url: AbsoluteUrl) {
                        // Only web links leave the book, in the browser.
                        if (url.scheme.value.let { it == "http" || it == "https" }) {
                            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.toString()))) }
                        }
                    }
                },
            )
            container.doOnAttach {
                fm.findFragmentByTag(NAVIGATOR_TAG)?.let { old -> fm.beginTransaction().remove(old).commitNowAllowingStateLoss() }
                fm.beginTransaction().replace(container.id, EpubNavigatorFragment::class.java, null, NAVIGATOR_TAG).commitNowAllowingStateLoss()
                (fm.findFragmentByTag(NAVIGATOR_TAG) as? EpubNavigatorFragment)?.let { n ->
                    // Taps near the left / right edge turn the page (reading direction aware); a tap elsewhere shows or hides the chrome.
                    n.addInputListener(DirectionalNavigationAdapter(n, animatedTransition = false))
                    n.addInputListener(object : InputListener { override fun onTap(event: TapEvent): Boolean { tap(); return true } })
                    fragment = n
                    onNavigator(n)
                }
            }
            container
        },
    )
    LaunchedEffect(fragment) {
        val n = fragment ?: return@LaunchedEffect
        n.currentLocator.collect { locatorSink(it) }
    }
    LaunchedEffect(fragment, settings) { fragment?.submitPreferences(settings.toEpubPreferences()) }
    DisposableEffect(book) {
        onDispose {
            onNavigator(null)
            if (!fm.isDestroyed) fm.findFragmentByTag(NAVIGATOR_TAG)?.let { f -> runCatching { fm.beginTransaction().remove(f).commitNowAllowingStateLoss() } }
        }
    }
}

@Composable
private fun BarButton(icon: ImageVector, description: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, Modifier.size(22.dp), tint = tint) }
}

// TODO(read aloud): Readium's TTS navigator (readium-navigator-media-tts) is not wired in this pass, so there is no control for it.
//   When it is: add a play / pause button to the footer, highlight the spoken sentence (DecorableNavigator), pause the app's player when the
//   speech starts and resume it when it stops (never both at once; PlayerController.state.isPlaying tells what to resume).
// TODO(search): matches are listed and opened, but not highlighted in the page yet (DecorableNavigator.applyDecorations).
@Composable
private fun TopBar(
    pal: ReaderPalette, topInset: androidx.compose.ui.unit.Dp, title: String, chapter: String?, bookmarked: Boolean, canSearch: Boolean,
    onBack: () -> Unit, onBookmark: () -> Unit, onText: () -> Unit, onSearch: () -> Unit,
    keep: KeepUi = KeepUi.None, onKeep: () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().background(pal.bg).height(TopBarHeight + topInset).padding(top = topInset).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reader_back), pal.text, onBack)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!chapter.isNullOrBlank() && !chapter.equals(title, ignoreCase = true)) {
                Text(chapter, color = pal.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        KeepPill(pal, keep, onKeep)
        BarButton(
            if (bookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
            stringResource(if (bookmarked) R.string.reader_bookmark_remove else R.string.reader_bookmark_add), if (bookmarked) pal.amber else pal.text, onBookmark,
        )
        BarButton(Icons.Filled.TextFields, stringResource(R.string.reader_text_settings), pal.text, onText)
        if (canSearch) BarButton(Icons.Filled.Search, stringResource(R.string.reader_search), pal.text, onSearch)
    }
}

/** "34 %", the bar and the time left (tap: chapter / book). The contents button sits at its start. */
@Composable
private fun Footer(pal: ReaderPalette, position: ReadingPosition?, bottomInset: androidx.compose.ui.unit.Dp, onContents: () -> Unit) {
    var chapterMode by remember { mutableStateOf(false) }
    val percent = position?.percent ?: 0
    val left = if (chapterMode) position?.chapterLeft else position?.bookLeft
    val leftText = left?.let { stringResource(if (chapterMode) R.string.reader_time_left_chapter else R.string.reader_time_left, durationText(it)) }
    val summary = stringResource(R.string.reader_progress_cd, percent) + (leftText?.let { ", $it" } ?: "")
    Row(
        Modifier.fillMaxWidth().background(pal.bg).height(FooterHeight + bottomInset).padding(bottom = bottomInset).padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarButton(Icons.AutoMirrored.Filled.FormatListBulleted, stringResource(R.string.reader_contents), pal.text, onContents)
        Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = summary },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.reader_percent, percent), color = pal.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(pal.track)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(percent / 100f).background(pal.amber, RoundedCornerShape(2.dp)))
            }
            if (leftText != null) Text(
                leftText, color = pal.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.reader_time_toggle)) { chapterMode = !chapterMode },
            )
        }
    }
}

@Composable
internal fun durationText(d: ReadingDuration): String = when {
    d.isUnderAMinute -> stringResource(R.string.reader_duration_lt1)
    d.hours == 0 -> stringResource(R.string.reader_duration_m, d.minutes)
    d.minutes == 0 -> stringResource(R.string.reader_duration_h, d.hours)
    else -> stringResource(R.string.reader_duration_hm, d.hours, d.minutes)
}

/** The slim player above the progress bar: cover, title, play / pause, next. Uses the app's one player; follows the reading theme. */
@Composable
private fun MiniPlayerBar(pal: ReaderPalette, player: app.grappin.player.PlayerController) {
    val st by player.state.collectAsStateWithLifecycle()
    val now = stringResource(R.string.reader_mini_player, st.title)
    val context = LocalContext.current
    val openLabel = stringResource(R.string.reader_mini_open_player)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 4.dp).height(MiniHeight - 4.dp).clip(RoundedCornerShape(14.dp)).background(pal.bg).background(pal.card)
            .padding(start = 8.dp, end = 2.dp).semantics(mergeDescendants = true) { contentDescription = now },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Cover + title open the full player in Grappin's main window; this reader task stays alive in Recents.
        Row(
            Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClickLabel = openLabel) {
                context.startActivity(app.grappin.player.widget.PlayerWidgetIntents.open(context, app.grappin.player.widget.PlayerWidgetIntents.OPEN_FULL))
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
        PlayerArtwork(st, Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)), 18.dp)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(st.title, color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (st.subtitle.isNotBlank()) Text(st.subtitle, color = pal.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        }
        // Previous always works: past the first seconds it restarts the track, like the app's own mini-player.
        BarButton(Icons.Filled.SkipPrevious, stringResource(R.string.player_previous), pal.text) { player.previous() }
        BarButton(
            if (st.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            stringResource(if (st.isPlaying) R.string.player_pause else R.string.player_play), pal.text, player::toggle,
        )
        BarButton(Icons.Filled.SkipNext, stringResource(R.string.player_next), if (st.hasNext) pal.text else pal.muted.copy(alpha = 0.5f)) { if (st.hasNext) player.next() }
    }
}


/** The discreet amber pill of a temporary copy: "↓ Keep". Only an offer (or a retry) is tappable; while it is being kept it says so. */
@Composable
internal fun KeepPill(pal: ReaderPalette, keep: KeepUi, onKeep: () -> Unit) {
    if (keep == KeepUi.None || keep is KeepUi.Kept) return
    val cd = stringResource(R.string.tmp_keep_cd)
    val label = stringResource(if (keep == KeepUi.Busy) R.string.tmp_keeping else R.string.tmp_keep)
    // On a light page (paper, sepia) the amber is darkened so that the pill's text stays readable.
    val ink = if (pal.bg.luminance() > 0.5f) Color(0xFF9A6200) else pal.amber
    Row(
        Modifier.padding(horizontal = 4.dp).heightIn(min = 48.dp).padding(vertical = 7.dp).clip(RoundedCornerShape(17.dp)).border(1.5.dp, ink, RoundedCornerShape(17.dp)).background(ink.copy(alpha = 0.08f))
            .clickable(enabled = keep != KeepUi.Busy, role = Role.Button, onClickLabel = cd, onClick = onKeep).padding(horizontal = 10.dp).semantics { contentDescription = cd },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(Icons.Filled.Download, null, Modifier.size(15.dp), tint = ink)
        Text(label, color = ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/** "Kept · title, in Books": the confirmation under the top bar. */
@Composable
internal fun KeptLine(pal: ReaderPalette, topInset: androidx.compose.ui.unit.Dp, title: String) {
    Box(Modifier.fillMaxWidth().padding(top = TopBarHeight + topInset + 6.dp, start = 16.dp, end = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(pal.sheet).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = Color(0xFF6FD99A))
            Text(stringResource(R.string.tmp_kept, title), color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.grappin.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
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
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.PhotoAlbum
import app.grappin.library.PhotoLogic
import app.grappin.library.PhotoPeriod
import app.grappin.ui.settings.Glyph
import app.grappin.ui.settings.GlyphIcon
import app.grappin.util.Format
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle

/** What the Photos page does; nothing by default (the screenshot tests). */
interface PhotoActions : ShelfActions {
    fun openPhoto(all: List<LibraryEntry>, index: Int) {}
}

/** The Photos page, from the app's state. */
@Composable
fun PhotosScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val entries by vm.index.collectAsStateWithLifecycle()
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    val phone by vm.phoneResult.collectAsStateWithLifecycle()
    val allPhotos = remember(entries) { entries.filter { it.type == LibraryType.PHOTOS } }
    val hasPhone = remember(allPhotos) { allPhotos.any { it.origin == app.grappin.phone.Origin.PHONE } }
    val photos = remember(allPhotos, prefs.origin) { allPhotos.filter { prefs.origin.matches(it.origin) } }
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    val actions = remember(vm) {
        object : PhotoActions {
            override fun back() { vm.libraryBack() }
            override fun search() = vm.open(Screen.Search)
            override fun settings() = vm.showSettings()
            override fun openPhoto(all: List<LibraryEntry>, index: Int) = vm.open(Screen.PhotoViewer(all.map { it.location }, index))
        }
    }
    PhotosContent(
        photos, album, { album = it }, actions, modifier,
        origin = prefs.origin, onOrigin = { f -> vm.updatePlayerPrefs { it.copy(origin = f) } }, hasPhone = hasPhone, phoneAdded = phone.added, phoneIgnored = phone.ignored,
    )
}

/** Albums by source folder, then the photos by period (this week, then month by month). */
@Composable
fun PhotosContent(
    photos: List<LibraryEntry>, album: String?, onAlbum: (String?) -> Unit, actions: PhotoActions, modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
    /** The "Tout / Grappin / Téléphone" chip, shown when the library has photos of the phone ([hasPhone]) or a chip is on. */
    origin: app.grappin.phone.OriginFilter = app.grappin.phone.OriginFilter.ALL, onOrigin: (app.grappin.phone.OriginFilter) -> Unit = {},
    hasPhone: Boolean = false, phoneAdded: Int = 0, phoneIgnored: Int = 0,
) {
    val g = grappin
    val albums = remember(photos) { PhotoLogic.albums(photos) }
    val shown = remember(photos, album) { if (album == null) photos else photos.filter { it.folder.ifBlank { PhotoLogic.DEFAULT_ALBUM } == album } }
    val sections = remember(shown, now) { PhotoLogic.sections(shown, now, zone) }
    val flat = remember(sections) { sections.flatMap { it.photos } }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp, bottom = LocalBottomBarInset.current + 24.dp),
    ) {
        item(key = "header") { LibraryHeader(stringResource(R.string.lib_type_photos), actions::search, actions::settings, Modifier.padding(horizontal = 20.dp), onBack = actions::back) }
        if (hasPhone || origin != app.grappin.phone.OriginFilter.ALL) item(key = "origin-chips") { OriginChips(origin, onOrigin, Modifier.padding(horizontal = 20.dp)) }
        if (photos.isEmpty()) {
            item(key = "empty") { EmptyShelf(LibraryType.PHOTOS, stringResource(R.string.photos_empty), Modifier.padding(horizontal = 20.dp, vertical = 24.dp)) }
            return@LazyColumn
        }
        item(key = "albums-head") { SectionHeader(stringResource(R.string.photos_albums), Modifier.padding(horizontal = 20.dp), size = 19) }
        item(key = "albums") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(albums, key = { it.name }) { a -> AlbumTile(a, selected = a.name == album) { onAlbum(if (a.name == album) null else a.name) } }
            }
        }
        for (s in sections) {
            item(key = "head-" + s.period.toString()) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                    Text(periodTitle(s.period, now, zone), color = g.ink, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                    Text(pluralStringResource(R.plurals.photos_count, s.photos.size, s.photos.size), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            items(s.photos.chunked(4), key = { row -> "g-" + row.first().location }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (p in row) {
                        EntryArt(
                            p,
                            Modifier.weight(1f).aspectRatio(1f).clickable(role = Role.Button, onClickLabel = stringResource(R.string.photos_open)) { actions.openPhoto(flat, flat.indexOf(p)) }
                                .semantics { contentDescription = p.title },
                            RoundedCornerShape(4.dp),
                        )
                    }
                    repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
        if (hasPhone && phoneAdded > 0) item(key = "phone-note") { PhoneSummaryNote(phoneAdded, phoneIgnored, Modifier.padding(horizontal = 20.dp).padding(top = 14.dp)) }
    }
}

@Composable
private fun periodTitle(p: PhotoPeriod, now: Long, zone: ZoneId): String = when (p) {
    PhotoPeriod.ThisWeek -> stringResource(R.string.photos_this_week)
    is PhotoPeriod.Month -> {
        val year = Instant.ofEpochMilli(now).atZone(zone).year
        val name = java.time.Month.of(p.month).getDisplayName(TextStyle.FULL_STANDALONE, Format.appLocale()).replaceFirstChar { it.uppercase(Format.appLocale()) }
        if (p.year == year) name else "$name ${p.year}"
    }
}

@Composable
private fun AlbumTile(a: PhotoAlbum, selected: Boolean, onClick: () -> Unit) {
    val g = grappin
    val count = pluralStringResource(R.plurals.photos_count, a.photos.size, a.photos.size)
    Column(
        Modifier.width(120.dp).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = a.name + ", " + count },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        EntryArt(a.cover, Modifier.size(120.dp).then(if (selected) Modifier.border(2.dp, g.amber, RoundedCornerShape(14.dp)) else Modifier), RoundedCornerShape(14.dp))
        Text(a.name, color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(count, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(top = 0.dp))
    }
}

// ------------------------------------------------------------------ the viewer

/** Full-screen viewer: swipe between the photos, favourite, share, info, delete. */
@Composable
fun PhotoViewerScreen(vm: MainViewModel, keys: List<String>, start: Int) {
    val entries by vm.index.collectAsStateWithLifecycle()
    val favorites by vm.favoriteLocations.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val byLocation = remember(entries) { entries.associateBy { it.location } }
    val list = remember(keys, byLocation) { keys.mapNotNull { byLocation[it] } }
    if (list.isEmpty()) { LaunchedEffect(Unit) { vm.back() }; return }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, list.size - 1)) { list.size }
    val current = list[pager.currentPage.coerceIn(0, list.size - 1)]
    var info by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<LibraryEntry?>(null) }
    val trash = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { _ ->
        val e = pending
        pending = null
        if (e != null) scope.launch { vm.afterTrash(e) }
    }
    BackHandler { vm.back() }

    PhotoViewerContent(
        list, pager, current.location in favorites, pageContent = { page -> PhotoPage(list[page]) },
        onBack = { vm.back() }, onFavorite = { vm.toggleFavorite(current.location) },
        onShare = { FileActions.share(ctx, current.location, current.fileName) }, onInfo = { info = true }, onDelete = { confirm = true },
    )
    if (info) PhotoInfoSheet(current, onDismiss = { info = false })
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.photos_delete_title)) },
        text = { Text(stringResource(R.string.photos_delete_text, current.title)) },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                val e = current
                scope.launch {
                    if (vm.isTreeFile(e)) {
                        // Reached through the folder access: deleted directly (there is no trash dialog for it).
                        if (!vm.deleteTreeFile(e)) android.widget.Toast.makeText(ctx, R.string.photos_delete_failed, android.widget.Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val pi = vm.trashRequestFor(e)
                    if (pi == null) { android.widget.Toast.makeText(ctx, R.string.photos_delete_failed, android.widget.Toast.LENGTH_SHORT).show(); return@launch }
                    pending = e
                    trash.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                }
            }) { Text(stringResource(R.string.action_delete)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PhotoPage(e: LibraryEntry) {
    ArtImage(e.location, e.title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
}

/** The viewer's chrome drawn from plain data: the picture page, the counter, the four actions. */
@Composable
fun PhotoViewerContent(
    list: List<LibraryEntry>, pagerState: androidx.compose.foundation.pager.PagerState, favorite: Boolean, pageContent: @Composable (Int) -> Unit,
    onBack: () -> Unit, onFavorite: () -> Unit, onShare: () -> Unit, onInfo: () -> Unit, onDelete: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pagerState, Modifier.fillMaxSize(), key = { list[it].location }) { p -> pageContent(p) }
        Row(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent))).statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), onBack)
            Text(
                stringResource(R.string.photos_counter, pagerState.currentPage + 1, list.size), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)))).navigationBarsPadding().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerButton(if (favorite) LibGlyphs.HeartFilled else LibGlyphs.Heart, stringResource(if (favorite) R.string.photos_unfavorite else R.string.photos_favorite), onFavorite, if (favorite) Color(0xFFFF6B7A) else Color.White)
            ViewerButton(LibGlyphs.Share, stringResource(R.string.action_share), onShare)
            ViewerButton(LibGlyphs.Info, stringResource(R.string.photos_info), onInfo)
            ViewerButton(LibGlyphs.Trash, stringResource(R.string.action_delete), onDelete)
        }
    }
}

@Composable
private fun ViewerButton(glyph: Glyph, description: String, onClick: () -> Unit, tint: Color = Color.White) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = description, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(glyph, tint, 24.dp) }
}

@Composable
private fun PhotoInfoSheet(e: LibraryEntry, onDismiss: () -> Unit) {
    val g = grappin
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp), containerColor = g.card, contentColor = g.ink) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(e.fileName, color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            InfoLine(stringResource(R.string.photos_info_format), e.format)
            if (e.sizeBytes > 0) InfoLine(stringResource(R.string.photos_info_size), Format.size(e.sizeBytes))
            InfoLine(stringResource(R.string.photos_info_added), java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, Format.appLocale()).format(java.util.Date(e.addedAt)))
            InfoLine(stringResource(R.string.photos_info_album), e.folder.ifBlank { PhotoLogic.DEFAULT_ALBUM })
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = grappin.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = grappin.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp))
    }
}

package app.grappin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.dupes.DupChoice
import app.grappin.dupes.DupKind
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.mutableStateOf
import app.grappin.data.DownloadStatus
import app.grappin.engine.ConflictChoice
import app.grappin.ui.settings.SettingsScreen
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

@Composable
fun MainScreen(vm: MainViewModel) {
    val tab by vm.tab.collectAsStateWithLifecycle()
    val libraryStack by vm.libraryStack.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val conflict by vm.conflict.collectAsStateWithLifecycle()
    val screens by vm.screens.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val hazeState = remember { HazeState() }
    val haptic = rememberHaptic()
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    // Automatic clean-up while the app is on screen: "Auto-free: 3 files (4.2 GB) moved to the trash" with "Undo".
    val autoFreed by vm.autoFreed.collectAsStateWithLifecycle()
    val undoLabel = stringResource(R.string.space_undo)
    LaunchedEffect(autoFreed) {
        val r = autoFreed ?: return@LaunchedEffect
        val res = snackbar.showSnackbar(vm.autoFreeMessage(r), actionLabel = undoLabel, withDismissAction = true, duration = androidx.compose.material3.SnackbarDuration.Long)
        if (res == androidx.compose.material3.SnackbarResult.ActionPerformed) vm.undoAutoFree(r.ids)
        vm.autoFreedShown()
    }
    LaunchedEffect(Unit) {
        vm.haptics.collect { h -> haptic(if (h == Haptic.DONE) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove) }
    }
    val active = downloads.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
    // A light cue when a download finishes (not for the ones that were already finished at launch).
    val completed = downloads.count { it.status == DownloadStatus.COMPLETED }
    var lastCompleted by remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    LaunchedEffect(completed) {
        val prev = lastCompleted
        if (prev != null && completed > prev) haptic(HapticFeedbackType.LongPress)
        if (downloads.isNotEmpty() || prev != null) lastCompleted = completed
    }

    val navInset = NavBarHeight + NavBarBottomGap + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // The mini-player sits above the navigation bar; scrolling screens leave room for it.
    val player by vm.playerState.collectAsStateWithLifecycle()
    val expanded by vm.playerExpanded.collectAsStateWithLifecycle()
    val pip by vm.inPip.collectAsStateWithLifecycle()
    // Picture-in-picture: the video alone, no app chrome.
    if (pip && player.loaded && player.isVideo) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) { VideoSurface(vm, Modifier.fillMaxSize()) }
        return
    }
    val dlUi by vm.downloadsUi.ui.collectAsStateWithLifecycle()
    val selecting = dlUi.selecting && tab == Tab.DOWNLOADS && screens.isEmpty()
    // Selected downloads: the action bar takes the place of the navigation bar (and the mini-player), back leaves the selection.
    if (selecting) BackHandler { vm.downloadsUi.clearSelection() }
    // The selection mode of the library (long press on a cover): one for the whole app, kept across rotations, ended when the page changes.
    val libSel = rememberSelectionController()
    val libSelecting = libSel.active
    val navKey = listOf(tab, libraryStack.lastOrNull(), screens.lastOrNull(), expanded)
    var firstNav by remember { androidx.compose.runtime.mutableStateOf(true) }
    LaunchedEffect(navKey) { if (firstNav) firstNav = false else libSel.clear() }
    // What was deleted or hidden leaves the selection (the index is the truth); nothing is dropped while the index is still empty after a restart.
    val indexNow by vm.index.collectAsStateWithLifecycle()
    LaunchedEffect(indexNow, libSelecting) {
        if (!libSelecting || indexNow.isEmpty()) return@LaunchedEffect
        // The entries of a list of links (a playlist, the favourites) may be streamed titles or files that are gone: not in the index, still
        // there to be taken off the list. What the page on screen lists counts as existing too.
        val listed = libSel.top?.ids?.invoke().orEmpty()
        val existing = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { indexNow.mapTo(HashSet(indexNow.size * 2)) { it.location }.apply { addAll(listed) } }
        libSel.prune(existing)
    }
    val feedback by PlayFeedback.status.collectAsStateWithLifecycle()
    // The mini-player shows at once when something is about to play (see PlayFeedback), before the player has loaded it.
    // The open row of a list shows the item itself: the mini-player hides while that row is on screen and comes back when it leaves (see InlineRow).
    val rowHidesMini by remember { app.grappin.player.InlineMiniRule.hideFlow(InlineRows.rowVisible) }.collectAsStateWithLifecycle(false)
    val miniVisible = (player.loaded || feedback.pending != null) && !expanded && !selecting && !libSelecting && !rowHidesMini
    val miniExtra by animateDpAsState(if (miniVisible) MiniPlayerHeight + 8.dp else 0.dp, label = "miniInset")
    // "Resume reading": a slim pill above the mini-player (or the navigation bar). Not on the home page when its poster is shown there.
    val pillBook by vm.resumeBook.pill.collectAsStateWithLifecycle()
    val posterBook by vm.resumeBook.poster.collectAsStateWithLifecycle()
    val readerSettings by vm.resumeBook.theme.collectAsStateWithLifecycle()
    val onHome = tab == Tab.LIBRARY && libraryStack.isEmpty()
    val pillShown = pillBook != null && !expanded && !selecting && !(onHome && posterBook != null)
    val pillExtra by animateDpAsState(if (pillShown) ResumePillHeight + 8.dp else 0.dp, label = "pillInset")
    // Back inside the Bibliothèque (category -> grid -> home) before leaving the app; pages above and the full player have their own.
    BackHandler(enabled = tab == Tab.LIBRARY && libraryStack.isNotEmpty() && screens.isEmpty() && !expanded) { vm.libraryBack() }
    val covers = remember(vm) { VmCovers(vm) }
    // The review page closes itself once there is nothing left to review (all started or cleared, none being analysed).
    val grabPackages by vm.packages.collectAsStateWithLifecycle()
    val analyzing by vm.analyzing.collectAsStateWithLifecycle()
    // Spotify/Deezer/Shazam/Boomplay sessions live on the same page: it must stay open while any is shown.
    val streamSessions by vm.streams.collectAsStateWithLifecycle()
    LaunchedEffect(grabPackages.isEmpty(), streamSessions.isEmpty(), analyzing, screens.lastOrNull()) {
        if (screens.lastOrNull() == Screen.Review && grabPackages.isEmpty() && streamSessions.isEmpty() && analyzing == 0) vm.back()
    }

    // Landscape: the navigation bar (three buttons) or a display cutout can sit at a side; everything keeps clear of it.
    androidx.compose.runtime.CompositionLocalProvider(LocalCovers provides covers, LocalSelection provides libSel) {
    Box(Modifier.fillMaxSize().background(grappin.ground).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        ProvideBottomInset(navInset + miniExtra + pillExtra) {
            Box(Modifier.fillMaxSize().haze(hazeState)) {
                // Each tab keeps its scroll positions and filters while the other one is shown.
                val tabState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                androidx.compose.runtime.CompositionLocalProvider(LocalInlineCovered provides screens.isNotEmpty()) {
                Crossfade(tab, label = "tab") { t ->
                    tabState.SaveableStateProvider(t.name) {
                        when (t) {
                            Tab.DOWNLOADS -> DownloadsScreen(vm, Modifier.fillMaxSize())
                            Tab.LIBRARY -> LibraryTabScreen(vm, Modifier.fillMaxSize())
                        }
                    }
                }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = navInset + miniExtra + pillExtra + 4.dp)) { data ->
            // The action ("Undo") sits on the inverse surface: navy on the light one (dark theme), amber on the dark one (light theme).
            androidx.compose.material3.Snackbar(data, actionColor = if (grappin.dark) grappin.navy else grappin.amber)
        }
        // Optional anonymous statistics: a small card, once, never over the introduction or a full-screen page.
        val appCtx = androidx.compose.ui.platform.LocalContext.current
        val onboardingOpen by remember { app.grappin.comfort.ComfortState.onboarding(appCtx).visible }.collectAsStateWithLifecycle()
        // On the two main pages: the Bibliothèque's home and the Downloads.
        val onMainPage = screens.isEmpty() && (tab == Tab.DOWNLOADS || libraryStack.isEmpty())
        if (app.grappin.analytics.rememberConsentPending() && !onboardingOpen && onMainPage && !selecting && !expanded) {
            app.grappin.analytics.ConsentCard(
                onYes = { app.grappin.analytics.Analytics.setConsent(true) }, onNo = { app.grappin.analytics.Analytics.setConsent(false) },
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = navInset + miniExtra + pillExtra + 8.dp),
            )
        }
        if (!selecting && !libSelecting) FloatingNavBar(
            selected = tab, downloadsBadge = active,
            onSelect = { vm.selectTab(it) }, onAdd = { vm.openAddSheet() },
            hazeState = hazeState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        // Under a page (which shows its own mini-player, or none) this one keeps a still: only the visible one takes the video surface.
        if (miniVisible) MiniPlayer(vm, hazeState, Modifier.align(Alignment.BottomCenter).padding(bottom = navInset + 8.dp), liveVideo = screens.isEmpty())
        // The book is opened by the reader (its own task), at the saved position.
        val bookCtx = androidx.compose.ui.platform.LocalContext.current
        AnimatedVisibility(
            pillShown, Modifier.align(Alignment.BottomCenter).padding(bottom = navInset + miniExtra + 8.dp),
            enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
        ) {
            // Keeps the last book while the pill slides out.
            val shown = remember { mutableStateOf(pillBook) }.also { if (pillBook != null) it.value = pillBook }.value
            shown?.let { b -> ResumePill(b, readerSettings.theme, onOpen = { vm.openEntry(bookCtx, b.book.entry) }, onDismiss = { vm.resumeBook.dismiss() }) }
        }
        // Full-screen pages (rule lists and editors, statistics) above the tabs and the navigation bar.
        val top = screens.lastOrNull()
        // The Explorer keeps its places (results, artist page, albums) while a page opened from it (the review of a tapped album) is on top.
        val searchState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        val searchOpen = Screen.Search in screens
        LaunchedEffect(searchOpen) { if (!searchOpen) searchState.removeState(SEARCH_STATE_KEY) }
        if (top != null) {
            BackHandler { vm.back() }
            // The Découvrir pages keep the mini-player: what is started there (a chart, a radio) is seen and controlled at once.
            val discoverPage = top == Screen.Search || top == Screen.Charts || top == Screen.Radio || top == Screen.FreeBooks || top is Screen.Audiobook || top is Screen.BookPage || top == Screen.TempSpace
            val pageHaze = remember { HazeState() }
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            ProvideBottomInset(if (discoverPage) navBottom + miniExtra else navBottom) {
            Box(Modifier.fillMaxSize().background(grappin.ground).haze(pageHaze)) {
                when (top) {
                    Screen.Filters -> FiltersScreen(vm)
                    is Screen.FilterEditor -> FilterEditorScreen(vm, top.id)
                    Screen.Rules -> AutoRulesScreen(vm)
                    Screen.Stats -> StatsScreen(vm)
                    Screen.Space -> SpaceScreen(vm)
                    Screen.Review -> ProvideBottomInset(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()) { GrabberScreen(vm, Modifier.fillMaxSize()) }
                    is Screen.RuleEditor -> AutoRuleEditorScreen(vm, top.id)
                    is Screen.Playlist -> PlaylistScreen(vm, top.id)
                    is Screen.Album -> AlbumScreen(vm, top.key)
                    is Screen.Artist -> ArtistScreen(vm, top.key)
                    Screen.Favorites -> FavoritesScreen(vm)
                    Screen.Recents -> RecentsScreen(vm)
                    is Screen.SignIn -> SignInScreen(vm, top.startUrl, top.label)
                    Screen.Settings -> ProvideBottomInset(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()) { SettingsScreen(vm, Modifier.fillMaxSize(), onClose = { vm.back() }) }
                    is Screen.PhotoViewer -> PhotoViewerScreen(vm, top.keys, top.start)
                    Screen.Search -> searchState.SaveableStateProvider(SEARCH_STATE_KEY) { ExplorerScreen(vm) }
                    // Opened from the Explorer's "see all", it starts from the text typed there.
                    Screen.LibrarySearch -> LibrarySearchScreen(vm, if (Screen.Search in screens) vm.explorer.value.query else "")
                    Screen.Charts -> ChartsScreen(vm)
                    Screen.Radio -> RadioScreen(vm)
                    Screen.FreeBooks -> FreeBooksScreen(vm)
                    Screen.Invite -> app.grappin.comfort.InviteScreen(onBack = { vm.back() })
                    Screen.Moments -> MomentsScreen(vm)
                    Screen.Feed -> FeedScreen(vm)
                    Screen.Adult -> app.grappin.adult.AdultScreen(vm)
                    Screen.Journal -> JournalScreen(vm)
                    is Screen.Audiobook -> AudiobookScreen(vm, top.id)
                    is Screen.BookPage -> BookPageScreen(vm, top.book)
                    Screen.TempSpace -> TempSpaceScreen(vm)
                }
            }
            }
            if (discoverPage && miniVisible) MiniPlayer(vm, pageHaze, Modifier.align(Alignment.BottomCenter).padding(bottom = navBottom + 8.dp))
        }
        // The selection mode's bars (✕ · N sélectionnés · Tout, and Partager · Playlist · Supprimer) over the page and the navigation bar.
        SelectionOverlay(vm, libSel)
        // The full player slides over everything, including the navigation bar.
        AnimatedVisibility(
            expanded && player.loaded, Modifier.fillMaxSize(),
            enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
        ) { FullPlayer(vm, onCollapse = { vm.collapsePlayer() }) }
        // The queue lies above everything, the full player included.
        val queueOpen by vm.queueOpen.collectAsStateWithLifecycle()
        if (queueOpen && player.loaded) QueueScreen(vm)
    }
    }

    // The add-links sheet of the "+" (from any page).
    val addSheet by vm.addSheet.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    addSheet?.let { text ->
        AddLinksSheet(settings = settings, initialText = text, onDismiss = { vm.closeAddSheet() }, onAnalyse = { t, name, mode, deep -> vm.addText(t, name, mode, deep) })
    }

    // "Supprimer" from any list of the library: its confirmation and Android's own dialog.
    LibraryDeleteHost(vm)

    val dupPrompt by vm.dupPrompt.collectAsStateWithLifecycle()
    dupPrompt?.let { q -> DuplicateDialog(q, vm) }

    // Streaming on mobile data with "Wi-Fi only": asked once, with the way out for good.
    val mobilePrompt by vm.mobilePrompt.collectAsStateWithLifecycle()
    if (mobilePrompt) {
        AlertDialog(
            onDismissRequest = { vm.answerMobile(false, false) },
            title = { Text(stringResource(R.string.stream_mobile_title)) },
            text = { Text(stringResource(R.string.stream_mobile_body)) },
            confirmButton = {
                Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                    TextButton(onClick = { vm.answerMobile(true, false) }) { Text(stringResource(R.string.stream_mobile_once)) }
                    TextButton(onClick = { vm.answerMobile(true, true) }) { Text(stringResource(R.string.stream_mobile_always)) }
                }
            },
            dismissButton = { TextButton(onClick = { vm.answerMobile(false, false) }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    // SFTP: first connection to a server (trust its key?) or a key that changed.
    val hostKey by vm.hostKeyQuestion.collectAsStateWithLifecycle()
    hostKey?.let { p -> app.grappin.ui.settings.HostKeyDialog(p.question) { vm.answerHostKey(it) } }
    // Plain FTP with a password: one warning, once.
    val plainFtp by vm.plainFtpWarning.collectAsStateWithLifecycle()
    if (plainFtp) {
        AlertDialog(
            onDismissRequest = { vm.dismissPlainFtpWarning() },
            title = { Text(stringResource(R.string.plain_ftp_title)) },
            text = { Text(stringResource(R.string.plain_ftp_message)) },
            confirmButton = { TextButton(onClick = { vm.dismissPlainFtpWarning() }) { Text(stringResource(R.string.ok)) } },
        )
    }

    conflict?.let { req ->
        AlertDialog(
            onDismissRequest = { vm.answerConflict(ConflictChoice.RENAME) },
            title = { Text(stringResource(R.string.exists_title)) },
            text = {
                Column { Text(stringResource(R.string.exists_message, req.fileName)) }
            },
            confirmButton = {
                TextButton(onClick = { vm.answerConflict(ConflictChoice.RENAME) }) { Text(stringResource(R.string.exists_rename)) }
            },
            dismissButton = {
                androidx.compose.foundation.layout.Row {
                    TextButton(onClick = { vm.answerConflict(ConflictChoice.SKIP) }) { Text(stringResource(R.string.exists_skip)) }
                    TextButton(onClick = { vm.answerConflict(ConflictChoice.OVERWRITE) }) { Text(stringResource(R.string.exists_overwrite)) }
                }
            },
        )
    }
}

/** The "already downloaded" question: what the link duplicates, and the three ways out. */
@Composable
private fun DuplicateDialog(q: DupPrompt, vm: MainViewModel) {
    var applyAll by remember(q) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { vm.answerDuplicate(DupChoice.SKIP, false) },
        title = { Text(stringResource(R.string.dup_title)) },
        text = {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.dup_message, q.fileName))
                q.matches.take(3).forEach { m ->
                    val why = stringResource(when (m.kind) { DupKind.SAME_URL -> R.string.dup_reason_url; DupKind.SAME_MEDIA -> R.string.dup_reason_media; DupKind.SAME_FILE -> R.string.dup_reason_file })
                    val state = stringResource(if (m.completed) R.string.dup_state_done else R.string.dup_state_queue)
                    Text("• ${m.existingName} — $state ($why)", style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
                if (q.matches.size > 3) Text(stringResource(R.string.dup_more, q.matches.size - 3), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                if (q.remaining > 0) {
                    androidx.compose.foundation.layout.Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = applyAll, role = androidx.compose.ui.semantics.Role.Checkbox, onClick = { applyAll = !applyAll }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.Checkbox(checked = applyAll, onCheckedChange = null)
                        Text(stringResource(R.string.dup_apply_all, q.remaining), Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { vm.answerDuplicate(DupChoice.KEEP_BOTH, applyAll) }) { Text(stringResource(R.string.dup_keep)) }
                if (q.canOverwrite) TextButton(onClick = { vm.answerDuplicate(DupChoice.OVERWRITE, applyAll) }) { Text(stringResource(R.string.dup_overwrite)) }
                TextButton(onClick = { vm.answerDuplicate(DupChoice.SKIP, applyAll) }) { Text(stringResource(R.string.dup_skip)) }
            }
        },
    )
}

private const val SEARCH_STATE_KEY = "explorer"

package app.grappin.ui

import app.grappin.R
import app.grappin.data.AppSettings
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.dupes.Candidate
import app.grappin.dupes.DupAction
import app.grappin.dupes.DupChoice
import app.grappin.dupes.DupDecision
import app.grappin.dupes.DupDecisions
import app.grappin.dupes.DupDestination
import app.grappin.dupes.DupInfo
import app.grappin.dupes.DupQuestions
import app.grappin.dupes.DuplicateFinder
import app.grappin.dupes.KnownDownload
import app.grappin.dupes.UrlNormalizer
import app.grappin.engine.FileCategory
import app.grappin.engine.PageAnalyzer
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.engine.media.MediaPreset
import app.grappin.engine.plugins.HeaderCodec
import app.grappin.engine.plugins.PluginContext
import app.grappin.engine.plugins.PluginRegistry
import app.grappin.engine.plugins.PluginResult
import app.grappin.engine.plugins.PluginStrings
import app.grappin.engine.plugins.SitePlugin
import app.grappin.housekeeping.Retention
import app.grappin.remote.RemoteFailure
import app.grappin.remote.RemotePackager
import app.grappin.remote.RemoteResolution
import app.grappin.remote.RemoteUrls
import app.grappin.rules.LinkSource
import app.grappin.util.FileNames
import app.grappin.util.UrlExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * The Links tab: the pasted links and the packages built from them, their resolution (HTTP, FTP / SFTP, site modules, page analysis),
 * link filters and automatic rules, duplicate detection and the hand-over of the checked links to the download queue.
 */
internal class GrabberController(
    private val env: UiEnv,
    private val downloads: StateFlow<List<DownloadEntity>>,
    private val packageRows: StateFlow<List<PackageEntity>>,
    private val openReview: () -> Unit,
    private val closeReview: () -> Unit,
    private val showDownloadsTab: () -> Unit,
    private val warnPlainFtp: () -> Unit,
    /** Spotify / Deezer / Shazam / Boomplay links found in pasted text: their metadata is read and the tracks are looked up elsewhere (see [StreamingController]). */
    private val onStreamLinks: (List<app.grappin.streaming.StreamLinks.Found>) -> Int = { 0 },
    /** "Play now": starts the player on these items (see [PlayNowController]). */
    private val onPlay: (List<app.grappin.player.QueueItem>, Int, String, Boolean) -> Unit = { _, _, _, _ -> },
) {
    private val application = env.app
    private val c = env.c
    private val scope = env.scope
    private val messages = env.messages
    private val haptics = env.haptics
    private fun str(id: Int, vararg a: Any) = env.str(id, *a)

    private val _packages = MutableStateFlow<List<GrabPackage>>(emptyList())
    val packages: StateFlow<List<GrabPackage>> = _packages.asStateFlow()

    private val _analyzing = MutableStateFlow(0)
    /** Number of pages currently being analysed (drives the progress indicator). */
    val analyzing: StateFlow<Int> = _analyzing.asStateFlow()

    private val _dupPrompt = MutableStateFlow<DupPrompt?>(null)
    /** The duplicate question waiting for the user, if any (shown as a dialog). */
    val dupPrompt: StateFlow<DupPrompt?> = _dupPrompt.asStateFlow()
    private var pendingStart: PendingStart? = null

    private class PendingStart(
        val ready: List<Pair<GrabPackage, GrabItem>>, val targets: List<GrabPackage>, val switchTab: Boolean,
        val questions: DupQuestions<Long>,
    )

    private var idGen = 0L
    private var pkgCounter = 0
    private val gate = Semaphore(4)
    private val mediaGate = Semaphore(2)

    /** Changes the Links tab and then lets the filters look at the items that finished resolving. */
    private fun mutate(f: (List<GrabPackage>) -> List<GrabPackage>) {
        _packages.update { GrabberPipeline.reconcile(f(it), pipelineConfig()) { ++idGen } }
    }

    private fun pipelineConfig() = PipelineConfig(
        filters = c.settings.current.filters,
        rules = c.settings.current.autoRules,
        date = java.time.LocalDate.now().toString(),
        categoryLabel = { cat -> str(categoryLabel(cat)) },
    )

    /** Extracts URLs from [text] and adds the new ones as a package. Returns the number of links added. */
    fun addText(text: String, packageName: String?, mediaMode: MediaMode? = null, deepAnalysis: Boolean? = null, silent: Boolean = false): Int {
        // Streaming links never go through the generic link analysis: they are read as metadata only.
        val streamLinks = app.grappin.streaming.StreamLinks.find(text)
        val streamAdded = if (streamLinks.isNotEmpty()) onStreamLinks(streamLinks) else 0
        val urls = UrlExtractor.extract(text).filterNot { app.grappin.streaming.StreamLinks.isStreamingUrl(it) }
        // The same link in another spelling (tracking parameters, trailing slash, another YouTube form) counts as known.
        val known = _packages.value.flatMap { p -> p.items.map { UrlNormalizer.normalize(it.url) } }.toHashSet()
        val room = Retention.grabberRoom(known.size)
        val fresh = urls.filter { known.add(UrlNormalizer.normalize(it)) }.take(room)
        if (fresh.isEmpty()) {
            if (streamLinks.isNotEmpty()) return streamAdded
            messages.tryEmit(str(if (urls.isEmpty()) R.string.grabber_no_links else if (room == 0) R.string.grabber_full else R.string.grabber_all_known, Retention.GRABBER_MAX_ITEMS))
            return 0
        }
        val st = c.settings.current
        val override = when (mediaMode) {
            null -> null
            MediaMode.VIDEO -> MediaPreset.forHeight(st.mediaMaxHeight)
            MediaMode.AUDIO -> MediaPreset.AUDIO_MP3
            MediaMode.CUSTOM -> MediaPreset.CUSTOM
        }
        val items = fresh.map { u ->
            GrabItem(
                id = ++idGen, url = u, fileName = app.grappin.util.FileNames.fromUrl(u),
                presetOverride = override, deepOverride = deepAnalysis,
                // A shared link that is about to play must not be started as a download by "start as soon as analysed".
                autoStart = if (silent) false else null,
            )
        }
        val custom = packageName?.trim().orEmpty()
        val name = custom.ifBlank { str(R.string.grabber_package_default, ++pkgCounter) }
        mutate { it + GrabPackage(++idGen, name, items, userNamed = custom.isNotEmpty()) }
        if (!silent) { messages.tryEmit(str(R.string.grabber_added, items.size)); haptics.tryEmit(Haptic.ADD) }
        items.forEach { resolve(it) }
        if (!silent) openReview()
        return items.size + streamAdded
    }

    private sealed interface PluginOutcome {
        data object Handled : PluginOutcome
        data class Fallback(val note: String?, val signIn: app.grappin.accounts.SignInOffer? = null) : PluginOutcome
    }

    /** Resolves [item]; when it turns out to be a web page and deep analysis is on, expands it (see [analyzePage]). */
    private fun resolve(item: GrabItem, allowDeep: Boolean = true, allowPlugin: Boolean = true) {
        if (RemoteUrls.isRemote(item.url)) { scope.launch { resolveRemote(item) }; return }
        scope.launch {
            val settings = c.settings.current
            val deepOn = item.deepOverride ?: settings.deepAnalysis
            var pluginNote: String? = null
            var pluginSignIn: app.grappin.accounts.SignInOffer? = null
            val plugin = if (allowPlugin) PluginRegistry.find(item.url, settings.disabledPlugins) else null
            if (plugin != null) {
                when (val out = runPlugin(item, plugin, settings)) {
                    PluginOutcome.Handled -> return@launch // handled by the module
                    is PluginOutcome.Fallback -> { pluginNote = out.note; pluginSignIn = out.signIn }
                }
            }
            val r = gate.withPermit { c.resolver.resolve(item.url, item.headers) }
            val pageLike = r.online && PageAnalyzer.isPageLike(r.mimeType, item.url)
            // Not a direct file: let the media module (yt-dlp) have a go before the generic page analysis.
            if (allowPlugin && plugin == null && pageLike && settings.ytdlpOtherSites && deepOn) {
                val generic = PluginRegistry.genericPageModule(settings.disabledPlugins)
                if (generic != null) {
                    when (val out = runPlugin(item, generic, settings)) {
                        PluginOutcome.Handled -> return@launch
                        is PluginOutcome.Fallback -> if (out.note != null) { pluginNote = out.note; pluginSignIn = out.signIn }
                    }
                }
            }
            val deep = allowDeep && deepOn && pageLike
            updateItem(item.id) {
                it.copy(
                    fileName = r.fileName, size = r.size, mimeType = r.mimeType, resolving = deep,
                    online = r.online, acceptRanges = r.acceptRanges, error = r.error,
                    analyzing = deep, note = pluginNote, signIn = pluginSignIn, checksum = r.checksum ?: it.checksum,
                    category = if (it.category == FileCategory.OTHER) FileCategory.classify(r.fileName, r.mimeType) else it.category,
                )
            }
            if (deep) analyzePage(item, settings.crawlDepth)
        }
    }

    /**
     * An ftp:// ftps:// sftp:// link: size, name and online check on the server; a link to a folder lists it and becomes a
     * package (sub-folders only when the setting is on).
     */
    private suspend fun resolveRemote(item: GrabItem) {
        val st = c.settings.current
        if (c.remote.sendsPlainPassword(item.url)) warnPlainFtp()
        when (val r = gate.withPermit { c.remote.resolve(item.url, st.ftpSubfolders) }) {
            is RemoteResolution.File -> updateItem(item.id) {
                val name = FileNames.sanitize(r.name)
                it.copy(
                    fileName = name, size = r.size, mimeType = null, resolving = false, online = true, error = null,
                    acceptRanges = r.resumable && r.size > 0, category = FileCategory.classify(name),
                )
            }
            is RemoteResolution.Failed -> updateItem(item.id) { it.copy(resolving = false, online = false, error = remoteErrorText(r)) }
            is RemoteResolution.Directory -> {
                val files = r.tree.files.take(Retention.grabberRoom(_packages.value.sumOf { it.items.size }).coerceAtLeast(1))
                if (files.isEmpty()) {
                    updateItem(item.id) { it.copy(resolving = false, online = false, error = str(R.string.ftp_empty_folder)) }
                    return
                }
                val newItems = files.map { f ->
                    val name = FileNames.sanitize(f.name)
                    GrabItem(
                        id = ++idGen, url = r.url.format(path = f.remotePath), fileName = name, size = f.size,
                        category = FileCategory.classify(name), resolving = false, online = true,
                        acceptRanges = r.resumable && f.size > 0, relDir = f.relativeDir.ifEmpty { null },
                        source = LinkSource.PAGE, pageTitle = r.name,
                    )
                }
                val origin = _packages.value.firstOrNull { p -> p.items.any { it.id == item.id } }
                val name = if (origin?.userNamed == true) origin.name else FileNames.sanitize(r.name)
                mutate { l ->
                    l.map { p -> p.copy(items = p.items.filter { it.id != item.id }) }.filter { it.items.isNotEmpty() } +
                        GrabPackage(++idGen, name, newItems, userNamed = origin?.userNamed == true)
                }
                messages.tryEmit(str(R.string.grabber_added, newItems.size))
                if (r.tree.truncated) messages.tryEmit(str(R.string.ftp_truncated, RemotePackager.MAX_ENTRIES))
                else if (r.tree.depthLimited) messages.tryEmit(str(R.string.ftp_depth_limited, RemotePackager.MAX_DEPTH))
            }
        }
    }

    private fun remoteErrorText(f: RemoteResolution.Failed): String = when (f.failure) {
        RemoteFailure.NOT_FOUND -> str(R.string.ftp_err_not_found)
        RemoteFailure.LOGIN -> str(R.string.ftp_err_login)
        RemoteFailure.HOST_KEY_NEW -> str(R.string.ftp_err_host_new)
        RemoteFailure.HOST_KEY_CHANGED -> str(R.string.ftp_err_host_changed)
        RemoteFailure.CERTIFICATE -> str(R.string.ftp_err_cert)
        RemoteFailure.INVALID_LINK -> str(R.string.dl_err_invalid_link)
        RemoteFailure.OTHER -> if (f.message.isBlank()) f.message else str(R.string.ftp_err_server, f.message)
    }

    /**
     * Runs a site module on [item]. Returns [PluginOutcome.Handled] when the module handled the link (items added,
     * or the link marked not downloadable); otherwise [PluginOutcome.Fallback] with the note to show while falling
     * back to the generic path.
     */
    private suspend fun runPlugin(item: GrabItem, plugin: SitePlugin, settings: AppSettings): PluginOutcome {
        updateItem(item.id) { it.copy(resolving = true, analyzing = true, note = null, signIn = null, error = null) }
        _analyzing.update { it + 1 }
        val ctx = PluginContext(c.client, settings.optionsOf(plugin.id), PluginStrings { id, args -> str(id, *args) }, c.ytdlp, c.cookies)
        val result = try {
            if (plugin.id == app.grappin.engine.plugins.YtDlpPlugin.ID) mediaGate.withPermit { plugin.resolve(item.url, ctx) }
            else plugin.resolve(item.url, ctx)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            PluginResult.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            _analyzing.update { it - 1 }
        }
        when (result) {
            is PluginResult.Unsupported -> {
                updateItem(item.id) {
                    it.copy(resolving = false, analyzing = false, online = false, downloadable = false, checked = false, note = result.reason, error = null)
                }
                return PluginOutcome.Handled
            }
            PluginResult.NotHandled -> return PluginOutcome.Fallback(null)
            is PluginResult.Failed -> return PluginOutcome.Fallback(str(R.string.plugin_failed_fallback, plugin.displayName, result.error), result.signIn)
            is PluginResult.Found -> {
                if (result.items.isEmpty()) return PluginOutcome.Fallback(str(R.string.plugin_failed_fallback, plugin.displayName, str(R.string.grabber_no_files_on_page)))
                val defaults = item.presetOverride ?: settings.defaultPreset
                val newItems = result.items.map { f ->
                    val isMedia = f.media != null
                    val probe = f.downloadable && f.size < 0 && !isMedia
                    GrabItem(
                        id = ++idGen, url = f.url, fileName = f.fileName, size = f.size, category = f.category,
                        resolving = probe, online = f.downloadable && (f.size >= 0 || isMedia), error = f.error, note = f.note,
                        headers = f.headers, downloadable = f.downloadable, checked = f.downloadable,
                        media = f.media, preset = defaults,
                        source = if (result.items.size > 1) LinkSource.PLAYLIST else item.source,
                        pageTitle = result.title.ifBlank { null },
                        sourceUrl = if (isMedia) null else item.url, sourceKey = f.key,
                    )
                }
                val origin = _packages.value.firstOrNull { p -> p.items.any { it.id == item.id } }
                val name = if (origin?.userNamed == true) origin.name else result.title.ifBlank { plugin.displayName }
                mutate { l ->
                    l.map { p -> p.copy(items = p.items.filter { it.id != item.id }) }.filter { it.items.isNotEmpty() } +
                        GrabPackage(++idGen, name, newItems, userNamed = origin?.userNamed == true)
                }
                messages.tryEmit(str(R.string.grabber_added, newItems.size))
                result.note?.let { messages.tryEmit(it) }
                newItems.filter { it.resolving }.forEach { probeItem(it) }
                return PluginOutcome.Handled
            }
        }
    }

    /** Size / online check of a module-provided item; keeps the module's file name. */
    private fun probeItem(item: GrabItem) {
        scope.launch {
            val r = gate.withPermit { c.resolver.resolve(item.url, item.headers) }
            updateItem(item.id) {
                it.copy(
                    size = r.size, mimeType = r.mimeType, resolving = false, online = r.online,
                    acceptRanges = r.acceptRanges, error = r.error, checksum = r.checksum ?: it.checksum,
                )
            }
        }
    }

    private suspend fun analyzePage(item: GrabItem, depth: Int) {
        _analyzing.update { it + 1 }
        val result = try {
            c.analyzer.analyze(item.url, depth)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            _analyzing.update { it - 1 }
        }
        val known = _packages.value.flatMap { p -> p.items.map { UrlNormalizer.normalize(it.url) } }.toHashSet()
        known.add(UrlNormalizer.normalize(item.url))
        val fresh = result?.items?.filter { known.add(UrlNormalizer.normalize(it.url)) }.orEmpty()
            .take(Retention.grabberRoom(known.size).coerceAtLeast(1))
        if (result == null || fresh.isEmpty()) {
            // Nothing usable: keep the page itself, as before, with a note.
            updateItem(item.id) { it.copy(resolving = false, analyzing = false, note = str(R.string.grabber_no_files_on_page)) }
            return
        }
        val imageCount = fresh.count { it.category == FileCategory.IMAGE }
        val newItems = fresh.map { f ->
            GrabItem(
                id = ++idGen, url = f.url, fileName = app.grappin.util.FileNames.fromUrl(f.url),
                category = f.category,
                checked = !(f.category == FileCategory.IMAGE && imageCount > 20),
                source = LinkSource.PAGE, pageTitle = result.title, sourceUrl = item.url,
            )
        }
        val origin = _packages.value.firstOrNull { p -> p.items.any { it.id == item.id } }
        val host = runCatching { java.net.URL(item.url).host }.getOrDefault("").ifBlank { item.url }
        val name = if (origin?.userNamed == true) origin.name else (result.title ?: host)
        mutate { l ->
            l.map { p -> p.copy(items = p.items.filter { it.id != item.id }) }.filter { it.items.isNotEmpty() } +
                GrabPackage(++idGen, name, newItems, userNamed = origin?.userNamed == true)
        }
        messages.tryEmit(str(R.string.grabber_added, newItems.size))
        newItems.forEach { resolve(it, allowDeep = false, allowPlugin = false) }
    }

    fun setChecked(itemId: Long, checked: Boolean) = updateItem(itemId) { it.copy(checked = checked && it.downloadable) }

    /** Checks / unchecks every item of the package whose category is in [categories] (all when empty). */
    fun setCheckedMany(packageId: Long, categories: Set<FileCategory>, checked: Boolean) {
        mutate { l ->
            l.map { p ->
                if (p.id != packageId) p
                else p.copy(items = p.items.map { if (!it.filtered && (categories.isEmpty() || it.category in categories)) it.copy(checked = checked && it.downloadable) else it })
            }
        }
    }

    private fun updateItem(id: Long, f: (GrabItem) -> GrabItem) {
        mutate { pkgs -> pkgs.map { p -> p.copy(items = p.items.map { if (it.id == id) f(it) else it }) } }
    }

    fun renamePackage(id: Long, name: String) {
        if (name.isBlank()) return
        mutate { l -> l.map { if (it.id == id) it.copy(name = name.trim()) else it } }
    }

    fun removeItem(id: Long) {
        mutate { l -> l.map { p -> p.copy(items = p.items.filter { it.id != id }) }.filter { it.items.isNotEmpty() } }
    }

    fun removePackage(id: Long) { mutate { l -> l.filter { it.id != id } } }

    /** Brings an item hidden by a filter back (the filters then leave it alone). */
    fun restoreFiltered(itemId: Long) = updateItem(itemId) { it.copy(filtered = false, filteredBy = null, filterExempt = true, evaluated = false) }

    fun restoreAllFiltered(packageId: Long) {
        mutate { l -> l.map { p -> if (p.id != packageId) p else p.copy(items = p.items.map { if (it.filtered) it.copy(filtered = false, filteredBy = null, filterExempt = true, evaluated = false) else it }) } }
    }

    fun clearGrabber() { _packages.value = emptyList() }

    fun retryResolve(id: Long) {
        val item = _packages.value.flatMap { it.items }.firstOrNull { it.id == id } ?: return
        updateItem(id) { it.copy(resolving = true, error = null, evaluated = false) }
        resolve(item)
    }

    /** Moves the online links of a package (or of every package when [packageId] is null) to the download list. */
    fun start(packageId: Long?, switchTab: Boolean = true, autoOnly: Boolean = false) {
        if (pendingStart != null) return // a duplicate question is still open
        val globalAuto = c.settings.current.autoStart
        val targets = _packages.value.filter { packageId == null || it.id == packageId }
        val ready = targets.flatMap { p ->
            p.items.filter { isReady(it) && (!autoOnly || (it.autoStart ?: globalAuto)) }.map { p to it }
        }
        if (ready.isEmpty()) { messages.tryEmit(str(R.string.grabber_nothing_to_start)); return }
        val dups = ready.filter { it.second.dup != null }
        val fixed = DupDecisions.fromPolicy(c.settings.current.duplicatePolicy)
        if (dups.isEmpty() || fixed != null) {
            commitStart(ready, targets, switchTab, dups.associate { (_, it) -> it.id to DupDecisions.decide(fixed ?: DupChoice.KEEP_BOTH, it.dup!!) }, !switchTab)
            return
        }
        // "Ask": one question per duplicate, with "apply to all" for the rest of the batch.
        pendingStart = PendingStart(ready, targets, switchTab, DupQuestions(dups.map { (_, it) -> it.id to it.dup!! }))
        publishDupPrompt()
    }

    private fun publishDupPrompt() {
        val ps = pendingStart
        val cur = ps?.questions?.current
        if (ps == null || cur == null) { _dupPrompt.value = null; return }
        val item = ps.ready.first { it.second.id == cur.first }.second
        _dupPrompt.value = DupPrompt(item.media?.title ?: item.fileName, cur.second.matches, ps.questions.remaining, cur.second.hasCompleted)
    }

    /** The user's answer to [dupPrompt]; with [applyToAll] the rest of the batch is answered the same way. */
    fun answerDuplicate(choice: DupChoice, applyToAll: Boolean) {
        val ps = pendingStart ?: return
        ps.questions.answer(choice, applyToAll)
        if (!ps.questions.finished) { publishDupPrompt(); return }
        pendingStart = null
        _dupPrompt.value = null
        commitStart(ps.ready, ps.targets, ps.switchTab, ps.questions.decisions, !ps.switchTab)
    }

    /** Inserts the downloads of [ready] (minus the skipped duplicates) and takes them out of the Links tab. */
    private fun commitStart(
        ready: List<Pair<GrabPackage, GrabItem>>, targets: List<GrabPackage>, switchTab: Boolean,
        decisions: Map<Long, DupDecision>, announce: Boolean,
    ) {
        val skipped = ready.count { decisions[it.second.id]?.choice == DupChoice.SKIP }
        val entities = ready.mapNotNull { (p, it) ->
            val d = decisions[it.id]
            if (d?.choice == DupChoice.SKIP) return@mapNotNull null
            val base = if (it.media != null) mediaEntity(p, it)
            else DownloadEntity(
                packageName = p.name, url = it.url, fileName = it.fileName, mimeType = it.mimeType,
                totalBytes = it.size, acceptRanges = it.acceptRanges, headers = HeaderCodec.encode(it.headers),
                checksum = it.checksum, sourceUrl = it.sourceUrl, sourceKey = it.sourceKey,
            )
            base.copy(
                priority = it.priority?.rank ?: base.priority, folder = remoteFolder(p, it), archivePassword = it.archivePassword, autoExtract = it.autoExtract,
                dupAction = when (d?.choice) { DupChoice.KEEP_BOTH -> DupAction.KEEP; DupChoice.OVERWRITE -> DupAction.REPLACE; else -> null },
                replacesIds = d?.let { DupDecisions.encodeIds(it.replaceIds) },
            )
        }
        val startedIds = ready.map { it.second.id }.toSet()
        if (skipped > 0) messages.tryEmit(application.resources.getQuantityString(R.plurals.dup_skipped, skipped, skipped))
        if (entities.isNotEmpty()) {
            scope.launch {
                val dao = c.db.downloadDao()
                val base = dao.maxPosition()
                val pbase = dao.maxPackagePosition()
                dao.insertPackages(entities.map { it.packageName }.distinct().mapIndexed { i, n -> PackageEntity(n, position = pbase + 1 + i) })
                dao.insertAll(entities.mapIndexed { i, e -> e.copy(position = base + 1 + i) })
                c.engine.kick()
            }
            haptics.tryEmit(Haptic.START)
            if (announce) messages.tryEmit(str(R.string.grabber_auto_started, entities.size))
        }
        mutate { l ->
            l.map { p -> if (targets.any { it.id == p.id }) p.copy(items = p.items.filter { it.id !in startedIds }) else p }
                .filter { it.items.isNotEmpty() }
        }
        if (switchTab && entities.isNotEmpty()) { showDownloadsTab(); closeReview() }
    }

    // ---- duplicates

    private val realFolders = app.grappin.dupes.RealFolders { c.fileStore.folderOf(it) }

    /** Every download that could be duplicated, in the shape the finder needs (re-emitted only when something relevant changed). */
    private fun knownDownloads() = combine(downloads, packageRows) { rows, pk ->
        val folders = pk.associate { it.name to it.folder }
        // A finished download whose file is no longer on the phone cannot be duplicated.
        rows.filter { !it.isRemoved }.map { d ->
            KnownDownload(
                id = d.id, url = d.url, fileName = d.fileName, sizeBytes = if (d.status == DownloadStatus.COMPLETED) d.totalBytes else -1L, // progress must not re-trigger the check
                status = d.status, dest = DupDestination.forRow(realFolders.of(d.savedUri), d.folder, folders[d.packageName], d.fileName, d.mimeType),
                mediaKey = d.mediaKey, isMedia = d.isMedia, savedUri = d.savedUri,
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** Sets [GrabItem.dup] on resolved links that duplicate a known download; the first time, also unchecks them as the policy says. */
    private suspend fun markDuplicates(pk: List<GrabPackage>, known: List<KnownDownload>, policy: app.grappin.data.DuplicatePolicy) {
        val settled = { i: GrabItem -> !i.resolving && !i.analyzing && i.downloadable }
        if (pk.none { p -> p.items.any(settled) }) return
        val folders = packageRows.value.associate { it.name to it.folder }
        val found = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val index = DuplicateFinder.Index(known)
            val out = HashMap<Long, DupInfo?>()
            for (p in pk) for (i in p.items) {
                if (!settled(i)) continue
                val cand = Candidate(
                    url = i.url, mediaKey = i.media?.key, fileName = i.media?.title ?: i.fileName, sizeBytes = if (i.media != null) -1 else i.size,
                    dest = DupDestination.forCandidate(i.folder, folders[p.name], i.media?.title ?: i.fileName, null),
                )
                val info = DuplicateFinder.find(cand, index) { k -> k.savedUri == null || c.fileStore.exists(k.savedUri) }
                if (info != i.dup || !i.dupChecked) out[i.id] = info
            }
            out
        }
        if (found.isEmpty()) return
        val uncheck = DupDecisions.uncheckByDefault(policy)
        mutate { l ->
            l.map { p ->
                p.copy(items = p.items.map { i ->
                    if (i.id !in found || !settled(i)) i
                    else {
                        val info = found[i.id]
                        i.copy(dup = info, dupChecked = true, checked = if (!i.dupChecked && info != null && uncheck) false else i.checked)
                    }
                })
            }
        }
    }

    /** Destination folder of an item: its own (rule) or the package's, plus the FTP / SFTP sub-folder it was found in. */
    private fun remoteFolder(p: GrabPackage, it: GrabItem): String? {
        val own = it.folder?.takeIf { f -> f.isNotBlank() }
        val rel = it.relDir?.takeIf { r -> r.isNotBlank() }
        // A folder linked on an FTP / SFTP server keeps its tree under the package (files at its top too): the sorting by kind is for
        // files that have no structure of their own. A single remote file is sorted like any other.
        if (rel == null) return own ?: if (it.pageTitle != null && RemoteUrls.isRemote(it.url)) p.name else null
        return (own ?: p.name) + "/" + rel
    }

    /** A link that can be started now. */
    private fun isReady(it: GrabItem) = it.checked && it.downloadable && it.online && !it.resolving && !it.filtered

    private fun mediaEntity(p: GrabPackage, it: GrabItem): DownloadEntity {
        // Where the file will go (see DownloadLayout): an item of a playlist lives in a folder of that playlist (the name the user gave the
        // package, else the playlist's own), any other in the folder of its channel.
        val layout = app.grappin.engine.media.LayoutHint(
            list = if (it.source == LinkSource.PLAYLIST) (if (p.userNamed) p.name else it.pageTitle ?: p.name).ifBlank { null } else null,
            channel = it.media?.uploader?.ifBlank { null },
        )
        val opts = c.settings.current.defaultMediaOptions().copy(preset = it.preset, customFormat = it.customFormat.trim(), layout = layout)
        return DownloadEntity(
            packageName = p.name, url = it.url, fileName = it.media?.title ?: it.fileName,
            kind = DownloadKind.MEDIA, ytdlpOptions = MediaOptionsCodec.toJson(opts), thumbnailUrl = it.media?.thumbnail,
            mediaKey = it.media?.key,
            publishedAt = it.media?.publishedAt?.epochMs, publishedPrecision = it.media?.publishedAt?.precision ?: 0,
        )
    }

    // ---- play now (Review page): plays the link without downloading it
    /** True when the link can be played from the network: a media found by the engine, or a direct audio / video file, resolved and not failed. */
    fun canPlay(it: GrabItem): Boolean =
        it.downloadable && it.online && !it.resolving && it.error == null &&
            (it.media != null || (PlayNowController.isWeb(it.url) && app.grappin.player.MediaKinds.of(it.fileName, it.mimeType) != null))

    /** The row's link as a streamed queue item (null when it cannot be played now). */
    private fun queueItemOf(p: GrabPackage, item: GrabItem): app.grappin.player.QueueItem? {
        if (!canPlay(item)) return null
        val m = item.media
        return if (m != null) {
            val audio = item.preset.audioOnly || item.category == FileCategory.AUDIO
            val ent = mediaEntity(p, item)
            val spec = app.grappin.player.StreamSpec(
                item.url, direct = false, prefetched = if (audio) m.audioStream else m.stream,
                keep = app.grappin.player.KeepTemplate(DownloadKind.MEDIA, p.name, ent.fileName, ent.ytdlpOptions, null, null, ent.thumbnailUrl, publishedAt = ent.publishedAt, publishedPrecision = ent.publishedPrecision),
            )
            app.grappin.player.QueueItem.streamed(spec, m.title, m.uploader.orEmpty(), if (audio) app.grappin.player.MediaKind.AUDIO else app.grappin.player.MediaKind.VIDEO, m.thumbnail)
        } else {
            val kind = app.grappin.player.MediaKinds.of(item.fileName, item.mimeType) ?: return null
            val spec = app.grappin.player.StreamSpec(
                item.url, direct = true, headers = item.headers,
                keep = app.grappin.player.KeepTemplate(DownloadKind.FILE, p.name, item.fileName, null, HeaderCodec.encode(item.headers), item.mimeType, null),
            )
            app.grappin.player.QueueItem.streamed(spec, app.grappin.player.MediaKinds.displayTitle(item.fileName), p.name, kind, null)
        }
    }

    /**
     * ▶ of a link of the package: it plays, then the playable links below it in the order of the package (sound with sound, videos with videos); the
     * package is a displayed list, so nothing else follows it when it ends.
     */
    fun playItem(itemId: Long) {
        val (p, item) = _packages.value.firstNotNullOfOrNull { pkg -> pkg.items.firstOrNull { it.id == itemId }?.let { pkg to it } } ?: return
        val tapped = queueItemOf(p, item) ?: return
        // ▶ of the link already loaded: play / pause, as before (the queue is not started again from its beginning).
        val st = c.player.state.value
        if (st.loaded && st.location == tapped.location) { onPlay(listOf(tapped), 0, "", false); return }
        val queue = ArrayList<app.grappin.player.QueueItem>()
        val seen = hashSetOf(tapped.location)
        var start = 0
        for (other in p.items) {
            if (other.id == item.id) { start = queue.size; queue.add(tapped); continue }
            if (other.filtered) continue
            // The same link twice in the package is queued once (one id per address in the player).
            queueItemOf(p, other)?.takeIf { it.kind == tapped.kind && seen.add(it.location) }?.let { queue.add(it) }
        }
        if (queue.size <= 1) { onPlay(listOf(tapped), 0, "", false); return }
        onPlay(queue, start, p.name, true)
    }

    // ---- media choices (grabber)
    fun setPreset(itemId: Long, preset: MediaPreset) = updateItem(itemId) { it.copy(preset = preset) }
    fun setCustomFormat(itemId: Long, format: String) = updateItem(itemId) { it.copy(customFormat = format) }
    fun setPresetAll(packageId: Long, preset: MediaPreset) {
        mutate { l -> l.map { p -> if (p.id != packageId) p else p.copy(items = p.items.map { if (it.media != null) it.copy(preset = preset) else it }) } }
    }

    init {
        // Flag the links that duplicate a download (badge, unchecked by default) as soon as they are resolved.
        scope.launch {
            combine(_packages, knownDownloads(), c.settings.flow.map { it.duplicatePolicy }.distinctUntilChanged()) { pk, known, pol -> Triple(pk, known, pol) }
                .conflate()
                .collect { (pk, known, pol) -> markDuplicates(pk, known, pol) }
        }
        // "Start downloads as soon as links are analysed": once nothing is being checked any more, start what is ready.
        scope.launch {
            combine(_packages, _analyzing, c.settings.flow.map { it.autoStart }.distinctUntilChanged()) { pk, an, auto ->
                val busy = an > 0 || pk.any { p -> p.items.any { it.resolving || it.analyzing } }
                // An automatic rule can force "start" or "don't start" for a link, whatever the global setting says.
                val ready = pk.any { p -> p.items.any { isReady(it) && (it.autoStart ?: auto) } }
                !busy && ready
            }.distinctUntilChanged().collectLatest { go ->
                if (go) {
                    delay(700) // let late results of the same paste settle
                    start(null, switchTab = false, autoOnly = true)
                }
            }
        }
    }
}

package com.linkgrabber.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.linkgrabber.app.LinkGrabberApp
import com.linkgrabber.app.R
import com.linkgrabber.app.data.AppSettings
import com.linkgrabber.app.data.DownloadEntity
import com.linkgrabber.app.data.DownloadKind
import com.linkgrabber.app.engine.media.MediaOptionsCodec
import com.linkgrabber.app.engine.media.MediaPreset
import com.linkgrabber.app.engine.media.YtDlpState
import com.linkgrabber.app.engine.plugins.PluginMedia
import com.linkgrabber.app.engine.FileCategory
import com.linkgrabber.app.engine.PageAnalyzer
import com.linkgrabber.app.engine.plugins.HeaderCodec
import com.linkgrabber.app.engine.plugins.PluginContext
import com.linkgrabber.app.engine.plugins.PluginRegistry
import com.linkgrabber.app.engine.plugins.PluginResult
import com.linkgrabber.app.engine.plugins.PluginStrings
import com.linkgrabber.app.engine.plugins.SitePlugin
import com.linkgrabber.app.util.UrlExtractor
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class GrabItem(
    val id: Long,
    val url: String,
    val fileName: String,
    val size: Long = -1,
    val mimeType: String? = null,
    val resolving: Boolean = true,
    val online: Boolean = false,
    val acceptRanges: Boolean = false,
    val error: String? = null,
    val category: FileCategory = FileCategory.OTHER,
    val checked: Boolean = true,
    /** True while the page behind this link is being analysed. */
    val analyzing: Boolean = false,
    val note: String? = null,
    /** Extra request headers required by the source (site module). */
    val headers: Map<String, String> = emptyMap(),
    /** False for items a site module lists but that cannot be downloaded (always unchecked). */
    val downloadable: Boolean = true,
    /** Set for yt-dlp media items (downloaded by yt-dlp, not over plain HTTP). */
    val media: PluginMedia? = null,
    val preset: MediaPreset = MediaPreset.BEST_VIDEO,
    /** yt-dlp format selector used when [preset] is CUSTOM. */
    val customFormat: String = "",
)

data class GrabPackage(val id: Long, val name: String, val items: List<GrabItem>, val userNamed: Boolean = false)

enum class Tab { GRABBER, DOWNLOADS, SETTINGS }

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as LinkGrabberApp).container

    val downloads: StateFlow<List<DownloadEntity>> =
        c.db.downloadDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val speeds = c.engine.speeds
    val waitingNetwork = c.engine.waitingForNetwork
    val settings: StateFlow<AppSettings> = c.settings.flow
    val mediaProgress = c.engine.media
    val ytdlpState = c.ytdlp.state
    val ytdlpUpdate = c.ytdlp.update

    private val _packages = MutableStateFlow<List<GrabPackage>>(emptyList())
    val packages: StateFlow<List<GrabPackage>> = _packages.asStateFlow()

    private val _tab = MutableStateFlow(Tab.GRABBER)
    val tab: StateFlow<Tab> = _tab.asStateFlow()

    /** One-shot user messages (snackbar). */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private val _analyzing = MutableStateFlow(0)
    /** Number of pages currently being analysed (drives the progress indicator). */
    val analyzing: StateFlow<Int> = _analyzing.asStateFlow()

    private var idGen = 0L
    private var pkgCounter = 0
    private val gate = Semaphore(4)
    private val mediaGate = Semaphore(2)

    init {
        // Surface an initialisation failure of yt-dlp once, as a message.
        viewModelScope.launch {
            val st = c.ytdlp.state.first { it !is YtDlpState.Initializing }
            if (st is YtDlpState.Failed) messages.tryEmit(str(R.string.ytdlp_init_failed, st.message))
        }
    }

    fun selectTab(t: Tab) { _tab.value = t }

    /** Extracts URLs from [text] and adds the new ones as a package. Returns the number of links added. */
    fun addText(text: String, packageName: String?): Int {
        val urls = UrlExtractor.extract(text)
        val known = _packages.value.flatMap { p -> p.items.map { it.url } }.toSet()
        val fresh = urls.filter { it !in known }
        if (fresh.isEmpty()) {
            messages.tryEmit(str(if (urls.isEmpty()) R.string.grabber_no_links else R.string.grabber_all_known))
            return 0
        }
        val items = fresh.map { u ->
            GrabItem(id = ++idGen, url = u, fileName = com.linkgrabber.app.util.FileNames.fromUrl(u))
        }
        val custom = packageName?.trim().orEmpty()
        val name = custom.ifBlank { str(R.string.grabber_package_default, ++pkgCounter) }
        _packages.update { it + GrabPackage(++idGen, name, items, userNamed = custom.isNotEmpty()) }
        messages.tryEmit(str(R.string.grabber_added, items.size))
        items.forEach { resolve(it) }
        return items.size
    }

    private sealed interface PluginOutcome {
        data object Handled : PluginOutcome
        data class Fallback(val note: String?) : PluginOutcome
    }

    /** Resolves [item]; when it turns out to be a web page and deep analysis is on, expands it (see [analyzePage]). */
    private fun resolve(item: GrabItem, allowDeep: Boolean = true, allowPlugin: Boolean = true) {
        viewModelScope.launch {
            val settings = c.settings.current
            var pluginNote: String? = null
            val plugin = if (allowPlugin) PluginRegistry.find(item.url, settings.disabledPlugins) else null
            if (plugin != null) {
                when (val out = runPlugin(item, plugin, settings)) {
                    PluginOutcome.Handled -> return@launch // handled by the module
                    is PluginOutcome.Fallback -> pluginNote = out.note
                }
            }
            val r = gate.withPermit { c.resolver.resolve(item.url, item.headers) }
            val pageLike = r.online && PageAnalyzer.isPageLike(r.mimeType, item.url)
            // Not a direct file: let the media module (yt-dlp) have a go before the generic page analysis.
            if (allowPlugin && plugin == null && pageLike && settings.ytdlpOtherSites) {
                val generic = PluginRegistry.genericPageModule(settings.disabledPlugins)
                if (generic != null) {
                    when (val out = runPlugin(item, generic, settings)) {
                        PluginOutcome.Handled -> return@launch
                        is PluginOutcome.Fallback -> if (out.note != null) pluginNote = out.note
                    }
                }
            }
            val deep = allowDeep && settings.deepAnalysis && pageLike
            updateItem(item.id) {
                it.copy(
                    fileName = r.fileName, size = r.size, mimeType = r.mimeType, resolving = deep,
                    online = r.online, acceptRanges = r.acceptRanges, error = r.error,
                    analyzing = deep, note = pluginNote,
                    category = if (it.category == FileCategory.OTHER) FileCategory.classify(r.fileName, r.mimeType) else it.category,
                )
            }
            if (deep) analyzePage(item, settings.crawlDepth)
        }
    }

    /**
     * Runs a site module on [item]. Returns [PluginOutcome.Handled] when the module handled the link (items added,
     * or the link marked not downloadable); otherwise [PluginOutcome.Fallback] with the note to show while falling
     * back to the generic path.
     */
    private suspend fun runPlugin(item: GrabItem, plugin: SitePlugin, settings: AppSettings): PluginOutcome {
        updateItem(item.id) { it.copy(resolving = true, analyzing = true, note = null, error = null) }
        _analyzing.update { it + 1 }
        val ctx = PluginContext(c.client, settings.optionsOf(plugin.id), PluginStrings { id, args -> str(id, *args) }, c.ytdlp)
        val result = try {
            if (plugin.id == com.linkgrabber.app.engine.plugins.YtDlpPlugin.ID) mediaGate.withPermit { plugin.resolve(item.url, ctx) }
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
            is PluginResult.Failed -> return PluginOutcome.Fallback(str(R.string.plugin_failed_fallback, plugin.displayName, result.error))
            is PluginResult.Found -> {
                if (result.items.isEmpty()) return PluginOutcome.Fallback(str(R.string.plugin_failed_fallback, plugin.displayName, str(R.string.grabber_no_files_on_page)))
                val defaults = settings.defaultPreset
                val newItems = result.items.map { f ->
                    val isMedia = f.media != null
                    val probe = f.downloadable && f.size < 0 && !isMedia
                    GrabItem(
                        id = ++idGen, url = f.url, fileName = f.fileName, size = f.size, category = f.category,
                        resolving = probe, online = f.downloadable && (f.size >= 0 || isMedia), error = f.error, note = f.note,
                        headers = f.headers, downloadable = f.downloadable, checked = f.downloadable,
                        media = f.media, preset = defaults,
                    )
                }
                val origin = _packages.value.firstOrNull { p -> p.items.any { it.id == item.id } }
                val name = if (origin?.userNamed == true) origin.name else result.title.ifBlank { plugin.displayName }
                _packages.update { l ->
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
        viewModelScope.launch {
            val r = gate.withPermit { c.resolver.resolve(item.url, item.headers) }
            updateItem(item.id) {
                it.copy(
                    size = r.size, mimeType = r.mimeType, resolving = false, online = r.online,
                    acceptRanges = r.acceptRanges, error = r.error,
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
        val known = _packages.value.flatMap { p -> p.items.map { it.url } }.toSet()
        val fresh = result?.items?.filter { it.url !in known && it.url != item.url }.orEmpty()
        if (result == null || fresh.isEmpty()) {
            // Nothing usable: keep the page itself, as before, with a note.
            updateItem(item.id) { it.copy(resolving = false, analyzing = false, note = str(R.string.grabber_no_files_on_page)) }
            return
        }
        val imageCount = fresh.count { it.category == FileCategory.IMAGE }
        val newItems = fresh.map { f ->
            GrabItem(
                id = ++idGen, url = f.url, fileName = com.linkgrabber.app.util.FileNames.fromUrl(f.url),
                category = f.category,
                checked = !(f.category == FileCategory.IMAGE && imageCount > 20),
            )
        }
        val origin = _packages.value.firstOrNull { p -> p.items.any { it.id == item.id } }
        val host = runCatching { java.net.URL(item.url).host }.getOrDefault("").ifBlank { item.url }
        val name = if (origin?.userNamed == true) origin.name else (result.title ?: host)
        _packages.update { l ->
            l.map { p -> p.copy(items = p.items.filter { it.id != item.id }) }.filter { it.items.isNotEmpty() } +
                GrabPackage(++idGen, name, newItems, userNamed = origin?.userNamed == true)
        }
        messages.tryEmit(str(R.string.grabber_added, newItems.size))
        newItems.forEach { resolve(it, allowDeep = false, allowPlugin = false) }
    }

    fun setChecked(itemId: Long, checked: Boolean) = updateItem(itemId) { it.copy(checked = checked && it.downloadable) }

    /** Checks / unchecks every item of the package whose category is in [categories] (all when empty). */
    fun setCheckedMany(packageId: Long, categories: Set<FileCategory>, checked: Boolean) {
        _packages.update { l ->
            l.map { p ->
                if (p.id != packageId) p
                else p.copy(items = p.items.map { if (categories.isEmpty() || it.category in categories) it.copy(checked = checked && it.downloadable) else it })
            }
        }
    }

    private fun updateItem(id: Long, f: (GrabItem) -> GrabItem) {
        _packages.update { pkgs -> pkgs.map { p -> p.copy(items = p.items.map { if (it.id == id) f(it) else it }) } }
    }

    fun renamePackage(id: Long, name: String) {
        if (name.isBlank()) return
        _packages.update { l -> l.map { if (it.id == id) it.copy(name = name.trim()) else it } }
    }

    fun removeItem(id: Long) {
        _packages.update { l -> l.map { p -> p.copy(items = p.items.filter { it.id != id }) }.filter { it.items.isNotEmpty() } }
    }

    fun removePackage(id: Long) { _packages.update { l -> l.filter { it.id != id } } }

    fun clearGrabber() { _packages.value = emptyList() }

    fun retryResolve(id: Long) {
        val item = _packages.value.flatMap { it.items }.firstOrNull { it.id == id } ?: return
        updateItem(id) { it.copy(resolving = true, error = null) }
        resolve(item)
    }

    /** Moves the online links of a package (or of every package when [packageId] is null) to the download list. */
    fun start(packageId: Long?) {
        val targets = _packages.value.filter { packageId == null || it.id == packageId }
        val entities = targets.flatMap { p ->
            p.items.filter { it.checked && it.downloadable && it.online && !it.resolving }.map {
                if (it.media != null) mediaEntity(p.name, it)
                else DownloadEntity(
                    packageName = p.name, url = it.url, fileName = it.fileName, mimeType = it.mimeType,
                    totalBytes = it.size, acceptRanges = it.acceptRanges, headers = HeaderCodec.encode(it.headers),
                )
            }
        }
        if (entities.isEmpty()) { messages.tryEmit(str(R.string.grabber_nothing_to_start)); return }
        val startedUrls = entities.map { it.url }.toSet()
        viewModelScope.launch {
            c.db.downloadDao().insertAll(entities)
            c.engine.kick()
        }
        _packages.update { l ->
            l.map { p -> if (targets.any { it.id == p.id }) p.copy(items = p.items.filter { it.url !in startedUrls }) else p }
                .filter { it.items.isNotEmpty() }
        }
        _tab.value = Tab.DOWNLOADS
    }

    private fun mediaEntity(pkg: String, it: GrabItem): DownloadEntity {
        val opts = c.settings.current.defaultMediaOptions().copy(preset = it.preset, customFormat = it.customFormat.trim())
        return DownloadEntity(
            packageName = pkg, url = it.url, fileName = it.media?.title ?: it.fileName,
            kind = DownloadKind.MEDIA, ytdlpOptions = MediaOptionsCodec.toJson(opts), thumbnailUrl = it.media?.thumbnail,
        )
    }

    // ---- media choices (grabber)
    fun setPreset(itemId: Long, preset: MediaPreset) = updateItem(itemId) { it.copy(preset = preset) }
    fun setCustomFormat(itemId: Long, format: String) = updateItem(itemId) { it.copy(customFormat = format) }
    fun setPresetAll(packageId: Long, preset: MediaPreset) {
        _packages.update { l -> l.map { p -> if (p.id != packageId) p else p.copy(items = p.items.map { if (it.media != null) it.copy(preset = preset) else it }) } }
    }

    // ---- yt-dlp
    fun updateYtDlp() = c.ytdlp.updateNow()

    // ---- downloads
    fun pause(id: Long) = c.engine.pause(id)
    fun resume(id: Long) = c.engine.resume(id)
    fun cancel(id: Long) = c.engine.cancel(id)
    fun retry(id: Long) = c.engine.retry(id)
    fun delete(id: Long, deleteFile: Boolean) = c.engine.delete(id, deleteFile)
    fun startAll() = c.engine.startAll()
    fun stopAll() = c.engine.stopAll()
    fun clearCompleted() = c.engine.clearCompleted()

    fun setPluginEnabled(id: String, enabled: Boolean) =
        updateSettings { it.copy(disabledPlugins = if (enabled) it.disabledPlugins - id else it.disabledPlugins + id) }

    fun setPluginOption(pluginId: String, key: String, value: String) =
        updateSettings { it.copy(pluginOptions = it.pluginOptions + ("$pluginId.$key" to value.trim())) }

    fun updateSettings(f: (AppSettings) -> AppSettings) = c.settings.update(f)

    private fun str(id: Int, vararg a: Any) = getApplication<Application>().getString(id, *a)
}

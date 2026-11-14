package app.grappin.ui

import app.grappin.R
import app.grappin.backup.BackupApply
import app.grappin.backup.BackupBuilder
import app.grappin.backup.BackupCodec
import app.grappin.backup.BackupError
import app.grappin.backup.BackupItem
import app.grappin.backup.BackupPackage
import app.grappin.backup.BackupParse
import app.grappin.backup.BackupQueue
import app.grappin.backup.ExistingPending
import app.grappin.backup.RestoreMode
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.engine.plugins.PluginRegistry
import app.grappin.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings > Backup: export / import of the settings and the pending queue, and the cache of the app. */
internal class BackupController(private val env: UiEnv) {
    private val application = env.app
    private val c = env.c
    private val scope = env.scope
    private val messages = env.messages
    private val haptics = env.haptics
    private fun str(id: Int, vararg a: Any) = env.str(id, *a)

    // ---- backup & restore
    private val _import = MutableStateFlow<ImportState?>(null)
    val importState: StateFlow<ImportState?> = _import.asStateFlow()
    fun dismissImport() { _import.value = null }

    /** Writes a backup to [uri] (chosen with the system file picker). */
    fun exportBackup(uri: android.net.Uri, includePasswords: Boolean, includeQueue: Boolean) {
        scope.launch {
            val msg = try {
                val queue = if (includeQueue) pendingQueue() else null
                val data = BackupBuilder.build(
                    c.settings.current, PluginRegistry.plugins.map { it.id }, includePasswords, queue,
                    java.time.Instant.now().toString(), app.grappin.BuildConfig.VERSION_NAME,
                )
                val text = BackupCodec.export(data)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    application.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                        ?: throw java.io.IOException("no output")
                }
                c.settings.update { it.copy(lastBackupAt = System.currentTimeMillis()) }
                str(R.string.backup_exported)
            } catch (e: Exception) {
                str(R.string.backup_export_failed, e.message ?: e.javaClass.simpleName)
            }
            messages.tryEmit(msg)
        }
    }

    private suspend fun pendingQueue(): BackupQueue {
        val dao = c.db.downloadDao()
        val items = dao.getAll().filter { it.status != DownloadStatus.COMPLETED }.sortedWith(compareBy({ it.position }, { it.id }))
        val names = items.map { it.packageName }.distinct()
        val rows = dao.getPackages().associateBy { it.name }
        return BackupQueue(
            names.map { n -> rows[n].let { BackupPackage(n, it?.priority ?: 2, it?.folder, it?.comment, it?.password) } },
            items.map {
                BackupItem(
                    it.packageName, it.url, it.fileName, it.mimeType, it.totalBytes, it.acceptRanges, it.headers,
                    if (it.isMedia) "MEDIA" else null, it.ytdlpOptions, it.thumbnailUrl, it.priority, it.checksum, it.folder, it.autoExtract, it.archivePassword,
                )
            },
        )
    }

    /** Reads and validates the file at [uri]; the result shows up in [importState]. */
    fun readBackup(uri: android.net.Uri) {
        scope.launch {
            val text = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    application.contentResolver.openInputStream(uri)?.use { ins ->
                        // Read at most the limit + 1 byte: a larger file is not a backup.
                        val out = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(16 * 1024)
                        while (out.size() <= MAX_BACKUP_BYTES) {
                            val n = ins.read(chunk)
                            if (n < 0) break
                            out.write(chunk, 0, n)
                        }
                        if (out.size() > MAX_BACKUP_BYTES) null else out.toString(Charsets.UTF_8.name())
                    } ?: ""
                }
            } catch (e: Exception) {
                _import.value = ImportState.Failed(str(R.string.backup_err_read)); return@launch
            }
            if (text == null) { _import.value = ImportState.Failed(str(R.string.backup_err_too_large)); return@launch }
            _import.value = when (val r = BackupCodec.parse(text)) {
                is BackupParse.Ok -> ImportState.Preview(r.data)
                is BackupParse.Invalid -> ImportState.Failed(backupErrorText(r))
            }
        }
    }

    private fun backupErrorText(r: BackupParse.Invalid): String = when (r.error) {
        BackupError.NOT_JSON -> str(R.string.backup_err_not_json)
        BackupError.WRONG_FORMAT -> str(R.string.backup_err_wrong_format)
        BackupError.BAD_VERSION -> str(R.string.backup_err_bad_version)
        BackupError.NEWER_VERSION -> str(R.string.backup_err_newer, r.detail.orEmpty())
        BackupError.BAD_SECTION -> str(R.string.backup_err_section, r.detail.orEmpty())
        BackupError.EMPTY -> str(R.string.backup_err_empty)
    }

    /** Applies the file shown in the import dialog. Imported queue items are added paused. */
    fun confirmImport(mode: RestoreMode) {
        val data = (_import.value as? ImportState.Preview)?.data ?: return
        _import.value = null
        scope.launch {
            c.settings.update { BackupApply.settings(it, data, mode) }
            var added = 0
            data.queue?.let { q ->
                val dao = c.db.downloadDao()
                val existing = dao.getAll().filter { it.status != DownloadStatus.COMPLETED }.map { ExistingPending(it.id, it.url) }
                val plan = BackupApply.planQueue(existing, q, mode)
                plan.removeIds.forEach { c.engine.delete(it, false) }
                if (plan.add.isNotEmpty()) {
                    val pbase = dao.maxPackagePosition()
                    val base = dao.maxPosition()
                    val byName = q.packages.associateBy { it.name }
                    dao.insertPackages(plan.add.map { it.packageName }.distinct().mapIndexed { i, n ->
                        val p = byName[n]
                        PackageEntity(n, p?.priority ?: 2, pbase + 1 + i, p?.folder, p?.password, p?.comment)
                    })
                    dao.insertAll(plan.add.mapIndexed { i, it ->
                        DownloadEntity(
                            packageName = it.packageName, url = it.url, fileName = it.fileName, mimeType = it.mimeType,
                            totalBytes = it.totalBytes, acceptRanges = it.acceptRanges, status = DownloadStatus.PAUSED,
                            headers = it.headers, kind = if (it.kind == "MEDIA") DownloadKind.MEDIA else null,
                            ytdlpOptions = it.ytdlpOptions, thumbnailUrl = it.thumbnailUrl, priority = it.priority, position = base + 1 + i,
                            checksum = it.checksum, folder = it.folder, autoExtract = it.autoExtract, archivePassword = it.archivePassword,
                        )
                    })
                    added = plan.add.size
                }
            }
            messages.tryEmit(str(R.string.backup_imported))
            if (added > 0) messages.tryEmit(str(R.string.backup_queue_added, added))
        }
    }

    // ---- storage used by the app's cache (Settings > Backup)
    private val _cacheBytes = MutableStateFlow<Long?>(null)
    val cacheBytes: StateFlow<Long?> = _cacheBytes.asStateFlow()
    fun refreshCacheSize() { scope.launch { _cacheBytes.value = c.housekeeper.cacheSize() } }

    /** Empties the cache; downloaded files and partial downloads that will resume are not touched. */
    fun clearCache() {
        scope.launch {
            val freed = c.housekeeper.clearCache() + runCatching { c.streamCache.clear() }.getOrDefault(0L)
            _cacheBytes.value = c.housekeeper.cacheSize()
            messages.tryEmit(str(R.string.st_cache_cleared, app.grappin.util.Format.size(freed)))
        }
    }
    private companion object { const val MAX_BACKUP_BYTES = 8 * 1024 * 1024 }
}

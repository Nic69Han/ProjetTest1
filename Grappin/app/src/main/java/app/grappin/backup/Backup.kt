package app.grappin.backup

import app.grappin.data.AppSettings
import app.grappin.data.DuplicatePolicy
import app.grappin.data.ExistsPolicy
import app.grappin.data.ThemeMode
import app.grappin.engine.media.DefaultAudioFormat
import app.grappin.engine.media.EngineChannel
import app.grappin.rules.AutoRule
import app.grappin.rules.FilterRule
import app.grappin.rules.RuleActions
import app.grappin.rules.RulesJson
import app.grappin.util.ArchivePasswords
import app.grappin.util.ScheduleSettings
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class RestoreMode { MERGE, REPLACE }

/** A package of the pending queue. The password is only present when the user chose to include passwords. */
data class BackupPackage(
    val name: String, val priority: Int = 2, val folder: String? = null, val comment: String? = null, val password: String? = null,
)

/** A pending download: where it comes from and how it was configured, never any file content or progress. */
data class BackupItem(
    val packageName: String, val url: String, val fileName: String, val mimeType: String? = null,
    val totalBytes: Long = -1, val acceptRanges: Boolean = false, val headers: String? = null,
    /** "MEDIA" for yt-dlp media downloads, else null. */
    val kind: String? = null, val ytdlpOptions: String? = null, val thumbnailUrl: String? = null,
    val priority: Int = 2, val checksum: String? = null, val folder: String? = null,
    val autoExtract: Boolean? = null, val archivePassword: String? = null,
)

data class BackupQueue(val packages: List<BackupPackage>, val items: List<BackupItem>)

/**
 * What a backup file holds. A null section was not in the file (and is left alone on import); [passwords] is null when
 * the user did not include them.
 */
data class BackupData(
    val createdAt: String = "",
    val appVersion: String = "",
    /** Validated entries of the "settings" section (see [SettingsJson]). */
    val settings: Map<String, Any>? = null,
    val schedule: ScheduleSettings? = null,
    val pluginsDisabled: Set<String>? = null,
    val pluginsEnabled: Set<String> = emptySet(),
    val pluginOptions: Map<String, String>? = null,
    val filters: List<FilterRule>? = null,
    val rules: List<AutoRule>? = null,
    val passwords: List<String>? = null,
    val queue: BackupQueue? = null,
)

/** What an import would bring in, for the preview ("12 settings, 3 rules, 2 filters..."). */
data class BackupPreview(
    val settings: Int, val rules: Int, val filters: Int, val hasSchedule: Boolean, val pluginToggles: Int,
    val passwords: Int, val queuePackages: Int, val queueItems: Int,
) {
    val isEmpty: Boolean get() = settings == 0 && rules == 0 && filters == 0 && !hasSchedule && pluginToggles == 0 && passwords == 0 && queueItems == 0
}

fun BackupData.preview() = BackupPreview(
    settings = settings?.size ?: 0, rules = rules?.size ?: 0, filters = filters?.size ?: 0, hasSchedule = schedule != null,
    pluginToggles = (pluginsDisabled?.size ?: 0) + pluginsEnabled.size + (pluginOptions?.size ?: 0), passwords = passwords?.size ?: 0,
    queuePackages = queue?.packages?.size ?: 0, queueItems = queue?.items?.size ?: 0,
)

enum class BackupError {
    /** Not JSON at all. */ NOT_JSON,
    /** JSON, but not a Grappin backup. */ WRONG_FORMAT,
    /** "version" missing or not a positive integer. */ BAD_VERSION,
    /** Written by a newer version of the app. */ NEWER_VERSION,
    /** A known section has the wrong type. */ BAD_SECTION,
    /** Valid, but contains nothing to import. */ EMPTY,
}

sealed interface BackupParse {
    data class Ok(val data: BackupData) : BackupParse
    /** [detail] is the section name for [BackupError.BAD_SECTION] and the version for [BackupError.NEWER_VERSION]. */
    data class Invalid(val error: BackupError, val detail: String? = null) : BackupParse
}

object BackupCodec {
    const val FORMAT = "grappin-backup"
    const val VERSION = 1

    fun export(d: BackupData): String {
        val o = JSONObject().put("format", FORMAT).put("version", VERSION)
        if (d.createdAt.isNotEmpty()) o.put("createdAt", d.createdAt)
        if (d.appVersion.isNotEmpty()) o.put("app", d.appVersion)
        d.settings?.let { o.put("settings", JSONObject(it)) }
        d.schedule?.let { o.put("scheduler", scheduleToJson(it)) }
        if (d.pluginsDisabled != null || d.pluginOptions != null) {
            o.put("plugins", JSONObject()
                .put("disabled", JSONArray(d.pluginsDisabled.orEmpty().sorted()))
                .put("enabled", JSONArray(d.pluginsEnabled.sorted()))
                .put("options", JSONObject(d.pluginOptions.orEmpty())))
        }
        d.filters?.let { o.put("filters", RulesJson.filtersToJson(it)) }
        d.rules?.let { o.put("rules", RulesJson.rulesToJson(it)) }
        d.passwords?.let { o.put("passwords", JSONArray(it)) }
        d.queue?.let { o.put("queue", queueToJson(it)) }
        return o.toString(2)
    }

    fun parse(text: String): BackupParse {
        val o = try {
            val t = text.trim().removePrefix("﻿")
            if (!t.startsWith("{")) return BackupParse.Invalid(BackupError.NOT_JSON)
            JSONObject(t)
        } catch (e: JSONException) {
            return BackupParse.Invalid(BackupError.NOT_JSON)
        }
        if (o.opt("format") != FORMAT) return BackupParse.Invalid(BackupError.WRONG_FORMAT)
        val v = o.opt("version")
        if (v !is Int && v !is Long) return BackupParse.Invalid(BackupError.BAD_VERSION)
        val version = (v as Number).toLong()
        if (version < 1) return BackupParse.Invalid(BackupError.BAD_VERSION)
        if (version > VERSION) return BackupParse.Invalid(BackupError.NEWER_VERSION, version.toString())

        fun bad(section: String) = BackupParse.Invalid(BackupError.BAD_SECTION, section)
        // A present section must have the right JSON type.
        fun obj(k: String): JSONObject? = if (o.has(k) && !o.isNull(k)) o.optJSONObject(k) else null
        fun arr(k: String): JSONArray? = if (o.has(k) && !o.isNull(k)) o.optJSONArray(k) else null
        for (k in listOf("settings", "scheduler", "plugins", "queue")) if (o.has(k) && !o.isNull(k) && obj(k) == null) return bad(k)
        for (k in listOf("filters", "rules", "passwords")) if (o.has(k) && !o.isNull(k) && arr(k) == null) return bad(k)

        val plugins = obj("plugins")
        if (plugins != null) {
            for (k in listOf("disabled", "enabled")) if (plugins.has(k) && plugins.optJSONArray(k) == null) return bad("plugins")
            if (plugins.has("options") && plugins.optJSONObject("options") == null) return bad("plugins")
        }
        val queue = obj("queue")
        if (queue != null) {
            for (k in listOf("packages", "items")) if (queue.has(k) && queue.optJSONArray(k) == null) return bad("queue")
        }
        val passwords = arr("passwords")
        if (passwords != null && (0 until passwords.length()).any { passwords.opt(it) !is String }) return bad("passwords")

        val data = BackupData(
            createdAt = o.optString("createdAt", ""), appVersion = o.optString("app", ""),
            settings = obj("settings")?.let { SettingsJson.validEntries(it) },
            schedule = obj("scheduler")?.let { scheduleFromJson(it) },
            pluginsDisabled = plugins?.let { stringSet(it.optJSONArray("disabled")) },
            pluginsEnabled = plugins?.let { stringSet(it.optJSONArray("enabled")) }.orEmpty(),
            pluginOptions = plugins?.let { p -> p.optJSONObject("options")?.let { stringMap(it) } ?: emptyMap() },
            filters = arr("filters")?.let { RulesJson.filtersFromJson(it) },
            rules = arr("rules")?.let { RulesJson.rulesFromJson(it) },
            passwords = passwords?.let { a -> (0 until a.length()).map { a.getString(it) } },
            queue = queue?.let { queueFromJson(it) },
        )
        if (data.preview().isEmpty) return BackupParse.Invalid(BackupError.EMPTY)
        return BackupParse.Ok(data)
    }

    private fun stringSet(a: JSONArray?): Set<String> =
        if (a == null) emptySet() else (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.takeIf { s -> s.isNotBlank() } }.toSet()

    private fun stringMap(o: JSONObject): Map<String, String> =
        o.keys().asSequence().mapNotNull { k -> (o.opt(k) as? String)?.let { k to it } }.toMap()

    private fun scheduleToJson(s: ScheduleSettings) = JSONObject()
        .put("startEnabled", s.startEnabled).put("startMinute", s.startMinute).put("startDays", s.startDays)
        .put("stopEnabled", s.stopEnabled).put("stopMinute", s.stopMinute).put("stopDays", s.stopDays).put("limitKb", s.limitKb)

    private fun scheduleFromJson(o: JSONObject): ScheduleSettings {
        val d = ScheduleSettings()
        fun int(k: String, def: Int) = (o.opt(k) as? Number)?.toInt() ?: def
        fun bool(k: String, def: Boolean) = (o.opt(k) as? Boolean) ?: def
        return ScheduleSettings(
            startEnabled = bool("startEnabled", d.startEnabled), startMinute = int("startMinute", d.startMinute).coerceIn(0, 1439),
            startDays = int("startDays", d.startDays) and app.grappin.util.Days.ALL,
            stopEnabled = bool("stopEnabled", d.stopEnabled), stopMinute = int("stopMinute", d.stopMinute).coerceIn(0, 1439),
            stopDays = int("stopDays", d.stopDays) and app.grappin.util.Days.ALL, limitKb = int("limitKb", d.limitKb).coerceAtLeast(0),
        )
    }

    private fun queueToJson(q: BackupQueue) = JSONObject()
        .put("packages", JSONArray().also { a ->
            q.packages.forEach { p ->
                a.put(JSONObject().put("name", p.name).put("priority", p.priority).apply {
                    p.folder?.let { put("folder", it) }; p.comment?.let { put("comment", it) }; p.password?.let { put("password", it) }
                })
            }
        })
        .put("items", JSONArray().also { a ->
            q.items.forEach { i ->
                a.put(JSONObject().put("package", i.packageName).put("url", app.grappin.remote.RemoteUrls.scrub(i.url)).put("fileName", i.fileName)
                    .put("totalBytes", i.totalBytes).put("acceptRanges", i.acceptRanges).put("priority", i.priority).apply {
                        i.mimeType?.let { put("mimeType", it) }; i.headers?.let { put("headers", it) }; i.kind?.let { put("kind", it) }
                        i.ytdlpOptions?.let { put("ytdlpOptions", it) }; i.thumbnailUrl?.let { put("thumbnailUrl", it) }
                        i.checksum?.let { put("checksum", it) }; i.folder?.let { put("folder", it) }
                        i.autoExtract?.let { put("autoExtract", it) }; i.archivePassword?.let { put("archivePassword", it) }
                    })
            }
        })

    private fun queueFromJson(o: JSONObject): BackupQueue {
        fun JSONObject.str(k: String) = (opt(k) as? String)
        val pkgs = ArrayList<BackupPackage>()
        o.optJSONArray("packages")?.let { a ->
            for (n in 0 until a.length()) {
                val p = a.optJSONObject(n) ?: continue
                val name = p.str("name")?.takeIf { it.isNotBlank() } ?: continue
                pkgs += BackupPackage(name, (p.opt("priority") as? Number)?.toInt()?.coerceIn(0, 3) ?: 2, p.str("folder"), p.str("comment"), p.str("password"))
            }
        }
        val items = ArrayList<BackupItem>()
        o.optJSONArray("items")?.let { a ->
            for (n in 0 until a.length()) {
                val i = a.optJSONObject(n) ?: continue
                val url = i.str("url")?.takeIf { it.startsWith("http://") || it.startsWith("https://") || app.grappin.remote.RemoteUrls.isRemote(it) } ?: continue // web and FTP / SFTP links come back (without any password)
                val pkg = i.str("package")?.takeIf { it.isNotBlank() } ?: continue
                items += BackupItem(
                    packageName = pkg, url = url, fileName = i.str("fileName")?.takeIf { it.isNotBlank() } ?: url.substringAfterLast('/').ifBlank { "download" },
                    mimeType = i.str("mimeType"), totalBytes = (i.opt("totalBytes") as? Number)?.toLong() ?: -1,
                    acceptRanges = (i.opt("acceptRanges") as? Boolean) ?: false, headers = i.str("headers"),
                    kind = i.str("kind")?.takeIf { it == "MEDIA" }, ytdlpOptions = i.str("ytdlpOptions"), thumbnailUrl = i.str("thumbnailUrl"),
                    priority = (i.opt("priority") as? Number)?.toInt()?.coerceIn(0, 3) ?: 2, checksum = i.str("checksum"), folder = i.str("folder"),
                    autoExtract = i.opt("autoExtract") as? Boolean, archivePassword = i.str("archivePassword"),
                )
            }
        }
        return BackupQueue(pkgs, items)
    }
}

/** The plain settings (everything that is a single value) as JSON; filters, rules, schedule, modules and passwords have their own sections. */
object SettingsJson {
    private val bools = listOf("wifiOnly", "autoExtract", "deleteArchiveAfterExtract", "autoStart", "deepAnalysis", "ytdlpOtherSites",
        "mediaAudioDefault", "mediaEmbedMetadata", "mediaLyrics", "mediaSubtitles", "mediaSponsorBlock", "mediaUseAria2c", "ytdlpAutoUpdate")
    private val ints = mapOf("maxParallel" to (1..10), "chunks" to (1..4), "speedLimitKb" to (0..Int.MAX_VALUE),
        "crawlDepth" to (0..2), "mediaMaxHeight" to (0..Int.MAX_VALUE))
    private val enums: Map<String, List<String>> = mapOf(
        "existsPolicy" to ExistsPolicy.entries.map { it.name }, "duplicatePolicy" to DuplicatePolicy.entries.map { it.name }, "themeMode" to ThemeMode.entries.map { it.name },
        "mediaAudioFormat" to DefaultAudioFormat.entries.map { it.name },
        "ytdlpChannel" to EngineChannel.entries.map { it.name },
    )
    private val strings = listOf("mediaSubtitleLangs")

    fun toEntries(s: AppSettings): Map<String, Any> = linkedMapOf<String, Any>(
        "maxParallel" to s.maxParallel, "chunks" to s.chunks, "wifiOnly" to s.wifiOnly, "speedLimitKb" to s.speedLimitKb,
        "autoExtract" to s.autoExtract, "deleteArchiveAfterExtract" to s.deleteArchiveAfterExtract, "existsPolicy" to s.existsPolicy.name, "duplicatePolicy" to s.duplicatePolicy.name,
        "autoStart" to s.autoStart, "themeMode" to s.themeMode.name, "deepAnalysis" to s.deepAnalysis, "crawlDepth" to s.crawlDepth,
        "ytdlpOtherSites" to s.ytdlpOtherSites, "mediaAudioDefault" to s.mediaAudioDefault, "mediaAudioFormat" to s.mediaAudioFormat.name,
        "mediaMaxHeight" to s.mediaMaxHeight, "mediaEmbedMetadata" to s.mediaEmbedMetadata, "mediaLyrics" to s.mediaLyrics, "mediaSubtitles" to s.mediaSubtitles,
        "mediaSubtitleLangs" to s.mediaSubtitleLangs, "mediaSponsorBlock" to s.mediaSponsorBlock, "mediaUseAria2c" to s.mediaUseAria2c,
        "ytdlpAutoUpdate" to s.ytdlpAutoUpdate, "ytdlpChannel" to s.ytdlpChannel.name,
    )

    /** Keeps the known keys whose value has the right type (numbers are clamped to the allowed range); everything else is dropped. */
    fun validEntries(o: JSONObject): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for (k in o.keys()) {
            val v = o.opt(k)
            when {
                k in bools -> if (v is Boolean) out[k] = v
                k in ints -> if (v is Number) out[k] = v.toLong().coerceIn(ints.getValue(k).first.toLong(), ints.getValue(k).last.toLong()).toInt()
                k in enums -> if (v is String && v in enums.getValue(k)) out[k] = v
                k in strings -> if (v is String) out[k] = v.take(200)
            }
        }
        return out
    }

    fun apply(base: AppSettings, e: Map<String, Any>): AppSettings {
        var s = base
        fun b(k: String) = e[k] as? Boolean
        fun i(k: String) = e[k] as? Int
        b("wifiOnly")?.let { s = s.copy(wifiOnly = it) }
        b("autoExtract")?.let { s = s.copy(autoExtract = it) }
        b("deleteArchiveAfterExtract")?.let { s = s.copy(deleteArchiveAfterExtract = it) }
        b("autoStart")?.let { s = s.copy(autoStart = it) }
        b("deepAnalysis")?.let { s = s.copy(deepAnalysis = it) }
        b("ytdlpOtherSites")?.let { s = s.copy(ytdlpOtherSites = it) }
        b("mediaAudioDefault")?.let { s = s.copy(mediaAudioDefault = it) }
        b("mediaEmbedMetadata")?.let { s = s.copy(mediaEmbedMetadata = it) }
        b("mediaLyrics")?.let { s = s.copy(mediaLyrics = it) }
        b("mediaSubtitles")?.let { s = s.copy(mediaSubtitles = it) }
        b("mediaSponsorBlock")?.let { s = s.copy(mediaSponsorBlock = it) }
        b("mediaUseAria2c")?.let { s = s.copy(mediaUseAria2c = it) }
        b("ytdlpAutoUpdate")?.let { s = s.copy(ytdlpAutoUpdate = it) }
        i("maxParallel")?.let { s = s.copy(maxParallel = it) }
        i("chunks")?.let { s = s.copy(chunks = it) }
        i("speedLimitKb")?.let { s = s.copy(speedLimitKb = it) }
        i("crawlDepth")?.let { s = s.copy(crawlDepth = it) }
        i("mediaMaxHeight")?.let { s = s.copy(mediaMaxHeight = it) }
        (e["existsPolicy"] as? String)?.let { n -> ExistsPolicy.entries.firstOrNull { it.name == n }?.let { p -> s = s.copy(existsPolicy = p) } }
        (e["duplicatePolicy"] as? String)?.let { n -> DuplicatePolicy.entries.firstOrNull { it.name == n }?.let { p -> s = s.copy(duplicatePolicy = p) } }
        (e["themeMode"] as? String)?.let { n -> ThemeMode.entries.firstOrNull { it.name == n }?.let { p -> s = s.copy(themeMode = p) } }
        (e["mediaAudioFormat"] as? String)?.let { n -> DefaultAudioFormat.entries.firstOrNull { it.name == n }?.let { p -> s = s.copy(mediaAudioFormat = p) } }
        (e["ytdlpChannel"] as? String)?.let { n -> EngineChannel.entries.firstOrNull { it.name == n }?.let { p -> s = s.copy(ytdlpChannel = p) } }
        (e["mediaSubtitleLangs"] as? String)?.let { s = s.copy(mediaSubtitleLangs = it) }
        return s
    }
}

/** Builds a backup from the current state. */
object BackupBuilder {
    /**
     * @param knownPluginIds ids of all modules, so a restore can tell "switched on" from "not mentioned".
     * @param includePasswords false removes every archive password: the password list, the packages' and files' passwords
     *   and the ones set by automatic rules.
     */
    fun build(
        s: AppSettings, knownPluginIds: Collection<String>, includePasswords: Boolean, queue: BackupQueue?,
        createdAt: String, appVersion: String,
    ): BackupData {
        val rules = if (includePasswords) s.autoRules else s.autoRules.map { r ->
            if (r.actions.archivePassword == null) r else r.copy(actions = r.actions.copy(archivePassword = null))
        }
        val q = queue?.let { qq ->
            if (includePasswords) qq
            else BackupQueue(qq.packages.map { it.copy(password = null) }, qq.items.map { it.copy(archivePassword = null) })
        }
        return BackupData(
            createdAt = createdAt, appVersion = appVersion,
            settings = SettingsJson.toEntries(s), schedule = s.schedule,
            pluginsDisabled = s.disabledPlugins, pluginsEnabled = knownPluginIds.filter { it !in s.disabledPlugins }.toSet(),
            pluginOptions = s.pluginOptions, filters = s.filters, rules = rules,
            passwords = if (includePasswords) ArchivePasswords.parseList(s.archivePasswords) else null,
            queue = q,
        )
    }
}

data class ExistingPending(val id: Long, val url: String)
data class QueuePlan(val removeIds: List<Long>, val add: List<BackupItem>, val skipped: Int)

object BackupApply {
    /** The settings after importing [d]; sections the file does not have are left as they are. */
    fun settings(current: AppSettings, d: BackupData, mode: RestoreMode): AppSettings {
        var s = current
        d.settings?.let { s = SettingsJson.apply(s, it) }
        d.schedule?.let { s = s.copy(schedule = it) }
        if (d.pluginsDisabled != null) {
            s = when (mode) {
                RestoreMode.REPLACE -> s.copy(disabledPlugins = d.pluginsDisabled)
                RestoreMode.MERGE -> s.copy(disabledPlugins = (s.disabledPlugins - d.pluginsEnabled) + d.pluginsDisabled)
            }
        }
        d.pluginOptions?.let { o ->
            s = s.copy(pluginOptions = if (mode == RestoreMode.REPLACE) o else s.pluginOptions + o)
        }
        d.filters?.let { f -> s = s.copy(filters = if (mode == RestoreMode.REPLACE) f else mergeById(s.filters, f) { it.id }) }
        d.rules?.let { r -> s = s.copy(autoRules = if (mode == RestoreMode.REPLACE) r else mergeById(s.autoRules, r) { it.id }) }
        d.passwords?.let { p ->
            val now = ArchivePasswords.parseList(s.archivePasswords)
            val merged = if (mode == RestoreMode.REPLACE) p else (now + p)
            s = s.copy(archivePasswords = merged.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n"))
        }
        return s
    }

    /** Existing entries stay as they are; imported ones with a new id are appended. */
    fun <T> mergeById(current: List<T>, imported: List<T>, id: (T) -> String): List<T> {
        val have = current.map(id).toMutableSet()
        return current + imported.filter { have.add(id(it)) }
    }

    /**
     * What to do with the pending queue. Merge adds the links that are not already pending; Replace removes everything
     * that is pending and adds the whole backup. A link appearing twice in the file is added once.
     */
    fun planQueue(existing: List<ExistingPending>, q: BackupQueue, mode: RestoreMode): QueuePlan {
        val seen = HashSet<String>()
        if (mode == RestoreMode.MERGE) existing.forEach { seen += it.url }
        val add = ArrayList<BackupItem>()
        var skipped = 0
        for (i in q.items) if (seen.add(i.url)) add += i else skipped++
        return QueuePlan(if (mode == RestoreMode.REPLACE) existing.map { it.id } else emptyList(), add, skipped)
    }
}

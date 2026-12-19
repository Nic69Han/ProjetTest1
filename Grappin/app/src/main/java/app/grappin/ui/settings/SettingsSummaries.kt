package app.grappin.ui.settings

import app.grappin.R
import app.grappin.data.AppSettings
import app.grappin.data.ThemeMode
import app.grappin.rules.RuleChecks
import app.grappin.stats.DayStat
import app.grappin.util.ScheduleSettings
import app.grappin.util.Scheduler
import java.time.LocalDate

/** A piece of a summary: resolved against the resources by the UI, so the builders below stay pure and testable. */
sealed interface Part {
    data class Lit(val text: String) : Part
    data class Res(val id: Int, val args: List<Any> = emptyList()) : Part
    data class Plural(val id: Int, val quantity: Int) : Part
    data class Date(val epochMs: Long) : Part
    data class Bytes(val bytes: Long) : Part
}

/** The grey text at the end of a row on the Settings home. */
data class Summary(val parts: List<Part>, val separator: String = " · ") {
    constructor(vararg parts: Part) : this(parts.toList())
}

private fun res(id: Int, vararg args: Any) = Part.Res(id, args.toList())

/** Live summaries of the Settings home rows, computed from the settings. */
object SettingsSummaries {
    /** "Continuous · 1×" / "1×" */
    fun player(p: app.grappin.player.PlayerPrefs) = Summary(
        listOfNotNull(
            if (p.continuous) res(R.string.sum_continuous) else null,
            Part.Lit(app.grappin.player.PlayerFormat.speed(p.defaultSpeed)),
        ),
    )

    /** "None" / "2 sites": the signed-in sites. */
    fun accounts(sites: Int) = if (sites <= 0) Summary(res(R.string.sum_accounts_none)) else Summary(Part.Plural(R.plurals.sum_accounts_n, sites))

    /** "🇫🇷 Français", or "⚙️ System language" while the system language is followed. */
    fun language(l: app.grappin.i18n.AppLanguage): Summary =
        l.label?.let { Summary(Part.Lit(it)) } ?: Summary(listOf(Part.Lit(l.flag), res(R.string.lang_system)), separator = " ")

    fun appearance(s: AppSettings) = Summary(res(when (s.themeMode) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    }))

    /** "3 · Wi‑Fi" / "3 · Any network". */
    fun downloads(s: AppSettings) = Summary(
        Part.Lit(s.maxParallel.toString()),
        res(if (s.wifiOnly) R.string.sum_wifi else R.string.sum_any_network),
    )

    /** "Music · Videos": the kinds of media of the phone that join the library; "Off" when none does. */
    fun sources(s: AppSettings): Summary {
        val p = s.phoneSources
        val on = listOfNotNull(
            if (p.music) res(R.string.lib_type_music) else null, if (p.videos) res(R.string.lib_type_videos) else null, if (p.photos) res(R.string.lib_type_photos) else null,
        )
        return if (on.isEmpty()) Summary(res(R.string.sum_sources_off)) else Summary(on)
    }

    /** "Keep 2 GB free": the guard threshold. */
    fun space(s: AppSettings) = Summary(res(R.string.sum_space, res(R.string.space_gb, s.keepFreeGb)))

    /** "Off", "23:00 → 07:00", or only one end when the other is off. */
    fun scheduler(sch: ScheduleSettings): Summary {
        val start = Scheduler.formatMinute(sch.startMinute)
        val stop = Scheduler.formatMinute(sch.stopMinute)
        return when {
            sch.startEnabled && sch.stopEnabled -> Summary(Part.Lit("$start → $stop"))
            sch.startEnabled -> Summary(res(R.string.sum_sched_from, start))
            sch.stopEnabled -> Summary(res(R.string.sum_sched_until, stop))
            else -> Summary(res(R.string.sum_off))
        }
    }

    /** Number of non-blank lines in the password list. */
    fun passwordCount(passwords: String) = passwords.lineSequence().count { it.isNotBlank() }

    /** "Auto · 4 passwords" / "Off". */
    fun archives(s: AppSettings): Summary {
        if (!s.autoExtract) return Summary(res(R.string.sum_off))
        val n = passwordCount(s.archivePasswords)
        return if (n == 0) Summary(res(R.string.sum_auto)) else Summary(res(R.string.sum_auto), Part.Plural(R.plurals.sum_passwords, n))
    }

    /** "On · depth 0" / "Off". */
    fun pages(s: AppSettings) =
        if (s.deepAnalysis) Summary(res(R.string.sum_on), res(R.string.sum_depth, s.crawlDepth)) else Summary(res(R.string.sum_off))

    fun activeFilters(s: AppSettings) = s.filters.count { it.enabled && RuleChecks.problem(it.conditions) == null }
    fun activeRules(s: AppSettings) = s.autoRules.count { it.enabled && RuleChecks.problem(it.conditions) == null }

    /** "2 active" (plural), "None" when there are none. */
    fun filters(s: AppSettings): Summary =
        activeFilters(s).let { if (it == 0) Summary(res(R.string.sum_none)) else Summary(Part.Plural(R.plurals.sum_filters_active, it)) }

    fun rules(s: AppSettings): Summary =
        activeRules(s).let { if (it == 0) Summary(res(R.string.sum_none)) else Summary(Part.Plural(R.plurals.sum_rules_active, it)) }

    /** "2 of 3": enabled modules among [moduleIds]. */
    fun siteModules(s: AppSettings, moduleIds: Collection<String>) =
        Summary(res(R.string.sum_x_of_y, moduleIds.count { s.pluginEnabled(it) }, moduleIds.size))

    /** "Video 1080p", "Video best", "Audio MP3"... */
    fun format(s: AppSettings): Summary {
        val detail: Part = if (s.mediaAudioDefault) res(when (s.mediaAudioFormat) {
            app.grappin.engine.media.DefaultAudioFormat.MP3 -> R.string.preset_short_mp3
            app.grappin.engine.media.DefaultAudioFormat.M4A -> R.string.preset_short_m4a
            app.grappin.engine.media.DefaultAudioFormat.ORIGINAL -> R.string.preset_short_original
        }) else if (s.mediaMaxHeight > 0) Part.Lit("${s.mediaMaxHeight}p") else res(R.string.settings_media_best_lower)
        return Summary(listOf(res(if (s.mediaAudioDefault) R.string.cat_audio else R.string.cat_video), detail), separator = " ")
    }

    /** "Off" / "Subtitles" / "SponsorBlock" / "Both". */
    fun mediaExtras(s: AppSettings) = Summary(res(when {
        s.mediaSubtitles && s.mediaSponsorBlock -> R.string.sum_both
        s.mediaSubtitles -> R.string.st_subtitles
        s.mediaSponsorBlock -> R.string.st_sponsorblock
        else -> R.string.sum_off
    }))

    /** Bytes downloaded in the calendar month of [today] (up to today). */
    fun monthBytes(rows: List<DayStat>, today: LocalDate): Long {
        val prefix = today.toString().substring(0, 7)
        val last = today.toString()
        return rows.filter { it.day.startsWith(prefix) && it.day <= last }.sumOf { it.bytes }
    }

    /** "12.4 GB this month" / "No data". */
    fun stats(rows: List<DayStat>, today: LocalDate): Summary {
        val b = monthBytes(rows, today)
        return if (b <= 0) Summary(res(R.string.sum_stats_none)) else Summary(res(R.string.sum_stats_month, Part.Bytes(b)))
    }

    /** "Last: never" / "Last: 11/8/26". */
    fun backup(s: AppSettings) =
        if (s.lastBackupAt <= 0) Summary(res(R.string.sum_backup_never)) else Summary(res(R.string.sum_backup_last, Part.Date(s.lastBackupAt)))

    fun about() = Summary(res(R.string.sum_about))
}

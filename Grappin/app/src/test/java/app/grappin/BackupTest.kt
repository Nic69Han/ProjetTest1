package app.grappin

import app.grappin.backup.BackupApply
import app.grappin.backup.BackupBuilder
import app.grappin.backup.BackupCodec
import app.grappin.backup.BackupData
import app.grappin.backup.BackupError
import app.grappin.backup.BackupItem
import app.grappin.backup.BackupPackage
import app.grappin.backup.BackupParse
import app.grappin.backup.BackupQueue
import app.grappin.backup.ExistingPending
import app.grappin.backup.RestoreMode
import app.grappin.backup.SettingsJson
import app.grappin.backup.preview
import app.grappin.data.AppSettings
import app.grappin.data.ExistsPolicy
import app.grappin.data.ThemeMode
import app.grappin.engine.FileCategory
import app.grappin.engine.media.DefaultAudioFormat
import app.grappin.engine.media.MediaPreset
import app.grappin.rules.AutoRule
import app.grappin.rules.Condition
import app.grappin.rules.FilterAction
import app.grappin.rules.FilterRule
import app.grappin.rules.NameMatch
import app.grappin.rules.RuleActions
import app.grappin.rules.TextMatch
import app.grappin.util.Days
import app.grappin.util.Priority
import app.grappin.util.ScheduleSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private val filter = FilterRule("f1", "No txt", true, FilterAction.IGNORE, listOf(Condition.Name(NameMatch.EXTENSIONS, "txt, nfo")))
    private val filter2 = FilterRule("f2", "Tiny", false, FilterAction.ACCEPT, listOf(Condition.Size(null, 1024), Condition.Category(setOf(FileCategory.IMAGE))))
    private val rule = AutoRule("r1", "Music", true, listOf(Condition.Host(TextMatch.CONTAINS, "soundcloud.com")),
        RuleActions(packageName = "Music {date}", mediaPreset = MediaPreset.AUDIO_MP3, archivePassword = "rule-secret", priority = Priority.HIGH))

    private val custom = AppSettings(
        maxParallel = 6, chunks = 4, wifiOnly = true, speedLimitKb = 500, autoExtract = true, archivePasswords = "alpha\nbeta",
        deleteArchiveAfterExtract = true, existsPolicy = ExistsPolicy.SKIP, autoStart = true,
        schedule = ScheduleSettings(true, 23 * 60, Days.ALL and 0b0011111, true, 6 * 60 + 30, Days.ALL, 800),
        themeMode = ThemeMode.DARK, deepAnalysis = false, crawlDepth = 2, disabledPlugins = setOf("soundcloud"),
        pluginOptions = mapOf("someplugin.key" to "value"), ytdlpOtherSites = false, mediaAudioDefault = true,
        mediaAudioFormat = DefaultAudioFormat.M4A, mediaMaxHeight = 720, mediaEmbedMetadata = false, mediaSubtitles = true,
        mediaSubtitleLangs = "fr,en", mediaSponsorBlock = true, mediaUseAria2c = true, ytdlpAutoUpdate = false, ytdlpChannel = app.grappin.engine.media.EngineChannel.NIGHTLY,
        filters = listOf(filter, filter2), autoRules = listOf(rule),
    )
    private val plugins = listOf("soundcloud", "ytdlp", "other")

    private fun export(s: AppSettings = custom, passwords: Boolean = true, queue: BackupQueue? = null) =
        BackupCodec.export(BackupBuilder.build(s, plugins, passwords, queue, "2026-11-05T10:00:00Z", "1.0.0"))

    private fun parse(text: String) = BackupCodec.parse(text)
    private fun ok(text: String) = (parse(text) as BackupParse.Ok).data
    private fun error(text: String) = (parse(text) as BackupParse.Invalid).error

    // ---------------------------------------------------------------- round trip
    @Test fun headerIsVersioned() {
        val o = JSONObject(export())
        assertEquals("grappin-backup", o.getString("format"))
        assertEquals(1, o.getInt("version"))
    }

    @Test fun fullRoundTripRestoresEverything() {
        val data = ok(export())
        val restored = BackupApply.settings(AppSettings(), data, RestoreMode.REPLACE)
        assertEquals(custom, restored)
    }

    @Test fun roundTripOnADifferentDeviceKeepsTheBackupValues() {
        val other = AppSettings(maxParallel = 2, filters = listOf(FilterRule("zzz", "old", true, FilterAction.IGNORE, emptyList())), archivePasswords = "old")
        val restored = BackupApply.settings(other, ok(export()), RestoreMode.REPLACE)
        assertEquals(custom, restored) // replace = exactly what the file says
    }

    @Test fun exportIsStableJsonThatParsesBackToTheSameData() {
        val d1 = ok(export())
        val d2 = ok(BackupCodec.export(d1))
        assertEquals(d1, d2)
    }

    @Test fun settingsEntriesCountMatchesThePreview() {
        val p = ok(export()).preview()
        assertEquals(23, p.settings)
        assertEquals(2, p.filters); assertEquals(1, p.rules); assertTrue(p.hasSchedule); assertEquals(2, p.passwords)
        assertEquals(4, p.pluginToggles) // soundcloud off, ytdlp + other on, one module option
    }

    // ---------------------------------------------------------------- passwords
    @Test fun passwordsAreLeftOutByDefaultEverywhere() {
        val queue = BackupQueue(listOf(BackupPackage("P", password = "pkg-secret")), listOf(BackupItem("P", "https://a.test/x.zip", "x.zip", archivePassword = "item-secret")))
        val text = export(passwords = false, queue = queue)
        for (secret in listOf("alpha", "beta", "rule-secret", "pkg-secret", "item-secret")) assertFalse("$secret leaked", text.contains(secret))
        val d = ok(text)
        assertNull(d.passwords)
        assertNull(d.rules!!.single().actions.archivePassword)
        assertEquals("Music {date}", d.rules!!.single().actions.packageName) // the rest of the rule is intact
        assertNull(d.queue!!.packages.single().password); assertNull(d.queue!!.items.single().archivePassword)
    }

    @Test fun passwordsAreWrittenInPlainTextWhenIncluded() {
        val text = export(passwords = true)
        assertTrue(text.contains("alpha") && text.contains("rule-secret"))
        assertEquals(listOf("alpha", "beta"), ok(text).passwords)
    }

    @Test fun restoringWithoutPasswordsKeepsTheCurrentOnes() {
        val d = ok(export(passwords = false))
        val s = BackupApply.settings(custom.copy(archivePasswords = "mine"), d, RestoreMode.REPLACE)
        assertEquals("mine", s.archivePasswords)
    }

    // ---------------------------------------------------------------- invalid input
    @Test fun rejectsFilesThatAreNotBackups() {
        assertEquals(BackupError.NOT_JSON, error(""))
        assertEquals(BackupError.NOT_JSON, error("hello"))
        assertEquals(BackupError.NOT_JSON, error("[1,2,3]"))
        assertEquals(BackupError.NOT_JSON, error("{\"format\": \"grappin-backup\", \"version\": 1")) // truncated
        assertEquals(BackupError.WRONG_FORMAT, error("{}"))
        assertEquals(BackupError.WRONG_FORMAT, error("""{"format":"other-app","version":1,"settings":{"chunks":2}}"""))
        assertEquals(BackupError.WRONG_FORMAT, error("""{"version":1,"settings":{"chunks":2}}"""))
    }

    @Test fun rejectsBadAndNewerVersions() {
        assertEquals(BackupError.BAD_VERSION, error("""{"format":"grappin-backup","settings":{"chunks":2}}"""))
        assertEquals(BackupError.BAD_VERSION, error("""{"format":"grappin-backup","version":"1","settings":{"chunks":2}}"""))
        assertEquals(BackupError.BAD_VERSION, error("""{"format":"grappin-backup","version":0,"settings":{"chunks":2}}"""))
        assertEquals(BackupError.BAD_VERSION, error("""{"format":"grappin-backup","version":1.5,"settings":{"chunks":2}}"""))
        val newer = parse("""{"format":"grappin-backup","version":2,"settings":{"chunks":2}}""") as BackupParse.Invalid
        assertEquals(BackupError.NEWER_VERSION, newer.error); assertEquals("2", newer.detail)
    }

    @Test fun rejectsSectionsOfTheWrongType() {
        fun bad(body: String, section: String) {
            val r = parse("""{"format":"grappin-backup","version":1,$body}""") as BackupParse.Invalid
            assertEquals(body, BackupError.BAD_SECTION, r.error); assertEquals(section, r.detail)
        }
        bad(""""settings":[1]""", "settings")
        bad(""""settings":"x"""", "settings")
        bad(""""scheduler":5""", "scheduler")
        bad(""""filters":{}""", "filters")
        bad(""""rules":"nope"""", "rules")
        bad(""""passwords":["ok", 3]""", "passwords")
        bad(""""plugins":{"disabled":"x"}""", "plugins")
        bad(""""queue":{"items":{}}""", "queue")
    }

    @Test fun aValidFileWithNothingInItIsRejected() {
        assertEquals(BackupError.EMPTY, error("""{"format":"grappin-backup","version":1}"""))
        assertEquals(BackupError.EMPTY, error("""{"format":"grappin-backup","version":1,"settings":{"unknownKey":1},"filters":[]}"""))
    }

    @Test fun invalidValuesInsideSettingsAreDroppedOrClamped() {
        val d = ok("""{"format":"grappin-backup","version":1,"settings":{"maxParallel":99,"chunks":"four","wifiOnly":"yes","themeMode":"PURPLE","existsPolicy":"SKIP","crawlDepth":-3,"bogus":1,"mediaSubtitleLangs":"fr"}}""")
        assertEquals(mapOf("maxParallel" to 10, "existsPolicy" to "SKIP", "crawlDepth" to 0, "mediaSubtitleLangs" to "fr"), d.settings)
        val s = SettingsJson.apply(AppSettings(), d.settings!!)
        assertEquals(10, s.maxParallel); assertEquals(2, s.chunks); assertFalse(s.wifiOnly); assertEquals(ThemeMode.SYSTEM, s.themeMode)
    }

    @Test fun unknownExtraFieldsAreIgnored() {
        val d = ok("""{"format":"grappin-backup","version":1,"futureThing":{"a":1},"settings":{"chunks":3,"newSetting":true}}""")
        assertEquals(mapOf("chunks" to 3), d.settings)
    }

    @Test fun anInvalidRegexInAnImportedRuleIsKeptAsIs() {
        val d = ok("""{"format":"grappin-backup","version":1,"filters":[{"id":"x","name":"bad","enabled":true,"action":"IGNORE","conditions":[{"type":"url","pattern":"(("}]}]}""")
        assertEquals(Condition.UrlRegex("(("), d.filters!!.single().conditions.single()) // the rule engine turns it off, the editor shows the error
    }

    @Test fun byteOrderMarkIsTolerated() {
        assertTrue(parse("﻿" + export()) is BackupParse.Ok)
    }

    // ---------------------------------------------------------------- merge / replace
    @Test fun mergeKeepsExistingEntriesAndAppendsNewOnes() {
        val current = AppSettings(
            filters = listOf(FilterRule("f1", "my own version", false, FilterAction.IGNORE, listOf(Condition.UrlRegex("x"))), FilterRule("mine", "mine", true, FilterAction.IGNORE, emptyList())),
            autoRules = emptyList(), archivePasswords = "beta\ngamma",
        )
        val s = BackupApply.settings(current, ok(export()), RestoreMode.MERGE)
        assertEquals(listOf("f1", "mine", "f2"), s.filters.map { it.id })
        assertEquals("my own version", s.filters[0].name) // same id: the existing rule wins
        assertEquals(listOf("r1"), s.autoRules.map { it.id })
        assertEquals("beta\ngamma\nalpha", s.archivePasswords) // union, no duplicates, existing first
    }

    @Test fun replaceDropsWhatIsNotInTheBackup() {
        val current = AppSettings(filters = listOf(FilterRule("mine", "mine", true, FilterAction.IGNORE, emptyList())), archivePasswords = "gamma")
        val s = BackupApply.settings(current, ok(export()), RestoreMode.REPLACE)
        assertEquals(listOf("f1", "f2"), s.filters.map { it.id }); assertEquals("alpha\nbeta", s.archivePasswords)
    }

    @Test fun pluginTogglesMergeAndReplace() {
        val d = BackupData(pluginsDisabled = setOf("soundcloud"), pluginsEnabled = setOf("ytdlp"), pluginOptions = mapOf("a.k" to "1"), settings = mapOf("chunks" to 3))
        val current = AppSettings(disabledPlugins = setOf("ytdlp", "other"), pluginOptions = mapOf("b.k" to "2"))
        val merged = BackupApply.settings(current, d, RestoreMode.MERGE)
        assertEquals(setOf("other", "soundcloud"), merged.disabledPlugins) // ytdlp switched on again, "other" untouched
        assertEquals(mapOf("b.k" to "2", "a.k" to "1"), merged.pluginOptions)
        val replaced = BackupApply.settings(current, d, RestoreMode.REPLACE)
        assertEquals(setOf("soundcloud"), replaced.disabledPlugins); assertEquals(mapOf("a.k" to "1"), replaced.pluginOptions)
    }

    @Test fun sectionsMissingFromTheFileAreLeftAlone() {
        val d = ok("""{"format":"grappin-backup","version":1,"settings":{"chunks":3}}""")
        val current = AppSettings(filters = listOf(filter), autoRules = listOf(rule), archivePasswords = "keep", disabledPlugins = setOf("x"))
        for (mode in RestoreMode.entries) {
            val s = BackupApply.settings(current, d, mode)
            assertEquals(3, s.chunks); assertEquals(listOf(filter), s.filters); assertEquals(listOf(rule), s.autoRules)
            assertEquals("keep", s.archivePasswords); assertEquals(setOf("x"), s.disabledPlugins)
        }
    }

    // ---------------------------------------------------------------- pending queue
    private val queue = BackupQueue(
        listOf(BackupPackage("Pack", 1, "Folder", "note", "pw")),
        listOf(
            BackupItem("Pack", "https://a.test/x.zip", "x.zip", "application/zip", 1000, true, "Referer: https://a.test", null, null, null, 1, "md5:ab", "Sub", true, "ipw"),
            BackupItem("Pack", "https://youtu.be/abc", "Title", kind = "MEDIA", ytdlpOptions = """{"preset":"AUDIO_MP3"}""", thumbnailUrl = "https://i.test/t.jpg"),
        ),
    )

    @Test fun queueRoundTrips() {
        val d = ok(export(queue = queue))
        assertEquals(queue, d.queue)
        assertEquals(1, d.preview().queuePackages); assertEquals(2, d.preview().queueItems)
    }

    @Test fun queueOnlyBringsBackWebLinks() {
        val text = """{"format":"grappin-backup","version":1,"queue":{"packages":[{"name":"P"},{"name":""}],"items":[
            {"package":"P","url":"file:///etc/passwd","fileName":"p"},{"package":"P","url":"javascript:alert(1)"},
            {"package":"P","url":"https://ok.test/a.bin"},{"url":"https://nopackage.test/a"},{"package":"P"}, 7]}}"""
        val q = ok(text).queue!!
        assertEquals(listOf("P"), q.packages.map { it.name })
        assertEquals(listOf("https://ok.test/a.bin"), q.items.map { it.url })
        assertEquals("a.bin", q.items[0].fileName)
    }

    @Test fun queuePlanMergeSkipsLinksAlreadyPending() {
        val plan = BackupApply.planQueue(listOf(ExistingPending(5, "https://a.test/x.zip")), queue, RestoreMode.MERGE)
        assertEquals(emptyList<Long>(), plan.removeIds)
        assertEquals(listOf("https://youtu.be/abc"), plan.add.map { it.url }); assertEquals(1, plan.skipped)
    }

    @Test fun queuePlanReplaceRemovesEverythingPendingAndAddsAll() {
        val plan = BackupApply.planQueue(listOf(ExistingPending(5, "https://a.test/x.zip"), ExistingPending(6, "https://z")), queue, RestoreMode.REPLACE)
        assertEquals(listOf(5L, 6L), plan.removeIds); assertEquals(2, plan.add.size); assertEquals(0, plan.skipped)
    }

    @Test fun queuePlanAddsADuplicateLinkOnlyOnce() {
        val dup = BackupQueue(emptyList(), listOf(queue.items[0], queue.items[0].copy(fileName = "again")))
        val plan = BackupApply.planQueue(emptyList(), dup, RestoreMode.MERGE)
        assertEquals(1, plan.add.size); assertEquals(1, plan.skipped)
    }

    @Test fun queueIsNotInTheFileUnlessAsked() {
        assertNull(ok(export(queue = null)).queue)
        assertFalse(export(queue = null).contains("\"queue\""))
    }

    @Test fun previewSumsUpTheSections() {
        val p = ok(export(queue = queue)).preview()
        assertEquals(1, p.rules); assertEquals(2, p.filters); assertEquals(2, p.queueItems)
        assertFalse(p.isEmpty)
    }

    @Test fun neverContainsCookiesOrAccounts() {
        // The backup is built section by section from the settings: signed-in sites' cookies are not part of it, by design.
        val o = org.json.JSONObject(export(passwords = true, queue = null))
        assertTrue(o.keys().asSequence().none { it.contains("cookie", true) || it.contains("account", true) })
        assertTrue(!export().contains("Cookie", ignoreCase = true) || !export().contains("oauth_token"))
    }
}

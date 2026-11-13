package app.grappin

import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaPreset
import app.grappin.rules.AutoRule
import app.grappin.rules.Condition
import app.grappin.rules.FilterAction
import app.grappin.rules.FilterRule
import app.grappin.rules.LinkSource
import app.grappin.rules.NameMatch
import app.grappin.rules.RuleActions
import app.grappin.rules.RulesJson
import app.grappin.rules.TextMatch
import app.grappin.util.Priority
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RulesJsonTest {
    private val conditions = listOf(
        Condition.Host(TextMatch.REGEX, "^a\\.b$"), Condition.Name(NameMatch.EXTENSIONS, "txt, nfo"),
        Condition.Category(setOf(FileCategory.IMAGE, FileCategory.AUDIO)), Condition.Size(10, null), Condition.Size(null, 99),
        Condition.UrlRegex("x+"), Condition.Source(setOf(LinkSource.PLAYLIST)),
    )

    @Test fun filtersRoundTrip() {
        val f = listOf(FilterRule("1", "Name", false, FilterAction.ACCEPT, conditions), FilterRule("2", "B", true, FilterAction.IGNORE, emptyList()))
        assertEquals(f, RulesJson.filtersFromJson(JSONArray(RulesJson.filtersToJson(f).toString())))
    }

    @Test fun rulesRoundTrip() {
        val r = listOf(
            AutoRule("1", "R", true, conditions, RuleActions("P {host}", "sub", "{n}-{name}", Priority.HIGHEST, "pw", true, false, MediaPreset.AUDIO_MP3)),
            AutoRule("2", "Q", false, emptyList(), RuleActions()),
        )
        assertEquals(r, RulesJson.rulesFromJson(JSONArray(RulesJson.rulesToJson(r).toString())))
    }

    @Test fun nullActionsStayNull() {
        val r = RulesJson.rulesFromJson(JSONArray(RulesJson.rulesToJson(listOf(AutoRule("1", "R", true, emptyList(), RuleActions(autoStart = false)))).toString())).single()
        assertNull(r.actions.autoExtract); assertNull(r.actions.packageName); assertEquals(false, r.actions.autoStart)
    }

    @Test fun garbageEntriesAreSkippedNotFatal() {
        val a = JSONArray("""[1, "x", {"id":"ok","name":"n","action":"NOPE","conditions":[{"type":"zzz"},{"type":"host","match":"WHAT","value":"v"},5]}]""")
        val f = RulesJson.filtersFromJson(a).single()
        assertEquals("ok", f.id)
        assertEquals(FilterAction.IGNORE, f.action) // unknown value -> default
        assertEquals(listOf<Condition>(Condition.Host(TextMatch.CONTAINS, "v")), f.conditions)
        assertEquals(emptyList<FilterRule>(), RulesJson.filtersFromJson(null))
        assertNull(RulesJson.parseArray("not json")); assertNull(RulesJson.parseArray(""))
    }
}

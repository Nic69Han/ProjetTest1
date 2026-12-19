package app.grappin

import app.grappin.update.CheckOutcome
import app.grappin.update.InstallState
import app.grappin.update.Release
import app.grappin.update.ReleaseAsset
import app.grappin.update.ReleaseNotes
import app.grappin.update.ReleaseParser
import app.grappin.update.Sha256File
import app.grappin.update.UpdateChecker
import app.grappin.update.UpdateFiles
import app.grappin.update.UpdateLogic
import app.grappin.update.UpdateVerdict
import app.grappin.update.Version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTest {
    private fun v(s: String) = Version.parse(s)!!

    // ------------------------------------------------------------------ versions

    @Test fun parsesVersions() {
        assertEquals(Version(1, 2, 3), Version.parse("v1.2.3"))
        assertEquals(Version(1, 2, 3), Version.parse(" 1.2.3 "))
        assertEquals(Version(1, 2, 0), Version.parse("1.2"))
        assertEquals(Version(1, 2, 3, "beta.1"), Version.parse("v1.2.3-beta.1"))
        assertEquals(Version(1, 2, 3), Version.parse("1.2.3+build.5"))
        assertNull(Version.parse("latest"))
        assertNull(Version.parse(""))
        assertNull(Version.parse(null))
        assertNull(Version.parse("1"))
        assertNull(Version.parse("1.2.3.4"))
        assertNull(Version.parse("v1.x.3"))
    }

    @Test fun comparesNumericallyNotAsText() {
        assertTrue(v("1.10.0") > v("1.9.9"))
        assertTrue(v("2.0.0") > v("1.99.99"))
        assertTrue(v("1.0.10") > v("1.0.9"))
        assertEquals(0, v("1.0.0").compareTo(v("v1.0.0")))
    }

    @Test fun preReleaseSortsBelowItsRelease() {
        assertTrue(v("1.2.0") > v("1.2.0-beta.1"))
        assertTrue(v("1.2.0-beta.2") > v("1.2.0-beta.1"))
        assertTrue(v("1.2.0-beta.10") > v("1.2.0-beta.2"))
        assertTrue(v("1.2.0-rc.1") > v("1.2.0-beta.9"))
        assertTrue(v("1.2.0-beta.1") > v("1.1.9"))
        assertTrue(v("1.2.0-beta.1.1") > v("1.2.0-beta.1"))
        assertTrue(v("1.2.0-1") < v("1.2.0-alpha"))
    }

    // ------------------------------------------------------------------ release JSON

    private val fixture = """
        {
          "url": "https://api.github.com/repos/Nic69Han/Grappin/releases/1",
          "html_url": "https://github.com/Nic69Han/Grappin/releases/tag/v1.2.0",
          "tag_name": "v1.2.0",
          "name": "Grappin 1.2.0",
          "draft": false,
          "prerelease": false,
          "body": "## What's new\r\n\r\n- Faster **downloads**\r\n- Fix for `FTP` [see](https://example.com)\r\n",
          "assets": [
            {"name": "Grappin-1.2.0.apk.sha256", "size": 90, "browser_download_url": "https://github.com/Nic69Han/Grappin/releases/download/v1.2.0/Grappin-1.2.0.apk.sha256"},
            {"name": "Grappin-1.2.0.apk", "size": 83886080, "browser_download_url": "https://github.com/Nic69Han/Grappin/releases/download/v1.2.0/Grappin-1.2.0.apk"}
          ]
        }
    """.trimIndent()

    @Test fun parsesAReleaseFixture() {
        val r = ReleaseParser.parse(fixture)!!
        assertEquals("v1.2.0", r.tag)
        assertEquals(Version(1, 2, 0), r.version)
        assertFalse(r.prerelease)
        assertEquals("Grappin-1.2.0.apk", r.apk.name)
        assertEquals(83886080L, r.apk.size)
        assertTrue(r.apk.url.endsWith("/v1.2.0/Grappin-1.2.0.apk"))
        assertEquals("Grappin-1.2.0.apk.sha256", r.sha256!!.name)
        assertTrue(r.notes.contains("Faster"))
    }

    @Test fun refusesDraftsBadTagsAndReleasesWithoutApk() {
        assertNull(ReleaseParser.parse(fixture.replace("\"draft\": false", "\"draft\": true")))
        assertNull(ReleaseParser.parse(fixture.replace("\"v1.2.0\"", "\"nightly\"")))
        assertNull(ReleaseParser.parse("""{"tag_name":"v1.2.0","assets":[]}"""))
        assertNull(ReleaseParser.parse("""{"tag_name":"v1.2.0"}"""))
        assertNull(ReleaseParser.parse("not json"))
        assertNull(ReleaseParser.parse(fixture.replace("https://github.com", "http://github.com")))
    }

    @Test fun prereleaseFlagComesFromGithubOrTheTag() {
        assertTrue(ReleaseParser.parse(fixture.replace("\"prerelease\": false", "\"prerelease\": true"))!!.prerelease)
        val beta = fixture.replace("v1.2.0\"", "v1.2.0-beta.1\"").replace("1.2.0.apk", "1.2.0-beta.1.apk")
        assertTrue(ReleaseParser.parse(beta)!!.prerelease)
    }

    @Test fun releaseJsonRoundTrips() {
        val r = ReleaseParser.parse(fixture)!!
        assertEquals(r, ReleaseParser.parse(ReleaseParser.toJson(r)))
    }

    @Test fun listSkipsUnusableReleases() {
        val list = "[" + fixture + "," + fixture.replace("\"draft\": false", "\"draft\": true") + ",{\"tag_name\":\"zzz\"}]"
        assertEquals(1, ReleaseParser.parseList(list).size)
        assertTrue(ReleaseParser.parseList("{}").isEmpty())
    }

    // ------------------------------------------------------------------ asset selection

    private fun asset(n: String) = ReleaseAsset(n, "https://x/$n", 1)

    @Test fun selectsTheApkAndItsChecksum() {
        val (apk, sha) = ReleaseParser.selectAssets(listOf(asset("notes.txt"), asset("Grappin-1.0.0.apk.sha256"), asset("Grappin-1.0.0.apk")), v("1.0.0"))!!
        assertEquals("Grappin-1.0.0.apk", apk.name)
        assertEquals("Grappin-1.0.0.apk.sha256", sha!!.name)
    }

    @Test fun selectionFallsBackToTheOnlyApkAndToAMissingChecksum() {
        val (apk, sha) = ReleaseParser.selectAssets(listOf(asset("app-arm64-v8a-release.apk")), v("1.0.0"))!!
        assertEquals("app-arm64-v8a-release.apk", apk.name)
        assertNull(sha)
        // Two APKs and none named after the version: ambiguous, nothing is picked.
        assertNull(ReleaseParser.selectAssets(listOf(asset("a.apk"), asset("b.apk")), v("1.0.0")))
        assertNull(ReleaseParser.selectAssets(listOf(asset("Grappin-1.0.0.apk.sha256")), v("1.0.0")))
    }

    // ------------------------------------------------------------------ sha256 file

    private val digest = "a".repeat(32) + "0123456789abcdef".repeat(2)

    @Test fun parsesSha256sumFormat() {
        assertEquals(digest, Sha256File.parse("$digest  Grappin-1.0.0.apk\n", "Grappin-1.0.0.apk"))
        assertEquals(digest, Sha256File.parse("$digest *Grappin-1.0.0.apk", "Grappin-1.0.0.apk"))
        assertEquals(digest, Sha256File.parse(digest.uppercase() + "\r\n"))
        assertEquals(digest, Sha256File.parse("﻿$digest  other-name.apk", "Grappin-1.0.0.apk"))
    }

    @Test fun picksTheLineOfTheRightFile() {
        val other = "b".repeat(64)
        assertEquals(digest, Sha256File.parse("$other  one.apk\n$digest  two.apk\n", "two.apk"))
    }

    @Test fun rejectsAnInvalidChecksumFile() {
        assertNull(Sha256File.parse(""))
        assertNull(Sha256File.parse("<html>Not found</html>"))
        assertNull(Sha256File.parse("abc123  Grappin.apk"))
        assertNull(Sha256File.parse("g".repeat(64)))
    }

    // ------------------------------------------------------------------ decisions

    @Test fun decidesNewerSameOlder() {
        assertEquals(UpdateVerdict.NEWER, UpdateLogic.decide(v("1.0.0"), v("1.0.1"), false, false))
        assertEquals(UpdateVerdict.SAME, UpdateLogic.decide(v("1.0.0"), v("1.0.0"), false, false))
        assertEquals(UpdateVerdict.OLDER, UpdateLogic.decide(v("1.1.0"), v("1.0.9"), false, false))
    }

    @Test fun prereleasesNeedTheBetaSetting() {
        assertEquals(UpdateVerdict.PRERELEASE_IGNORED, UpdateLogic.decide(v("1.0.0"), v("1.1.0-beta.1"), true, false))
        assertEquals(UpdateVerdict.PRERELEASE_IGNORED, UpdateLogic.decide(v("1.0.0"), v("1.1.0-beta.1"), false, false))
        assertEquals(UpdateVerdict.PRERELEASE_IGNORED, UpdateLogic.decide(v("1.0.0"), v("1.1.0"), true, false))
        assertEquals(UpdateVerdict.NEWER, UpdateLogic.decide(v("1.0.0"), v("1.1.0-beta.1"), true, true))
        // A beta of the version already installed is not newer than it.
        assertEquals(UpdateVerdict.OLDER, UpdateLogic.decide(v("1.1.0"), v("1.1.0-beta.1"), true, true))
    }

    private fun rel(version: String, pre: Boolean = false) =
        Release("v$version", v(version), pre, "", asset("Grappin-$version.apk"), asset("Grappin-$version.apk.sha256"))

    @Test fun picksTheNewestEligibleRelease() {
        val all = listOf(rel("1.0.5"), rel("1.2.0-beta.1", pre = true), rel("1.1.0"), rel("0.9.0"))
        assertEquals("1.1.0", UpdateLogic.pick(all, v("1.0.0"), beta = false)!!.version.toString())
        assertEquals("1.2.0-beta.1", UpdateLogic.pick(all, v("1.0.0"), beta = true)!!.version.toString())
        assertNull(UpdateLogic.pick(all, v("1.1.0"), beta = false))
        assertNull(UpdateLogic.pick(emptyList(), v("1.0.0"), beta = true))
    }

    // ------------------------------------------------------------------ channels

    @Test fun oldFormatPrefsNeverCarryAChoice() {
        // Every old install stored "betaUpdates" (false) on any settings save: it is not an explicit choice and is ignored.
        val legacy: Map<String, Any?> = mapOf("betaUpdates" to false, "appAutoUpdate" to true)
        assertNull(UpdateLogic.storedBetaChoice(legacy))
        assertEquals(true, UpdateLogic.storedBetaChoice(mapOf(UpdateLogic.BETA_CHOICE_KEY to true)))
        assertEquals(false, UpdateLogic.storedBetaChoice(mapOf(UpdateLogic.BETA_CHOICE_KEY to false)))
        assertNull(UpdateLogic.storedBetaChoice(mapOf(UpdateLogic.BETA_CHOICE_KEY to "yes")))
        // ... so a pre-release build upgraded from such prefs records beta on, a stable build records nothing and stays stable
        assertEquals(true, UpdateLogic.initialBetaChoice(UpdateLogic.storedBetaChoice(legacy), v("1.1.0-beta.1")))
        assertNull(UpdateLogic.initialBetaChoice(UpdateLogic.storedBetaChoice(legacy), v("1.0.0")))
        assertFalse(UpdateLogic.effectiveBeta(UpdateLogic.storedBetaChoice(legacy)))
    }

    @Test fun aPrereleaseBuildRecordsBetaOnceAndAnExplicitChoiceIsNeverOverwritten() {
        assertEquals(true, UpdateLogic.initialBetaChoice(null, v("1.1.0-rc.2")))
        assertEquals(true, UpdateLogic.initialBetaChoice(null, v("1.1.0-alpha.1")))
        assertNull(UpdateLogic.initialBetaChoice(false, v("1.1.0-beta.1")))   // the tester turned it off: respected
        assertNull(UpdateLogic.initialBetaChoice(true, v("1.1.0-beta.1")))    // already recorded
        assertNull(UpdateLogic.initialBetaChoice(null, null))
    }

    @Test fun betaChoiceSticksWhenTheStableReleaseIsInstalled() {
        // beta build runs once: choice recorded (true). The user then installs 1.1.0: the stored choice is still true, no new write.
        val stored = UpdateLogic.initialBetaChoice(null, v("1.1.0-rc.2"))
        assertTrue(UpdateLogic.effectiveBeta(stored))
        assertNull(UpdateLogic.initialBetaChoice(stored, v("1.1.0")))
        assertTrue(UpdateLogic.effectiveBeta(stored))
        // a stable-only user without a choice stays on stable
        assertFalse(UpdateLogic.effectiveBeta(UpdateLogic.initialBetaChoice(null, v("1.0.0"))))
    }

    @Test fun onlyAToggleOfTheSwitchWritesTheChoice() {
        assertNull(UpdateLogic.betaChoiceToStore(previous = false, new = false))   // another setting saved
        assertNull(UpdateLogic.betaChoiceToStore(previous = true, new = true))
        assertEquals(true, UpdateLogic.betaChoiceToStore(previous = false, new = true))
        assertEquals(false, UpdateLogic.betaChoiceToStore(previous = true, new = false))
    }

    @Test fun theStableReleaseSheetTellsABetaUserTheyStayOnBeta() {
        assertTrue(UpdateLogic.staysOnBetaNote(candidatePrerelease = false, beta = true))
        assertFalse(UpdateLogic.staysOnBetaNote(candidatePrerelease = true, beta = true))
        assertFalse(UpdateLogic.staysOnBetaNote(candidatePrerelease = false, beta = false))
    }

    @Test fun aBetaUserIsOfferedANewerStableAndNewerBetasButNotOlderOnes() {
        val all = listOf(rel("1.1.0-rc.2", pre = true), rel("1.1.0"), rel("1.1.0-beta.3", pre = true), rel("1.0.0"))
        assertEquals("1.1.0", UpdateLogic.pick(all, v("1.1.0-rc.2"), beta = true)!!.version.toString())
        assertEquals("1.1.0", UpdateLogic.pick(all, v("1.1.0-beta.1"), beta = true)!!.version.toString())
        assertEquals("1.1.0-rc.2", UpdateLogic.pick(listOf(rel("1.1.0-rc.2", pre = true), rel("1.1.0-beta.3", pre = true)), v("1.1.0-beta.1"), beta = true)!!.version.toString())
        assertEquals(UpdateVerdict.NEWER, UpdateLogic.decide(v("1.1.0-rc.2"), v("1.1.0"), false, true))
        assertEquals(UpdateVerdict.NEWER, UpdateLogic.decide(v("1.1.0-beta.1"), v("1.1.0-beta.2"), true, true))
        assertEquals(UpdateVerdict.OLDER, UpdateLogic.decide(v("1.1.0-rc.1"), v("1.1.0-beta.9"), true, true))
        assertNull(UpdateLogic.pick(listOf(rel("1.1.0-beta.1", pre = true)), v("1.1.0-rc.1"), beta = true))
    }

    @Test fun aStableUserWithBetaOffNeverSeesPrereleases() {
        val all = listOf(rel("1.2.0-rc.1", pre = true), rel("1.1.0"), rel("1.2.0-beta.1", pre = true))
        assertEquals("1.1.0", UpdateLogic.pick(all, v("1.0.0"), beta = false)!!.version.toString())
        assertNull(UpdateLogic.pick(listOf(rel("1.2.0-rc.1", pre = true)), v("1.1.0"), beta = false))
        // the tag alone marks a pre-release even if GitHub's flag was forgotten
        assertNull(UpdateLogic.pick(listOf(rel("1.2.0-rc.1", pre = false)), v("1.1.0"), beta = false))
    }

    // ------------------------------------------------------------------ the HTTP answers

    @Test fun interpretsTheGithubAnswers() {
        val a = UpdateChecker.interpret(200, fixture, "1.0.0", beta = false)
        assertEquals("1.2.0", (a as CheckOutcome.Available).release.version.toString())
        assertEquals(CheckOutcome.UpToDate, UpdateChecker.interpret(200, fixture, "1.2.0", beta = false))
        assertEquals(CheckOutcome.UpToDate, UpdateChecker.interpret(200, fixture, "2.0.0", beta = false))
        // No release published yet.
        assertEquals(CheckOutcome.UpToDate, UpdateChecker.interpret(404, "{\"message\":\"Not Found\"}", "1.0.0", beta = false))
        // Rate limit and server errors are silent.
        assertEquals(CheckOutcome.Unavailable, UpdateChecker.interpret(403, "{\"message\":\"API rate limit exceeded\"}", "1.0.0", beta = false))
        assertEquals(CheckOutcome.Unavailable, UpdateChecker.interpret(429, "", "1.0.0", beta = false))
        assertEquals(CheckOutcome.Unavailable, UpdateChecker.interpret(500, "", "1.0.0", beta = false))
        // Garbage with a 200: nothing to offer.
        assertEquals(CheckOutcome.UpToDate, UpdateChecker.interpret(200, "<html>", "1.0.0", beta = false))
        // The installed version itself is unreadable (cannot happen with the build's own name): never offer anything.
        assertEquals(CheckOutcome.Unavailable, UpdateChecker.interpret(200, fixture, "dev", beta = false))
    }

    @Test fun betaReadsTheListEndpointFormat() {
        val list = "[" + fixture.replace("v1.2.0\"", "v1.3.0-beta.1\"").replace("1.2.0.apk", "1.3.0-beta.1.apk").replace("\"prerelease\": false", "\"prerelease\": true") + "," + fixture + "]"
        assertEquals("1.2.0", ((UpdateChecker.interpret(200, list, "1.0.0", beta = false)) as CheckOutcome.Available).release.version.toString())
        assertEquals("1.3.0-beta.1", ((UpdateChecker.interpret(200, list, "1.0.0", beta = true)) as CheckOutcome.Available).release.version.toString())
    }

    // ------------------------------------------------------------------ once a day

    @Test fun checksAtMostOncePerInterval() {
        val day = UpdateLogic.DAY_MS
        val now = 1_700_000_000_000L
        assertTrue(UpdateLogic.shouldCheck(now, 0L))
        assertFalse(UpdateLogic.shouldCheck(now, now - 1000))
        assertFalse(UpdateLogic.shouldCheck(now, now - day + 1))
        assertTrue(UpdateLogic.shouldCheck(now, now - day))
        assertTrue(UpdateLogic.shouldCheck(now, now - 3 * day))
        // The clock went back: the stored time is in the future, so do not wait for it.
        assertTrue(UpdateLogic.shouldCheck(now, now + 5 * day))
        assertTrue(UpdateLogic.shouldCheck(now, now - 21 * 3600_000L, intervalMs = 20 * 3600_000L))
    }

    // ------------------------------------------------------------------ signature rule, notes, cleanup

    @Test fun onlyTheSameCertificatesMayReplaceTheApp() {
        assertTrue(UpdateLogic.sameSigner(setOf("aa"), setOf("aa")))
        assertFalse(UpdateLogic.sameSigner(setOf("aa"), setOf("bb")))
        assertFalse(UpdateLogic.sameSigner(setOf("aa"), setOf("aa", "bb")))
        assertFalse(UpdateLogic.sameSigner(emptySet(), emptySet()))
        assertFalse(UpdateLogic.sameSigner(setOf("aa"), emptySet()))
    }

    @Test fun notesBecomePlainText() {
        val plain = ReleaseNotes.plain(ReleaseParser.parse(fixture)!!.notes)
        assertEquals("What's new\n\n• Faster downloads\n• Fix for FTP see", plain)
        assertEquals("• one\n    • nested", ReleaseNotes.plain("* one\n  - nested"))
        assertEquals("", ReleaseNotes.plain("  \n\n"))
        assertEquals("a\n\nb", ReleaseNotes.plain("a\n\n\n\n\nb"))
    }

    @Test fun updateFolderKeepsOnlyThePendingApk() {
        val names = listOf("Grappin-1.0.0.apk", "Grappin-1.1.0.apk", "Grappin-1.1.0.apk.part", "junk")
        assertEquals(listOf("Grappin-1.0.0.apk", "junk"), UpdateFiles.stale(names, setOf("Grappin-1.1.0.apk", "Grappin-1.1.0.apk.part")))
        assertEquals(names, UpdateFiles.stale(names, emptySet()))
    }
}

class UpdatePermissionFlowTest {
    private val idle = InstallState.Idle
    private val busy = InstallState.Downloading(1, 2)

    @org.junit.Test fun cardShownUpFrontOnlyWithoutPermissionAndNotBusy() {
        org.junit.Assert.assertTrue(UpdateLogic.showPermissionCard(false, idle))
        org.junit.Assert.assertTrue(UpdateLogic.showPermissionCard(false, InstallState.NeedsPermission))
        org.junit.Assert.assertFalse(UpdateLogic.showPermissionCard(true, idle))
        org.junit.Assert.assertFalse(UpdateLogic.showPermissionCard(false, busy))
        org.junit.Assert.assertFalse(UpdateLogic.showPermissionCard(false, InstallState.Installing))
    }

    @org.junit.Test fun primaryAction() {
        org.junit.Assert.assertEquals(UpdateLogic.PrimaryAction.ALLOW_THEN_INSTALL, UpdateLogic.primaryAction(false, idle))
        org.junit.Assert.assertEquals(UpdateLogic.PrimaryAction.ALLOW_THEN_INSTALL, UpdateLogic.primaryAction(false, InstallState.NeedsPermission))
        org.junit.Assert.assertEquals(UpdateLogic.PrimaryAction.DOWNLOAD, UpdateLogic.primaryAction(true, idle))
        org.junit.Assert.assertEquals(UpdateLogic.PrimaryAction.DOWNLOAD, UpdateLogic.primaryAction(true, InstallState.Failed(app.grappin.update.UpdateError.NETWORK)))
        org.junit.Assert.assertEquals(UpdateLogic.PrimaryAction.NONE, UpdateLogic.primaryAction(true, busy))
    }

    @org.junit.Test fun resume() {
        org.junit.Assert.assertEquals(UpdateLogic.ResumeAction.START_INSTALL, UpdateLogic.onResume(true, idle, true))
        org.junit.Assert.assertEquals(UpdateLogic.ResumeAction.START_INSTALL, UpdateLogic.onResume(true, InstallState.NeedsPermission, false))
        org.junit.Assert.assertEquals(UpdateLogic.ResumeAction.CLEAR_PENDING, UpdateLogic.onResume(false, idle, true))
        org.junit.Assert.assertEquals(UpdateLogic.ResumeAction.NOTHING, UpdateLogic.onResume(false, InstallState.NeedsPermission, false))
        org.junit.Assert.assertEquals(UpdateLogic.ResumeAction.NOTHING, UpdateLogic.onResume(true, idle, false))
        org.junit.Assert.assertEquals(UpdateLogic.ResumeAction.NOTHING, UpdateLogic.onResume(true, busy, true))
    }

    @org.junit.Test fun webUrl() {
        org.junit.Assert.assertEquals("https://github.com/Nic69Han/Grappin/releases", UpdateLogic.webUrl(""))
        org.junit.Assert.assertEquals("https://github.com/Nic69Han/Grappin/releases", UpdateLogic.webUrl("https://evil.example/x"))
        org.junit.Assert.assertEquals("https://github.com/Nic69Han/Grappin/releases/tag/v1.2.0-rc.1", UpdateLogic.webUrl("https://github.com/Nic69Han/Grappin/releases/tag/v1.2.0-rc.1"))
        val releases = "https://github.com/Nic69Han/Grappin/releases"
        listOf(
            "https://github.com/Nic69Han/GrappinEvil/releases",
            "https://github.com.evil.example/Nic69Han/Grappin/releases",
            "http://github.com/Nic69Han/Grappin/releases",
            "https://github.com/Nic69Han/Grappin/../../evil/repo",
            "https://github.com/Nic69Han/Grappin/%2e%2e/%2E%2E/evil/repo",
            "https://github.com/Nic69Han/Grappin/..\\..\\evil",
        ).forEach { org.junit.Assert.assertEquals(it, releases, UpdateLogic.webUrl(it)) }
    }
}

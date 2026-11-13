package app.grappin

import app.grappin.buildlogic.AppVersioning
import app.grappin.update.ReleaseStage
import app.grappin.update.Version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The versionCode rule (buildSrc, also used by the release workflow through `printVersion`) against SemVer precedence (Version). */
class AppVersioningTest {
    private fun code(v: String) = AppVersioning.versionCode(v)
    private fun bad(v: String) { try { AppVersioning.parse(v); fail("'$v' should be refused") } catch (_: IllegalArgumentException) {} }

    @Test fun formula() {
        assertEquals(1_000_099, code("1.0.0"))
        assertEquals(1_010_042, code("1.1.0-beta.2"))
        assertEquals(1_010_011, code("1.1.0-alpha.1"))
        assertEquals(1_010_071, code("1.1.0-rc.1"))
        assertEquals(12_345_699, code("12.34.56"))
    }

    @Test fun codesFollowSemverPrecedenceOnTheReferenceChain() {
        val chain = listOf("1.1.0-alpha.1", "1.1.0-beta.1", "1.1.0-beta.2", "1.1.0-rc.1", "1.1.0", "1.1.1-beta.1", "1.2.0")
        val codes = chain.map(::code)
        assertEquals(codes.sorted(), codes)
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test fun limitsAreEnforced() {
        assertEquals(1_999_999, code("1.99.99"))
        bad("1.100.0"); bad("1.0.100"); bad("1000.0.0")
        code("1.0.0-alpha.29"); code("1.0.0-beta.29"); code("1.0.0-rc.28")
        bad("1.0.0-alpha.30"); bad("1.0.0-beta.30"); bad("1.0.0-rc.29")
        // rc.28 stays below the release itself
        assertTrue(code("1.0.0-rc.28") < code("1.0.0"))
        assertTrue(code("1.0.0-alpha.29") < code("1.0.0-beta.1"))
        assertTrue(code("1.0.0-beta.29") < code("1.0.0-rc.1"))
    }

    @Test fun onlyTheAllowedFormsParse() {
        for (v in listOf("1.1.0-beta", "1.1", "1", "v1.0.0", "1.0.0-foo.1", "1.0.0-beta.0", "1.0.0-beta.01", "01.0.0", "1.0.0-beta.1.2", "1.0.0+debug", "1.0.0-beta.1+x", "", " ", "1.0.0-")) bad(v)
        assertEquals("1.1.0-rc.3", AppVersioning.parse(" 1.1.0-rc.3 ").toString())
        assertTrue(AppVersioning.parse("1.0.0-beta.1").isPrerelease)
        assertFalse(AppVersioning.parse("1.0.0").isPrerelease)
    }

    @Test fun codeOrderEqualsVersionOrderOnAGeneratedSet() {
        val all = ArrayList<String>()
        for (maj in 0..2) for (min in listOf(0, 1, 2, 99)) for (pat in listOf(0, 1, 7, 99)) {
            all += "$maj.$min.$pat"
            for ((c, n) in listOf("alpha" to 1, "alpha" to 29, "beta" to 1, "beta" to 2, "beta" to 10, "beta" to 29, "rc" to 1, "rc" to 9, "rc" to 28)) all += "$maj.$min.$pat-$c.$n"
        }
        for (a in all) for (b in all) {
            val byVersion = Version.parse(a)!!.compareTo(Version.parse(b)!!)
            val byCode = code(a).compareTo(code(b))
            assertEquals("$a vs $b", Integer.signum(byVersion), Integer.signum(byCode))
        }
    }

    @Test fun versionStages() {
        assertEquals(ReleaseStage.STABLE, Version.parse("1.0.0")!!.stage)
        assertEquals(ReleaseStage.BETA, Version.parse("1.0.0-beta.2")!!.stage)
        assertEquals(ReleaseStage.ALPHA, Version.parse("1.0.0-alpha.1")!!.stage)
        assertEquals(ReleaseStage.RC, Version.parse("1.0.0-rc.1")!!.stage)
        assertEquals(ReleaseStage.OTHER, Version.parse("1.0.0-nightly")!!.stage)
        // Debug name: build metadata is ignored, the version is the plain one
        assertEquals(Version(1, 1, 0, "beta.2"), Version.parse("1.1.0-beta.2+debug.abc1234"))
    }
}

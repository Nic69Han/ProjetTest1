package app.grappin

import app.grappin.util.ArchiveFormat
import app.grappin.util.ArchivePasswords
import app.grappin.util.ArchiveSets
import app.grappin.util.SetMember
import app.grappin.util.SetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveSetsTest {
    private fun m(id: Long, name: String, done: Boolean = true) = SetMember(id, name, done)

    @Test fun parsesSingleFiles() {
        assertEquals(ArchiveFormat.ZIP, ArchiveSets.parse("a.ZIP")?.format)
        assertEquals(ArchiveFormat.SEVEN_Z, ArchiveSets.parse("a.7z")?.format)
        assertEquals(ArchiveFormat.RAR, ArchiveSets.parse("a.rar")?.format)
        assertNull(ArchiveSets.parse("a.txt"))
        assertNull(ArchiveSets.parse("a.7z.txt"))
    }

    @Test fun parsesVolumeNames() {
        val p = ArchiveSets.parse("My.Movie.part02.rar")!!
        assertEquals(ArchiveFormat.RAR, p.format); assertEquals("My.Movie", p.base); assertEquals(2, p.index); assertTrue(p.multipart)
        assertEquals(1, ArchiveSets.parse("x.r00")!!.index)
        assertEquals(0, ArchiveSets.parse("x.rar")!!.index)
        assertEquals(ArchiveFormat.SEVEN_Z, ArchiveSets.parse("x.7z.003")!!.format)
        assertEquals(3, ArchiveSets.parse("x.7z.003")!!.index)
        assertEquals(ArchiveFormat.ZIP, ArchiveSets.parse("x.zip.001")!!.format)
    }

    @Test fun partRarSetIsReadyOnlyWhenAllPartsAreDone() {
        val parts = listOf(m(1, "a.part1.rar"), m(2, "a.part2.rar", done = false), m(3, "a.part3.rar"))
        val set = ArchiveSets.setOf(parts, 3)!!
        assertEquals(SetState.WAITING, ArchiveSets.state(set))
        val done = parts.map { it.copy(completed = true) }
        val ready = ArchiveSets.setOf(done, 2)!!
        assertEquals(SetState.READY, ArchiveSets.state(ready))
        assertEquals(1L, ready.first.id) // extraction starts from the first part
    }

    @Test fun missingMiddlePartIsReported() {
        val set = ArchiveSets.setOf(listOf(m(1, "a.part1.rar"), m(3, "a.part3.rar")), 1)!!
        assertEquals(SetState.MISSING_PARTS, ArchiveSets.state(set))
    }

    @Test fun missingFirstPartIsReported() {
        val set = ArchiveSets.setOf(listOf(m(2, "a.part2.rar"), m(3, "a.part3.rar")), 2)!!
        assertEquals(SetState.MISSING_PARTS, ArchiveSets.state(set))
    }

    @Test fun oldStyleRarSet() {
        val files = listOf(m(10, "b.r01"), m(11, "b.rar"), m(12, "b.r00"))
        val set = ArchiveSets.setOf(files, 10)!!
        assertEquals(listOf(11L, 12L, 10L), set.parts.map { it.first.id })
        assertEquals(SetState.READY, ArchiveSets.state(set))
        assertEquals(11L, set.first.id)
    }

    @Test fun sevenZipAndZipVolumes() {
        val sz = ArchiveSets.setOf(listOf(m(1, "c.7z.001"), m(2, "c.7z.002")), 2)!!
        assertEquals(ArchiveFormat.SEVEN_Z, sz.format); assertEquals(SetState.READY, ArchiveSets.state(sz))
        val z = ArchiveSets.setOf(listOf(m(1, "d.zip.001", false), m(2, "d.zip.002")), 2)!!
        assertEquals(SetState.WAITING, ArchiveSets.state(z))
    }

    @Test fun differentSetsAreSeparatedAndCaseInsensitive() {
        val files = listOf(m(1, "A.part1.rar"), m(2, "a.PART2.rar"), m(3, "other.part1.rar"), m(4, "plain.zip"))
        val sets = ArchiveSets.group(files)
        assertEquals(3, sets.size)
        assertEquals(2, sets.first { it.base.equals("a", true) }.parts.size)
        assertNotNull(ArchiveSets.setOf(files, 4))
        assertEquals(SetState.READY, ArchiveSets.state(ArchiveSets.setOf(files, 4)!!))
    }

    @Test fun incompleteSingleArchiveWaits() {
        assertEquals(SetState.WAITING, ArchiveSets.state(ArchiveSets.setOf(listOf(m(1, "x.7z", false)), 1)!!))
    }

    @Test fun passwordOrder_packageFirstThenListWithoutDuplicates() {
        val list = ArchivePasswords.parseList("  alpha \n\nbeta\nsecret\r\nalpha\n")
        assertEquals(listOf("alpha", "beta", "secret", "alpha"), list)
        assertEquals(listOf("secret", "alpha", "beta"), ArchivePasswords.candidates("secret", list))
    }

    @Test fun passwordOrder_blankPackagePasswordIsIgnored() {
        assertEquals(listOf("x", "y"), ArchivePasswords.candidates("  ", listOf("x", "", "y")))
        assertEquals(emptyList<String>(), ArchivePasswords.candidates(null, emptyList()))
    }
}

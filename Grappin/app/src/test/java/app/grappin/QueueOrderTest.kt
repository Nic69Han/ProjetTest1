package app.grappin

import app.grappin.util.FileNames
import app.grappin.util.PackageOrder
import app.grappin.util.Priority
import app.grappin.util.QueueEntry
import app.grappin.util.QueueOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueOrderTest {
    private fun e(id: Long, pkg: String, prio: Int = 2, pos: Long = id) = QueueEntry(id, pkg, prio, pos)

    @Test fun priorityBeatsOrder() {
        val items = listOf(e(1, "A"), e(2, "A", prio = Priority.HIGH.rank), e(3, "A", prio = Priority.LOW.rank))
        val sorted = QueueOrder.sort(items, mapOf("A" to PackageOrder(2, 0)))
        assertEquals(listOf(2L, 1L, 3L), sorted.map { it.id })
    }

    @Test fun packagePriorityAppliesToItsFiles() {
        val items = listOf(e(1, "A"), e(2, "B"), e(3, "B"))
        val pk = mapOf("A" to PackageOrder(2, 0), "B" to PackageOrder(Priority.HIGHEST.rank, 1))
        assertEquals(listOf(2L, 3L, 1L), QueueOrder.sort(items, pk).map { it.id })
    }

    @Test fun orderBreaksTiesPackageThenFile() {
        val items = listOf(e(1, "A", pos = 20), e(2, "A", pos = 10), e(3, "B", pos = 5))
        val pk = mapOf("A" to PackageOrder(2, 1), "B" to PackageOrder(2, 0))
        assertEquals(listOf(3L, 2L, 1L), QueueOrder.sort(items, pk).map { it.id })
    }

    @Test fun fileMoreUrgentThanItsPackageWins() {
        val items = listOf(e(1, "A"), e(2, "B", prio = Priority.HIGHEST.rank))
        val pk = mapOf("A" to PackageOrder(Priority.HIGH.rank, 0), "B" to PackageOrder(Priority.LOW.rank, 1))
        assertEquals(listOf(2L, 1L), QueueOrder.sort(items, pk).map { it.id })
    }

    @Test fun unknownPackageSortsLastAmongEquals() {
        val items = listOf(e(1, "ghost"), e(2, "A"))
        assertEquals(listOf(2L, 1L), QueueOrder.sort(items, mapOf("A" to PackageOrder(2, 0))).map { it.id })
    }

    @Test fun moveToTopAndBottom() {
        assertEquals(listOf(3L, 1L, 2L), QueueOrder.move(listOf(1, 2, 3), 3, true))
        assertEquals(listOf(2L, 3L, 1L), QueueOrder.move(listOf(1, 2, 3), 1, false))
        assertEquals(listOf(1L, 2L), QueueOrder.move(listOf(1, 2), 9, true))
        assertEquals(listOf("b", "a", "c"), QueueOrder.moveNames(listOf("a", "b", "c"), "b", true))
    }

    @Test fun reassignKeepsTheSetOfPositions() {
        // rows with positions 5, 9, 12; new order 12-owner first
        val m = QueueOrder.reassign(listOf(5, 9, 12), listOf(30L, 10L, 20L))
        assertEquals(mapOf(30L to 5L, 10L to 9L, 20L to 12L), m)
        // duplicate positions fall back to 0..n-1
        assertEquals(mapOf(1L to 0L, 2L to 1L), QueueOrder.reassign(listOf(0, 0), listOf(1L, 2L)))
    }

    @Test fun uniqueFileNames() {
        val taken = setOf("a.txt", "a (1).txt", "noext", "archive.tar.gz")
        assertEquals("b.txt", FileNames.uniqueName("b.txt") { it in taken })
        assertEquals("a (2).txt", FileNames.uniqueName("a.txt") { it in taken })
        assertEquals("noext (1)", FileNames.uniqueName("noext") { it in taken })
        assertEquals("archive.tar (1).gz", FileNames.uniqueName("archive.tar.gz") { it in taken })
    }
}

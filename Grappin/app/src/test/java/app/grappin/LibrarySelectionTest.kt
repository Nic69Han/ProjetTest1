package app.grappin

import app.grappin.library.GroupMark
import app.grappin.library.LibraryEntry
import app.grappin.library.LibrarySelection
import app.grappin.library.LibraryType
import app.grappin.library.SelectionInfo
import app.grappin.library.SelectionState
import app.grappin.library.SelectionTotals
import app.grappin.phone.Origin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The selection mode of the library: the state machine behind "long press a cover, tick, Tout, Supprimer". */
class LibrarySelectionTest {
    private val none = LibrarySelection.EMPTY

    @Test fun a_long_press_turns_the_mode_on_with_that_item_ticked() {
        val s = LibrarySelection.longPress(none, listOf("a"))
        assertTrue(s.active)
        assertEquals(setOf("a"), s.ids)
    }

    @Test fun a_long_press_inside_the_mode_works_like_a_tap() {
        val s = LibrarySelection.longPress(LibrarySelection.longPress(none, listOf("a")), listOf("b"))
        assertEquals(setOf("a", "b"), s.ids)
        assertEquals(setOf("a"), LibrarySelection.longPress(s, listOf("b")).ids)
    }

    @Test fun a_tap_outside_the_mode_changes_nothing() {
        assertSame(none, LibrarySelection.toggle(none, listOf("a")))
    }

    @Test fun taps_tick_and_untick_and_the_mode_ends_with_the_last_item() {
        var s = LibrarySelection.longPress(none, listOf("a"))
        s = LibrarySelection.toggle(s, listOf("b"))
        assertEquals(setOf("a", "b"), s.ids)
        s = LibrarySelection.toggle(s, listOf("a"))
        assertEquals(setOf("b"), s.ids)
        assertTrue(s.active)
        s = LibrarySelection.toggle(s, listOf("b"))
        assertFalse(s.active)
        assertTrue(s.ids.isEmpty())
    }

    @Test fun select_all_ticks_the_visible_items_and_a_second_tap_unticks_them() {
        val visible = listOf("a", "b", "c")
        var s = LibrarySelection.longPress(none, listOf("b"))
        s = LibrarySelection.selectAll(s, visible)
        assertEquals(setOf("a", "b", "c"), s.ids)
        s = LibrarySelection.selectAll(s, visible)
        assertFalse(s.active)
    }

    @Test fun select_all_keeps_what_is_ticked_outside_the_visible_list() {
        var s = LibrarySelection.longPress(none, listOf("x"))
        s = LibrarySelection.selectAll(s, listOf("a", "b"))
        assertEquals(setOf("x", "a", "b"), s.ids)
        s = LibrarySelection.selectAll(s, listOf("a", "b"))
        assertEquals(setOf("x"), s.ids)
    }

    @Test fun select_all_of_an_empty_page_does_nothing() {
        val s = LibrarySelection.longPress(none, listOf("a"))
        assertSame(s, LibrarySelection.selectAll(s, emptyList()))
    }

    @Test fun a_long_press_on_a_group_cover_ticks_every_track_and_each_can_be_unticked() {
        val album = listOf("t1", "t2", "t3")
        var s = LibrarySelection.longPress(none, album)
        assertEquals(album.toSet(), s.ids)
        assertEquals(GroupMark.ALL, LibrarySelection.mark(s, album))
        s = LibrarySelection.toggle(s, listOf("t2"))
        assertEquals(setOf("t1", "t3"), s.ids)
        assertEquals(GroupMark.SOME, LibrarySelection.mark(s, album))
        // A tap on the cover of a partly ticked group ticks the rest; on a fully ticked one it unticks the group.
        s = LibrarySelection.toggle(s, album)
        assertEquals(GroupMark.ALL, LibrarySelection.mark(s, album))
        s = LibrarySelection.toggle(s, album)
        assertFalse(s.active)
    }

    @Test fun marks_say_none_some_or_all() {
        val s = LibrarySelection.longPress(none, listOf("a"))
        assertEquals(GroupMark.NONE, LibrarySelection.mark(s, listOf("b", "c")))
        assertEquals(GroupMark.SOME, LibrarySelection.mark(s, listOf("a", "b")))
        assertEquals(GroupMark.ALL, LibrarySelection.mark(s, listOf("a")))
        assertEquals(GroupMark.NONE, LibrarySelection.mark(none, listOf("a")))
        assertEquals(GroupMark.NONE, LibrarySelection.mark(s, emptyList()))
    }

    @Test fun the_state_round_trips_through_the_saveable_form() {
        val s = LibrarySelection.toggle(LibrarySelection.longPress(none, listOf("content://media/1", "content://media/2")), listOf("/sdcard/Download/Grappin/a b.mp3"))
        val back = LibrarySelection.decode(LibrarySelection.encode(s))
        assertEquals(s, back)
        assertEquals(s.ids.toList(), back.ids.toList())
    }

    @Test fun a_damaged_saved_state_gives_an_empty_selection() {
        assertEquals(none, LibrarySelection.decode(null))
        assertEquals(none, LibrarySelection.decode(emptyList()))
        assertEquals(none, LibrarySelection.decode(listOf("0", "a")))
        assertEquals(none, LibrarySelection.decode(listOf("1")))
        // A marker of a selection kept in memory only is never read as ids.
        assertEquals(none, LibrarySelection.decode(listOf("2")))
        assertTrue(LibrarySelection.fitsSavedState(app.grappin.library.SelectionState((1..LibrarySelection.MAX_SAVED_IDS).map { "u$it" }.toSet(), active = true)))
        assertFalse(LibrarySelection.fitsSavedState(app.grappin.library.SelectionState((0..LibrarySelection.MAX_SAVED_IDS).map { "u$it" }.toSet(), active = true)))
    }

    @Test fun what_no_longer_exists_leaves_the_selection() {
        val s = LibrarySelection.longPress(none, listOf("a", "b", "c"))
        assertEquals(setOf("a", "c"), LibrarySelection.prune(s, setOf("a", "c", "z")).ids)
        assertSame(s, LibrarySelection.prune(s, setOf("a", "b", "c")))
        assertEquals(none, LibrarySelection.prune(s, setOf("z")))
        assertSame(none, LibrarySelection.prune(none, setOf("z")))
    }

    @Test fun an_empty_group_does_not_start_the_mode() {
        assertSame(none, LibrarySelection.longPress(none, emptyList()))
    }

    // ---- totals

    private fun entry(loc: String, type: LibraryType = LibraryType.MUSIC, size: Long = 1_000, origin: Origin = Origin.GRAPPIN, mediaId: Long? = 1) =
        LibraryEntry(loc, "$loc.mp3", loc, type, null, size, 0, "", mediaId = mediaId, origin = origin)

    @Test fun totals_count_the_origins_the_sizes_and_what_can_be_shared() {
        val all = listOf(
            entry("a", size = 100), entry("b", size = 200, origin = Origin.PHONE), entry("c", LibraryType.BOOKS, size = 300, mediaId = null), entry("d", size = -1),
        ).associateBy { it.location }
        val i = SelectionTotals.of(listOf("a", "b", "c", "d", "gone"), all)
        assertEquals(5, i.count)
        assertEquals(3, i.grappin)
        assertEquals(1, i.phone)
        assertEquals(600L, i.bytes)
        assertEquals(listOf("a", "b", "c", "d"), i.shareable.map { it.location })
        assertEquals(listOf("a", "b", "d"), i.playlistable)
        assertNull(i.single)
    }

    @Test fun a_single_ticked_file_is_known_for_the_more_action() {
        val all = listOf(entry("a")).associateBy { it.location }
        assertEquals("a", SelectionTotals.of(listOf("a"), all).single?.location)
        assertNull(SelectionTotals.of(listOf("zzz"), all).single)
        assertEquals(SelectionInfo.EMPTY, SelectionTotals.of(emptyList(), all))
    }

    @Test fun the_state_type_compares_by_value() {
        assertEquals(SelectionState(setOf("a"), true), SelectionState(linkedSetOf("a"), true))
        assertTrue("a" in SelectionState(setOf("a"), true))
    }
}

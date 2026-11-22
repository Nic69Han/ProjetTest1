package app.grappin

import app.grappin.library.BatchDelete
import app.grappin.library.DeleteCause
import app.grappin.library.DeletePlan
import app.grappin.library.DeleteStep
import app.grappin.library.DeleteTarget
import app.grappin.library.LibraryDelete
import app.grappin.library.PhoneChoice
import app.grappin.phone.Origin
import app.grappin.phone.PhoneKind
import app.grappin.phone.PhoneRow
import app.grappin.phone.PhoneScanLogic
import app.grappin.phone.PhoneSources
import app.grappin.player.QueueCleanup
import app.grappin.player.QueueEntry
import app.grappin.player.QueuePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The delete of a selection: Grappin's files and the phone's files are kept apart, in two steps, and the phone's are never deleted without the opt-in. */
class BatchDeleteTest {
    private fun t(loc: String, origin: Origin = Origin.GRAPPIN, size: Long = 1_000, dl: Long? = 1, id: Long? = 1) =
        DeleteTarget(loc, loc, "$loc.mp3", size, origin, dl, id)

    private fun plan(locs: List<String>, targets: List<DeleteTarget>, playing: String? = null) =
        BatchDelete.plan(locs, { l -> targets.firstOrNull { it.location == l } }, playing)

    @Test fun a_mixed_selection_is_split_by_origin() {
        val p = plan(listOf("g1", "p1", "g2", "p2"), listOf(t("g1"), t("p1", Origin.PHONE), t("g2"), t("p2", Origin.PHONE)))
        assertEquals(listOf("g1", "g2"), p.grappin.map { it.location })
        assertEquals(listOf("p1", "p2"), p.phone.map { it.location })
        assertTrue(p.isMixed)
    }

    @Test fun grappin_is_confirmed_first_then_the_phone_sheet() {
        val mixed = plan(listOf("g", "p"), listOf(t("g"), t("p", Origin.PHONE)))
        assertEquals(listOf(DeleteStep.GRAPPIN, DeleteStep.PHONE), mixed.steps)
        assertEquals(DeleteStep.GRAPPIN, BatchDelete.next(mixed, null))
        assertEquals(DeleteStep.PHONE, BatchDelete.next(mixed, DeleteStep.GRAPPIN))
        assertNull(BatchDelete.next(mixed, DeleteStep.PHONE))
    }

    @Test fun a_selection_of_one_origin_has_one_step() {
        val g = plan(listOf("g"), listOf(t("g")))
        assertEquals(listOf(DeleteStep.GRAPPIN), g.steps)
        assertNull(BatchDelete.next(g, DeleteStep.GRAPPIN))
        val p = plan(listOf("p"), listOf(t("p", Origin.PHONE)))
        assertEquals(listOf(DeleteStep.PHONE), p.steps)
        assertEquals(DeleteStep.PHONE, BatchDelete.next(p, null))
        assertFalse(p.isMixed)
    }

    @Test fun the_freed_size_is_the_sum_of_what_is_known_for_grappin_only() {
        val p = plan(listOf("a", "b", "c", "p"), listOf(t("a", size = 100), t("b", size = -1), t("c", size = 300), t("p", Origin.PHONE, size = 9_999)))
        assertEquals(400L, p.grappinBytes)
        assertEquals(9_999L, p.phoneBytes)
    }

    @Test fun a_phone_file_is_never_in_the_grappin_step() {
        val p = plan(listOf("p"), listOf(t("p", Origin.PHONE)))
        assertTrue(p.grappin.isEmpty())
        assertEquals(1, p.phone.size)
    }

    @Test fun ids_that_are_not_files_of_the_library_are_skipped_never_deleted() {
        val p = plan(listOf("g", "https://stream/x", "missing", ""), listOf(t("g")))
        assertEquals(listOf("g"), p.grappin.map { it.location })
        assertEquals(3, p.skipped)
        assertTrue(plan(listOf("https://stream/x"), emptyList()).isEmpty)
    }

    @Test fun a_location_ticked_twice_is_deleted_once() {
        assertEquals(1, plan(listOf("g", "g"), listOf(t("g"))).grappin.size)
    }

    @Test fun the_playing_file_is_found_in_its_own_step() {
        val p = plan(listOf("g", "p"), listOf(t("g"), t("p", Origin.PHONE)), playing = "p")
        assertEquals("p", p.playing?.location)
        assertTrue(p.playingIn(DeleteStep.PHONE))
        assertFalse(p.playingIn(DeleteStep.GRAPPIN))
        assertNull(plan(listOf("g"), listOf(t("g")), playing = "other").playing)
        assertFalse(plan(listOf("g"), listOf(t("g"))).playingIn(DeleteStep.GRAPPIN))
    }

    @Test fun the_playing_file_leaves_the_queue_and_the_player_moves_on() {
        val queue = listOf(QueueEntry(0, 1, "a", "", false, null, false, "a"), QueueEntry(1, 2, "b", "", false, null, false, "b"), QueueEntry(2, 3, "c", "", false, null, false, "c"))
        val target = t("b", dl = 2, id = 2)
        assertEquals(QueuePlan.Remove(listOf(1)), QueueCleanup.plan(queue, target.playerIds, setOf(target.location)))
        // Every queued file deleted: the player stops.
        val all = listOf(t("a", id = 1), t("b", id = 2), t("c", id = 3))
        assertEquals(QueuePlan.StopAll, QueueCleanup.plan(queue, all.flatMap { it.playerIds }.toSet(), all.map { it.location }.toSet()))
    }

    // ---- the phone choice

    @Test fun hiding_is_always_allowed_deleting_from_the_phone_needs_the_box() {
        assertTrue(BatchDelete.phoneAllowed(PhoneChoice.HIDE, optedIn = false))
        assertTrue(BatchDelete.phoneAllowed(PhoneChoice.HIDE, optedIn = true))
        assertFalse(BatchDelete.phoneAllowed(PhoneChoice.DELETE, optedIn = false))
        assertTrue(BatchDelete.phoneAllowed(PhoneChoice.DELETE, optedIn = true))
    }

    @Test fun the_way_to_delete_a_phone_file_is_only_ever_android_trash_dialog() {
        assertEquals(app.grappin.library.DeleteMethod.SYSTEM_DELETE, LibraryDelete.plan(Origin.PHONE, "content://media/external/audio/media/5", null, false))
        assertEquals(app.grappin.library.ConsentKind.DELETE, LibraryDelete.consent(app.grappin.library.DeleteMethod.SYSTEM_DELETE, foreign = false))
        // And a phone file never takes side-cars with it.
        assertFalse(LibraryDelete.takesSidecars(Origin.PHONE))
    }

    // ---- hidden files

    private fun row(id: Long) = PhoneRow(
        id, PhoneKind.AUDIO, "song$id.mp3", "audio/mpeg", "Music/A/", 4_000_000, 180_000, addedSeconds = id, uri = "content://media/external/audio/media/$id", isMusic = true,
    )

    @Test fun a_hidden_file_leaves_the_scan_and_comes_back_when_the_list_is_cleared() {
        val s = PhoneSources().withHidden(listOf("content://media/external/audio/media/2"))
        val r = PhoneScanLogic.evaluate(listOf(row(1), row(2), row(3)), s)
        assertEquals(listOf(1L, 3L), r.rows.map { it.id })
        assertEquals(2, r.music)
        val back = PhoneScanLogic.evaluate(listOf(row(1), row(2), row(3)), s.withoutHidden())
        assertEquals(3, back.rows.size)
    }

    @Test fun hiding_keeps_the_other_choices_and_is_bounded() {
        val s = PhoneSources(photos = true, folders = mapOf("A" to false)).withHidden(listOf("x"))
        assertTrue(s.photos); assertEquals(mapOf("A" to false), s.folders); assertEquals(setOf("x"), s.hidden)
        assertEquals(setOf("x", "y"), s.withHidden(listOf("y", "", " ")).hidden - setOf(" "))
        val many = PhoneSources().withHidden((1..PhoneSources.MAX_HIDDEN + 50).map { "u$it" })
        assertEquals(PhoneSources.MAX_HIDDEN, many.hidden.size)
        // A full list never drops a file hidden earlier: the new ones are refused (and reported), the old ones stay hidden.
        assertTrue("u1" in many.hidden)
        assertTrue("u${PhoneSources.MAX_HIDDEN + 50}" !in many.hidden)
        assertEquals(listOf("u1"), many.hiddenFits(listOf("u1", "new")))
        assertEquals(many.hidden, many.withHidden(listOf("new")).hidden)
    }

    // ---- side-cars and other media (the rules of the single delete, applied to a selection)

    private fun ref(name: String, loc: String = "c/$name", folder: String = "Download/Grappin/Music/") = LibraryDelete.FileRef(name, folder, loc)

    @Test fun sidecars_of_several_files_are_taken_once_each() {
        val a = ref("A.mp3"); val b = ref("B.mp3")
        val all = listOf(a, b, ref("A.lrc"), ref("B.lrc"), ref("B.fr.srt"), ref("C.lrc"))
        assertEquals(setOf("c/A.lrc", "c/B.lrc", "c/B.fr.srt"), BatchDelete.sidecars(listOf(a, b), all).toSet())
        assertEquals(3, BatchDelete.sidecars(listOf(a, b, a), all).size)
    }

    @Test fun a_sidecar_that_belongs_to_another_media_file_is_never_taken() {
        val song = ref("Song.mp3"); val clip = ref("Song.mkv")
        val all = listOf(song, clip, ref("Song.lrc"))
        assertTrue(BatchDelete.sidecars(listOf(song), all).isEmpty())
    }

    @Test fun a_selected_file_is_never_taken_as_a_sidecar() {
        val a = ref("A.mp3"); val lrc = ref("A.lrc")
        assertTrue(BatchDelete.sidecars(listOf(a, lrc), listOf(a, lrc)).isEmpty())
    }

    @Test fun sidecars_of_another_folder_are_left_alone() {
        val a = ref("A.mp3")
        assertTrue(BatchDelete.sidecars(listOf(a), listOf(a, ref("A.lrc", folder = "Download/Grappin/Videos/"))).isEmpty())
    }

    // ---- the outcome

    @Test fun the_outcome_names_the_common_cause() {
        val ok = BatchDelete.outcome(5, emptyList())
        assertTrue(ok.allDone); assertEquals(0, ok.failed); assertNull(ok.cause)
        val partial = BatchDelete.outcome(3, listOf(DeleteCause.CONSENT_REFUSED, DeleteCause.CONSENT_REFUSED))
        assertEquals(3, partial.done); assertEquals(2, partial.failed); assertEquals(DeleteCause.CONSENT_REFUSED, partial.cause)
        assertNull(BatchDelete.outcome(1, listOf(DeleteCause.NOT_FOUND, DeleteCause.UNKNOWN)).cause)
        assertTrue(BatchDelete.outcome(0, emptyList()).nothing)
    }

    @Test fun files_that_were_not_deleted_stay_ticked() {
        assertEquals(setOf("b"), BatchDelete.remaining(setOf("a", "b", "c"), setOf("a", "c")))
        assertEquals(emptySet<String>(), BatchDelete.remaining(setOf("a"), setOf("a")))
    }

    @Test fun an_empty_plan_has_no_steps() {
        val p = DeletePlan(emptyList(), emptyList())
        assertTrue(p.isEmpty)
        assertTrue(p.steps.isEmpty())
    }
}

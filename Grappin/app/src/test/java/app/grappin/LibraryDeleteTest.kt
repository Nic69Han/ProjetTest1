package app.grappin

import app.grappin.library.ConsentKind
import app.grappin.library.DeleteMethod
import app.grappin.library.DeleteTarget
import app.grappin.library.LibraryDelete
import app.grappin.phone.Origin
import app.grappin.player.QueueCleanup
import app.grappin.player.QueueEntry
import app.grappin.player.QueuePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Supprimer": which way a file is deleted, which dialog it needs, what goes with it. */
class LibraryDeleteTest {
    private val ms = "content://media/external/downloads/42"

    @Test fun a_file_with_a_download_row_goes_through_the_download() {
        assertEquals(DeleteMethod.DOWNLOAD, LibraryDelete.plan(Origin.GRAPPIN, ms, downloadId = 7, isTreeDocument = false))
    }

    @Test fun a_file_found_on_the_disk_without_a_row_is_a_plain_file() {
        assertEquals(DeleteMethod.DISK_FILE, LibraryDelete.plan(Origin.GRAPPIN, ms, downloadId = null, isTreeDocument = false))
        assertEquals(DeleteMethod.DISK_FILE, LibraryDelete.plan(Origin.GRAPPIN, "/storage/emulated/0/Download/Grappin/a.mp3", null, false))
    }

    @Test fun a_file_of_the_folder_access_goes_through_the_documents_api() {
        assertEquals(DeleteMethod.TREE_DOCUMENT, LibraryDelete.plan(Origin.GRAPPIN, "content://com.android.externalstorage.documents/tree/x/document/y", null, true))
        // Even with a row: the tree comes first.
        assertEquals(DeleteMethod.TREE_DOCUMENT, LibraryDelete.plan(Origin.GRAPPIN, "content://docs/doc", 3, true))
    }

    @Test fun a_file_of_the_phone_only_goes_to_the_system_trash() {
        assertEquals(DeleteMethod.SYSTEM_DELETE, LibraryDelete.plan(Origin.PHONE, ms, null, false))
        assertEquals(DeleteMethod.SYSTEM_DELETE, LibraryDelete.plan(Origin.PHONE, ms, downloadId = 9, isTreeDocument = false))
        assertEquals(DeleteMethod.UNSUPPORTED, LibraryDelete.plan(Origin.PHONE, "/sdcard/Music/a.mp3", null, false))
    }

    @Test fun nothing_without_a_location() {
        assertEquals(DeleteMethod.UNSUPPORTED, LibraryDelete.plan(Origin.GRAPPIN, "", 1, false))
    }

    @Test fun consent_follows_ownership() {
        // The phone's own files always ask, owned or not.
        assertEquals(ConsentKind.DELETE, LibraryDelete.consent(DeleteMethod.SYSTEM_DELETE, foreign = false))
        assertEquals(ConsentKind.DELETE, LibraryDelete.consent(DeleteMethod.SYSTEM_DELETE, foreign = true))
        // Grappin's own files never do; the ones of an earlier install do.
        assertEquals(ConsentKind.NONE, LibraryDelete.consent(DeleteMethod.DISK_FILE, foreign = false))
        assertEquals(ConsentKind.DELETE, LibraryDelete.consent(DeleteMethod.DISK_FILE, foreign = true))
        assertEquals(ConsentKind.NONE, LibraryDelete.consent(DeleteMethod.DOWNLOAD, foreign = false))
        assertEquals(ConsentKind.DELETE, LibraryDelete.consent(DeleteMethod.DOWNLOAD, foreign = true))
        assertEquals(ConsentKind.NONE, LibraryDelete.consent(DeleteMethod.TREE_DOCUMENT, foreign = true))
        assertEquals(ConsentKind.NONE, LibraryDelete.consent(DeleteMethod.UNSUPPORTED, foreign = false))
    }

    @Test fun only_files_grappin_saved_take_their_sidecars() {
        assertTrue(LibraryDelete.takesSidecars(Origin.GRAPPIN))
        assertFalse(LibraryDelete.takesSidecars(Origin.PHONE))
    }

    private fun f(name: String, loc: String, folder: String = "Download/Grappin/Videos/A/") = LibraryDelete.FileRef(name, folder, loc)

    @Test fun sidecars_are_the_subtitles_and_lyrics_with_the_same_name() {
        val files = listOf(
            f("Film.srt", "u1"), f("Film.fr.vtt", "u2"), f("Film.lrc", "u3"), f("Film 2.srt", "u4"), f("Other.srt", "u5"), f("Film.txt", "u7"),
            f("Film.en-US.srt", "u8"), f("Film.remix.srt", "u9"),
        )
        assertEquals(listOf("u1", "u2", "u3", "u8"), LibraryDelete.sidecars(f("Film.mkv", "u6"), files))
        assertEquals(emptyList<String>(), LibraryDelete.sidecars(f("", "u0"), files))
        assertEquals(listOf("u4"), LibraryDelete.sidecars(f("Film 2.mp4", "u10"), files))
    }

    @Test fun sidecars_are_only_taken_in_the_same_folder() {
        val files = listOf(f("Song.srt", "here"), f("Song.srt", "other", folder = "Download/Grappin/Videos/B/"))
        assertEquals(listOf("here"), LibraryDelete.sidecars(f("Song.mp4", "v"), files))
        assertEquals(emptyList<String>(), LibraryDelete.sidecars(f("Song.mp3", "m", folder = "Download/Grappin/Music/X/"), files))
    }

    @Test fun sidecar_names_are_matched_ignoring_case_like_the_lyrics_lookup() {
        val files = listOf(f("song.LRC", "a"), f("SONG.fr.srt", "b"), f("Song2.lrc", "c"), f("song.lrc", "d", folder = "Download/Grappin/Music/Y/"))
        assertEquals(listOf("a", "b"), LibraryDelete.sidecars(f("Song.mp4", "v"), files))
    }

    @Test fun no_sidecars_when_another_file_has_the_same_name() {
        val files = listOf(f("Song.mp3", "m"), f("Song.mkv", "v"), f("Song.srt", "s"))
        assertEquals(emptyList<String>(), LibraryDelete.sidecars(f("Song.mp3", "m"), files))
    }

    @Test fun the_sidecars_of_another_media_whose_name_looks_like_a_language_tag_are_left() {
        val files = listOf(f("Song.Mix.mp3", "x"), f("song.mix.lrc", "xl"), f("Song.lrc", "l"), f("Song.fr.srt", "s"))
        assertEquals(listOf("l", "s"), LibraryDelete.sidecars(f("Song.mp3", "m"), files))
    }

    @Test fun the_target_knows_the_ids_the_player_uses() {
        val t = DeleteTarget("l", "T", "T.mp3", 10, Origin.GRAPPIN, downloadId = 5, mediaId = 5)
        assertEquals(setOf(5L), t.playerIds)
        assertEquals(setOf(-3L), DeleteTarget("l", "T", "T.mp3", 10, Origin.GRAPPIN, null, -3).playerIds)
        assertEquals(emptySet<Long>(), DeleteTarget("l", "T", "T.pdf", 10, Origin.GRAPPIN, null, null).playerIds)
    }

    // ---- the queue

    private fun q(i: Int, id: Long, loc: String, stream: Boolean = false) = QueueEntry(i, id, "t$i", "a", false, null, stream, loc)

    @Test fun the_deleted_entries_leave_the_queue_highest_first() {
        val queue = listOf(q(0, 1, "a"), q(1, 2, "b"), q(2, 3, "c"), q(3, 4, "d"))
        assertEquals(QueuePlan.Remove(listOf(2, 0)), QueueCleanup.plan(queue, setOf(3L), setOf("a")))
    }

    @Test fun an_entry_is_found_by_location_or_by_id() {
        val queue = listOf(q(0, 1, ""), q(1, 2, "b"))
        assertEquals(QueuePlan.Remove(listOf(0)), QueueCleanup.plan(queue, setOf(1L), emptySet()))
        assertEquals(QueuePlan.Remove(listOf(1)), QueueCleanup.plan(queue, emptySet(), setOf("b")))
    }

    @Test fun a_streamed_entry_is_never_taken_for_a_file_by_its_id() {
        val queue = listOf(q(0, 5, "stream:https://x", stream = true), q(1, 6, "b"))
        assertEquals(QueuePlan.None, QueueCleanup.plan(queue, setOf(5L), setOf("a")))
    }

    @Test fun nothing_to_do_when_the_file_is_not_queued() {
        assertEquals(QueuePlan.None, QueueCleanup.plan(listOf(q(0, 1, "a")), setOf(9L), setOf("z")))
        assertEquals(QueuePlan.None, QueueCleanup.plan(emptyList(), setOf(9L), setOf("z")))
    }

    @Test fun the_player_stops_when_every_entry_is_gone() {
        assertEquals(QueuePlan.StopAll, QueueCleanup.plan(listOf(q(0, 1, "a")), setOf(1L), emptySet()))
        assertEquals(QueuePlan.StopAll, QueueCleanup.plan(listOf(q(0, 1, "a"), q(1, 2, "b")), emptySet(), setOf("a", "b")))
    }

    @Test fun a_zero_id_matches_nothing() {
        assertEquals(QueuePlan.None, QueueCleanup.plan(listOf(q(0, 0, "")), setOf(0L), setOf("")))
    }
}

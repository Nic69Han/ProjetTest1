package app.grappin

import app.grappin.ui.PlayerLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sizes of the player page: cover as wide as the phone allows, controls budget, never negative or larger than the room. */
class PlayerLayoutTest {
    // The room left to the page: the window minus the status bar (24) and the navigation bar (16 for gestures).
    private fun room(h: Int) = h - 40f

    private fun music(w: Int, h: Int, stream: Boolean = false, fs: Float = 1f) =
        PlayerLayout.portrait(w.toFloat(), room(h), PlayerLayout.Kind.MUSIC, stream, fs)

    @Test fun tall_phones_get_a_full_width_cover() {
        for ((w, h) in listOf(390 to 844, 412 to 915)) {
            val m = music(w, h)
            assertEquals(w.toFloat(), m.cover, 0.01f)
            assertTrue("full bleed on $w x $h", m.fullBleed)
        }
    }

    @Test fun a_390_phone_is_about_46_percent_of_the_height_and_1_7_times_the_old_square() {
        val m = music(390, 844)
        assertEquals(390f, m.cover, 0.01f)
        assertTrue(m.cover / 844f in 0.44f..0.48f)
        assertTrue(m.cover / 302f > 1.28f) // the old square was 302 dp
    }

    @Test fun a_short_screen_shrinks_the_cover_and_keeps_it_centred() {
        val m = music(360, 640)
        assertTrue(m.cover in 250f..330f)
        assertFalse(m.fullBleed)
        val stream = music(360, 640, stream = true)
        assertTrue(stream.cover < m.cover) // the status row takes room
    }

    @Test fun a_foldable_and_a_tablet_cap_the_content_width() {
        val fold = music(673, 841)
        assertEquals(560f, fold.contentWidth, 0.01f)
        assertTrue(fold.cover <= 560f && fold.cover > 400f)
        assertFalse(fold.fullBleed)
        val tablet = music(800, 1280)
        assertEquals(560f, tablet.cover, 0.01f)
        assertEquals(560f, tablet.contentWidth, 0.01f)
    }

    @Test fun a_very_short_window_never_goes_below_the_minimum_nor_above_the_width() {
        val split = PlayerLayout.portrait(360f, 300f, PlayerLayout.Kind.MUSIC, true)
        assertEquals(PlayerLayout.MIN_COVER, split.cover, 0.01f)
        val tiny = PlayerLayout.portrait(100f, 50f, PlayerLayout.Kind.MUSIC, true)
        assertTrue(tiny.cover in 0f..100f)
    }

    @Test fun nothing_is_ever_negative_or_larger_than_the_room() {
        for (w in listOf(0, 1, 120, 320, 360, 390, 412, 600, 673, 800, 1200)) for (h in listOf(0, 50, 200, 400, 640, 844, 915, 1280)) for (k in PlayerLayout.Kind.values()) for (fs in listOf(1f, 1.3f, 2f)) {
            val m = PlayerLayout.portrait(w.toFloat(), h.toFloat(), k, true, fs)
            assertTrue("cover $w x $h", m.cover >= 0f && m.cover <= w.toFloat() && m.cover <= PlayerLayout.MAX_CONTENT)
            assertTrue(m.contentWidth >= 0f && m.contentWidth <= w.toFloat())
            val v = PlayerLayout.video(w.toFloat(), h.toFloat(), 16f / 9f, true, fs)
            assertTrue("video $w x $h", v.width >= 0f && v.height >= 0f && v.width <= w.toFloat() + 0.01f)
        }
    }

    @Test fun the_controls_budget_grows_with_the_font_and_the_status_row() {
        val base = PlayerLayout.controlsBudget(PlayerLayout.Kind.MUSIC, false)
        assertEquals(298f, base, 0.01f)
        assertEquals(346f, PlayerLayout.controlsBudget(PlayerLayout.Kind.MUSIC, true), 0.01f)
        assertTrue(PlayerLayout.controlsBudget(PlayerLayout.Kind.MUSIC, false, 1.3f) > base)
        assertTrue(PlayerLayout.controlsBudget(PlayerLayout.Kind.MUSIC, false, 1.3f) < base * 1.2f)
        // a live station has no seek bar
        assertEquals(base - PlayerLayout.SEEK, PlayerLayout.controlsBudget(PlayerLayout.Kind.MUSIC, false, seek = false), 0.01f)
        // a book has its chapter row and a two-line title
        assertTrue(PlayerLayout.controlsBudget(PlayerLayout.Kind.BOOK, true) > PlayerLayout.controlsBudget(PlayerLayout.Kind.MUSIC, true))
    }

    @Test fun a_book_cover_is_still_near_full_width_on_a_tall_phone() {
        val m = PlayerLayout.portrait(412f, room(915), PlayerLayout.Kind.BOOK, true)
        assertEquals(412f, m.cover, 0.01f)
        val m2 = PlayerLayout.portrait(390f, room(844), PlayerLayout.Kind.BOOK, true)
        assertTrue(m2.cover > 370f)
    }

    @Test fun a_video_is_edge_to_edge_in_16_9() {
        val v = PlayerLayout.video(390f, room(844), 16f / 9f, false)
        assertEquals(390f, v.width, 0.01f)
        assertEquals(390f * 9f / 16f, v.height, 0.5f) // 219 dp, not the old 192
        val portraitVideo = PlayerLayout.video(390f, room(844), 9f / 16f, false)
        assertTrue(portraitVideo.height > 219f && portraitVideo.width < 390f)
        assertEquals(portraitVideo.height * (9f / 16f), portraitVideo.width, 0.5f)
    }

    @Test fun landscape_cover_fits_the_left_half() {
        val c = PlayerLayout.landscapeCover(844f, 390f)
        assertTrue(c <= 374f && c <= 844f / 2f - 24f && c >= 120f)
        assertTrue(PlayerLayout.landscapeCover(0f, 0f) >= 0f)
        assertTrue(PlayerLayout.landscapeCover(300f, 100f) <= 100f)
    }

    private fun src(name: String) = java.io.File("src/main/java/app/grappin/ui/$name").let { if (it.isFile) it else java.io.File("app/src/main/java/app/grappin/ui/$name") }.readText()

    /** The budget is the sum of the real rows: when a row of the page changes size, this fails until the constant follows. */
    @Test fun the_budget_follows_the_sizes_of_the_real_rows() {
        val music = src("FullPlayerMusic.kt"); val ui = src("PlayerUi.kt"); val book = src("AudiobookPlayerUi.kt")
        val stream = src("StreamUi.kt"); val wave = src("WaveformSeekBar.kt"); val options = src("PlayerOptions.kt")
        // The header: 48 dp buttons, a little air under them.
        assertTrue(ui.contains("size: Dp = 48.dp")) // PlayerIconButton
        assertTrue(PlayerLayout.HEADER in 48f..56f)
        // One 24 sp title line (29 sp high), the artist line, the 48 dp heart and "⋯": the portrait title row never takes a second line.
        assertTrue(music.contains("titleLines: Int = 1"))
        assertTrue(music.contains("fontSize = 24.sp, lineHeight = 29.sp"))
        assertTrue(options.contains("modifier.size(48.dp).clip(CircleShape).testTag(\"player_more\")"))
        assertTrue(PlayerLayout.TITLE_BLOCK >= 8f + 29f + 2f + 22f)
        // A book's chapter: two 26 sp lines and its book line.
        assertTrue(book.contains("fontSize = 22.sp, lineHeight = 26.sp"))
        assertTrue(PlayerLayout.BOOK_TITLE_BLOCK >= 8f + 2 * 26f + 3f + 20f)
        // The status row is a 48 dp touch row ("Keep").
        assertTrue(stream.contains("modifier.minimumInteractiveComponentSize()"))
        assertEquals(48f, PlayerLayout.STATUS_ROW, 0.01f)
        // The waveform is 48 dp with its times under it.
        assertTrue(wave.contains("barHeight: androidx.compose.ui.unit.Dp = 48.dp"))
        assertTrue(PlayerLayout.SEEK >= 48f + 8f + 18f)
        // The play button of the three pages is 72 dp.
        for (f in listOf(music, ui, book)) assertTrue(f.contains("Modifier.size(72.dp).clip(CircleShape)"))
        assertTrue(PlayerLayout.TRANSPORT >= 72f + 4f)
        // The bottom padding is the constant itself.
        for (f in listOf(music, ui, book)) assertTrue(f.contains("bottom = PlayerLayout.BOTTOM_PAD.dp"))
    }
}

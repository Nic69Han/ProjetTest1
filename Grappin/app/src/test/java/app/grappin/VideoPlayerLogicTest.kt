package app.grappin

import app.grappin.player.Chapter
import app.grappin.player.ChapterParsers
import app.grappin.player.ChapterStore
import app.grappin.player.Chapters
import app.grappin.player.LangTrack
import app.grappin.player.Mp4Chapters
import app.grappin.player.PipPlan
import app.grappin.player.PlaybackSpeeds
import app.grappin.player.PlayerPrefs
import app.grappin.player.SkipIntro
import app.grappin.player.PlaybackPrefs
import app.grappin.player.SpeedMemory
import app.grappin.player.SubtitleBackground
import app.grappin.player.SubtitleEdge
import app.grappin.player.SubtitleSelection
import app.grappin.player.SubtitleStyle
import app.grappin.player.VideoGestureRules
import app.grappin.player.VideoGestures
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/** The complete video player: gestures, chapters, skip intro, subtitles, speed, picture-in-picture. Pure logic and structure. */
class VideoPlayerLogicTest {
    // ---------------------------------------------------------------- gestures
    @Test fun the_edge_strips_belong_to_the_system() {
        assertTrue(VideoGestureRules.inDeadZone(10f, 400f, 1000f, 800f, 60f))
        assertTrue(VideoGestureRules.inDeadZone(950f, 400f, 1000f, 800f, 60f))
        assertFalse(VideoGestureRules.inDeadZone(100f, 400f, 1000f, 800f, 60f))
        assertTrue(VideoGestureRules.inDeadZone(500f, 5f, 1000f, 800f, 60f, verticalPx = 40f))
        assertFalse(VideoGestureRules.inDeadZone(500f, 5f, 1000f, 800f, 60f))
    }

    @Test fun the_system_gesture_areas_widen_the_strips_where_they_cover_the_picture() {
        val g = VideoGestureRules.Edges(left = 90f, top = 0f, right = 90f, bottom = 70f)
        // A picture across the whole window (fullscreen): the back gesture is wider than the 24 dp minimum.
        val full = VideoGestureRules.deadEdges(0f, 0f, 2400f, 1080f, 2400f, 1080f, g, minSide = 60f, minVertical = 40f)
        assertEquals(90f, full.left, 0f); assertEquals(90f, full.right, 0f); assertEquals(70f, full.bottom, 0f); assertEquals(40f, full.top, 0f)
        assertTrue(VideoGestureRules.inDeadZone(80f, 500f, 2400f, 1080f, full))
        assertFalse(VideoGestureRules.inDeadZone(100f, 500f, 2400f, 1080f, full))
        assertTrue(VideoGestureRules.inDeadZone(1200f, 1020f, 2400f, 1080f, full))
        // A picture inset from the window edges (a card in the page): only the minimum.
        val card = VideoGestureRules.deadEdges(120f, 300f, 840f, 470f, 1080f, 2400f, g, minSide = 60f, minVertical = 40f)
        assertEquals(60f, card.left, 0f); assertEquals(60f, card.right, 0f); assertEquals(40f, card.bottom, 0f)
        // Never more than a quarter of the picture.
        val tiny = VideoGestureRules.deadEdges(0f, 0f, 200f, 100f, 200f, 100f, g, minSide = 60f, minVertical = 40f)
        assertEquals(50f, tiny.left, 0f); assertEquals(25f, tiny.top, 0f)
    }

    @Test fun the_picture_keeps_only_the_drags_it_uses() {
        assertTrue(VideoGestureRules.owns(VideoGestureRules.Axis.HORIZONTAL, VideoGestureRules.Region.CENTER, live = false))
        assertFalse(VideoGestureRules.owns(VideoGestureRules.Axis.HORIZONTAL, VideoGestureRules.Region.CENTER, live = true))
        assertTrue(VideoGestureRules.owns(VideoGestureRules.Axis.VERTICAL, VideoGestureRules.Region.BRIGHTNESS, live = false))
        assertTrue(VideoGestureRules.owns(VideoGestureRules.Axis.VERTICAL, VideoGestureRules.Region.VOLUME, live = true))
        // The middle third's vertical drag is the page's swipe (closing the player).
        assertFalse(VideoGestureRules.owns(VideoGestureRules.Axis.VERTICAL, VideoGestureRules.Region.CENTER, live = false))
        assertFalse(VideoGestureRules.owns(VideoGestureRules.Axis.NONE, VideoGestureRules.Region.VOLUME, live = false))
    }

    @Test fun the_surface_is_read_in_thirds() {
        assertEquals(VideoGestureRules.Region.BRIGHTNESS, VideoGestureRules.region(100f, 900f))
        assertEquals(VideoGestureRules.Region.CENTER, VideoGestureRules.region(450f, 900f))
        assertEquals(VideoGestureRules.Region.VOLUME, VideoGestureRules.region(800f, 900f))
        assertEquals(VideoGestureRules.Region.CENTER, VideoGestureRules.region(10f, 0f))
    }

    @Test fun the_larger_axis_decides_after_the_slop() {
        assertEquals(VideoGestureRules.Axis.NONE, VideoGestureRules.axis(3f, 4f, 10f))
        assertEquals(VideoGestureRules.Axis.HORIZONTAL, VideoGestureRules.axis(30f, 12f, 10f))
        assertEquals(VideoGestureRules.Axis.VERTICAL, VideoGestureRules.axis(5f, -30f, 10f))
    }

    @Test fun brightness_and_volume_follow_the_finger_and_stay_in_range() {
        // Up is brighter; 70 % of the height covers the whole range.
        assertEquals(1f, VideoGestureRules.brightness(0.3f, -1000f, 1000f), 0f)
        assertEquals(0.01f, VideoGestureRules.brightness(0.3f, 1000f, 1000f), 0f)
        assertEquals(0.5f, VideoGestureRules.brightness(0.5f, 0f, 1000f), 0.001f)
        assertEquals(0.6f, VideoGestureRules.brightness(0.5f, -70f, 1000f), 0.001f)
        assertEquals(10f, VideoGestureRules.volume(5f, -2000f, 1000f, 10), 0f)
        assertEquals(0f, VideoGestureRules.volume(5f, 2000f, 1000f, 10), 0f)
        assertEquals(6f, VideoGestureRules.volume(5f, -70f, 1000f, 10), 0.001f)
        assertEquals(0.4f, VideoGestureRules.brightness(0.4f, 10f, 0f), 0f)
        assertEquals(50, VideoGestureRules.percent(5, 10))
        assertEquals(0, VideoGestureRules.percent(5, 0))
    }

    @Test fun accessibility_steps_move_by_a_tenth() {
        assertEquals(0.6f, VideoGestureRules.brightnessStep(0.5f, 1), 0.001f)
        assertEquals(0.01f, VideoGestureRules.brightnessStep(0.02f, -1), 0f)
        assertEquals(9, VideoGestureRules.volumeStep(7, 15, 1))
        assertEquals(15, VideoGestureRules.volumeStep(15, 15, 1))
        assertEquals(0, VideoGestureRules.volumeStep(0, 15, -1))
        // A small range still moves by at least one notch.
        assertEquals(4, VideoGestureRules.volumeStep(3, 5, 1))
    }

    @Test fun a_horizontal_drag_seeks_inside_the_media() {
        // A full width is at most three minutes, less for a short media.
        assertEquals(90_000L, VideoGestureRules.seekTarget(0, 500f, 1000f, 600_000))
        assertEquals(60_000L + 90_000L, VideoGestureRules.seekTarget(60_000, 500f, 1000f, 600_000))
        assertEquals(0L, VideoGestureRules.seekTarget(10_000, -5000f, 1000f, 600_000))
        assertEquals(600_000L, VideoGestureRules.seekTarget(590_000, 5000f, 1000f, 600_000))
        assertEquals(10_000L, VideoGestureRules.seekTarget(10_000, 400f, 1000f, 0))
        assertEquals("+0:12", VideoGestureRules.signedDelta(12_000))
        assertEquals("-1:05", VideoGestureRules.signedDelta(-65_000))
    }

    @Test fun a_long_press_plays_at_double_speed_and_gives_back_the_old_one() {
        assertEquals(2f, VideoGestureRules.heldSpeed(1f), 0f)
        assertEquals(2f, VideoGestureRules.heldSpeed(0.5f), 0f)
        assertEquals(3f, VideoGestureRules.heldSpeed(3f), 0f)
        assertEquals(1.25f, VideoGestureRules.restoredSpeed(1.25f), 0f)
        assertEquals(3f, VideoGestureRules.restoredSpeed(9f), 0f)
    }

    private fun sequence() = VideoGestureRules.TapSequence(doubleTapMs = 300, accumulateMs = 700)
    private val left = VideoGestures.Zone.LEFT
    private val right = VideoGestures.Zone.RIGHT

    @Test fun one_tap_waits_then_two_taps_skip() {
        val s = sequence()
        assertEquals(VideoGestureRules.TapSequence.Outcome.Pending, s.onTap(right, 1_000))
        assertEquals(VideoGestureRules.TapSequence.Outcome.Skip(right, 1), s.onTap(right, 1_200))
    }

    @Test fun taps_after_a_double_tap_add_up_until_the_window_closes() {
        val s = sequence()
        s.onTap(right, 0)
        assertEquals(VideoGestureRules.TapSequence.Outcome.Skip(right, 1), s.onTap(right, 200))
        assertEquals(VideoGestureRules.TapSequence.Outcome.Skip(right, 2), s.onTap(right, 600))
        assertEquals(VideoGestureRules.TapSequence.Outcome.Skip(right, 3), s.onTap(right, 1_200))
        // The window (700 ms) closed: a new first tap.
        assertEquals(VideoGestureRules.TapSequence.Outcome.Pending, s.onTap(right, 2_500))
    }

    @Test fun the_other_half_starts_again_and_a_slow_second_tap_is_not_a_double_tap() {
        val s = sequence()
        s.onTap(right, 0); s.onTap(right, 100)
        assertEquals(VideoGestureRules.TapSequence.Outcome.Pending, s.onTap(left, 300))
        assertEquals(VideoGestureRules.TapSequence.Outcome.Pending, s.onTap(left, 900))
        s.reset()
        assertEquals(VideoGestureRules.TapSequence.Outcome.Pending, s.onTap(left, 1_000))
    }

    @Test fun the_accumulated_skip_is_signed_and_counted() {
        assertEquals(-30_000L, VideoGestureRules.accumulatedSkipMs(left, 3, 10_000))
        assertEquals(20_000L, VideoGestureRules.accumulatedSkipMs(right, 2, 10_000))
        assertEquals(10_000L, VideoGestureRules.accumulatedSkipMs(right, 0, 10_000))
    }

    // ---------------------------------------------------------------- chapters
    private fun ch(vararg t: Pair<Long, String>) = t.map { (s, n) -> Chapter(s, s, n) }

    @Test fun chapters_are_sorted_ends_filled_and_a_single_one_is_none() {
        val list = Chapters.normalize(ch(60_000L to "B", 0L to "A", 120_000L to "C"), 180_000)
        assertEquals(listOf("A", "B", "C"), list.map { it.title })
        assertEquals(listOf(60_000L, 120_000L, 180_000L), list.map { it.endMs })
        assertTrue(Chapters.normalize(ch(0L to "Only"), 100_000).isEmpty())
        assertTrue(Chapters.normalize(emptyList(), 100_000).isEmpty())
        // Duplicated starts and starts past the end are dropped.
        assertEquals(2, Chapters.normalize(ch(0L to "A", 0L to "A2", 50_000L to "B", 500_000L to "Z"), 100_000).size)
    }

    @Test fun the_chapter_at_a_position_and_the_bar_segments() {
        val list = Chapters.normalize(ch(0L to "A", 60_000L to "B", 120_000L to "C"), 180_000)
        assertEquals(0, Chapters.indexAt(list, 0))
        assertEquals(1, Chapters.indexAt(list, 60_000))
        assertEquals(2, Chapters.indexAt(list, 179_000))
        assertEquals(2, Chapters.indexAt(list, 999_999))
        assertEquals(-1, Chapters.indexAt(emptyList(), 5))
        val f = Chapters.fractions(list, 180_000)
        assertEquals(3, f.size)
        assertEquals(1f / 3f, f[0].second, 0.001f)
        assertEquals(1f, f[2].second, 0.001f)
        assertTrue(Chapters.fractions(list, 0).isEmpty())
        assertEquals("B", Chapters.atFraction(list, 180_000, 0.4f)?.title)
        assertNull(Chapters.atFraction(emptyList(), 180_000, 0.4f))
        assertEquals(60_000L, Chapters.nextStart(list, 10_000))
        assertNull(Chapters.nextStart(list, 130_000))
    }

    @Test fun yt_dlp_chapters_are_read_from_the_info_json() {
        val json = JSONArray("""[{"start_time":0.0,"end_time":95.5,"title":"Intro"},{"start_time":95.5,"end_time":600.0,"title":" La montagne "},{"title":"no start"}]""")
        val list = ChapterParsers.fromYtDlp(json, 1_200_000)
        assertEquals(2, list.size)
        assertEquals("Intro", list[0].title)
        assertEquals(95_500L, list[0].endMs)
        assertEquals("La montagne", list[1].title)
        assertEquals(1_200_000L, list[1].endMs)
        assertTrue(ChapterParsers.fromYtDlp(null, 1000).isEmpty())
        assertTrue(ChapterParsers.fromYtDlp(JSONArray("[]"), 1000).isEmpty())
    }

    @Test fun newpipe_segments_become_chapters() {
        val list = ChapterParsers.fromSegments(listOf("Start" to 0, "Middle" to 125, "End" to 300), 400_000)
        assertEquals(listOf(0L, 125_000L, 300_000L), list.map { it.startMs })
        assertEquals(400_000L, list.last().endMs)
        assertTrue(ChapterParsers.fromSegments(listOf("Only" to 0), 400_000).isEmpty())
    }

    @Test fun the_store_remembers_by_address_and_forgets_an_empty_list() {
        val l = Chapters.normalize(ch(0L to "A", 10_000L to "B"), 20_000)
        ChapterStore.put("https://x.test/v1", l)
        assertEquals(2, ChapterStore.get("https://x.test/v1").size)
        ChapterStore.put("https://x.test/v1", emptyList())
        assertTrue(ChapterStore.get("https://x.test/v1").isEmpty())
        assertTrue(ChapterStore.get("").isEmpty())
    }

    @Test fun the_store_tells_when_new_chapters_arrive() {
        val before = ChapterStore.version.value
        val l = Chapters.normalize(ch(0L to "A", 10_000L to "B"), 20_000)
        ChapterStore.put("https://x.test/v2", l)
        assertTrue(ChapterStore.version.value > before)
        val after = ChapterStore.version.value
        ChapterStore.put("https://x.test/v2", l)
        assertEquals(after, ChapterStore.version.value)
    }

    @Test fun huge_lists_and_marked_up_titles_are_tamed() {
        val many = (0 until 5000).map { Chapter(it * 1000L, it * 1000L, "C$it") }
        assertEquals(Chapters.MAX, Chapters.normalize(many, 10_000_000).size)
        assertEquals("Le début", Chapters.cleanTitle("  <b>Le</b>\u0000 début\n "))
        val arr = JSONArray().put(org.json.JSONObject().put("start_time", "soon").put("title", "x")).put("junk").put(org.json.JSONObject().put("title", "no start"))
        assertTrue(ChapterParsers.fromYtDlp(arr, 100_000).isEmpty())
    }

    private fun box(type: String, body: ByteArray): ByteArray {
        val o = ByteArrayOutputStream(); val d = DataOutputStream(o)
        d.writeInt(8 + body.size); d.writeBytes(type); d.write(body)
        return o.toByteArray()
    }

    private fun chpl(vararg c: Pair<Double, String>): ByteArray {
        val o = ByteArrayOutputStream(); val d = DataOutputStream(o)
        d.writeInt(0x01000000); d.writeInt(0); d.writeByte(c.size)
        c.forEach { (sec, title) -> d.writeLong((sec * 10_000_000).toLong()); val b = title.toByteArray(); d.writeByte(b.size); d.write(b) }
        return box("chpl", o.toByteArray())
    }

    @Test fun mp4_chapter_atoms_are_read() {
        val moov = box("mvhd", ByteArray(4)) + box("udta", chpl(0.0 to "Intro", 95.0 to "Café", 300.0 to "End"))
        val list = Mp4Chapters.parseMoov(moov, 600_000)
        assertEquals(listOf("Intro", "Café", "End"), list.map { it.title })
        assertEquals(95_000L, list[1].startMs)
        assertTrue(Mp4Chapters.parseMoov(box("mvhd", ByteArray(4)), 600_000).isEmpty())
        assertTrue(Mp4Chapters.parseMoov(ByteArray(3), 600_000).isEmpty())
    }

    @Test fun a_file_with_a_moov_box_is_read_from_disk() {
        val moov = box("moov", box("udta", chpl(0.0 to "A", 10.0 to "B")))
        val f = File.createTempFile("chap", ".mp4").apply { writeBytes(box("ftyp", ByteArray(8)) + box("free", ByteArray(5)) + moov); deleteOnExit() }
        assertEquals(listOf("A", "B"), Mp4Chapters.read(f.path, 30_000).map { it.title })
        assertTrue(Mp4Chapters.read("/no/such/file.mp4", 30_000).isEmpty())
    }

    @Test fun the_moov_box_at_the_end_after_a_64_bit_media_box_is_found() {
        val mdatBody = ByteArray(1000)
        val o = ByteArrayOutputStream(); val d = DataOutputStream(o)
        d.writeInt(1); d.writeBytes("mdat"); d.writeLong(16L + mdatBody.size); d.write(mdatBody)
        val moov = box("moov", box("mvhd", ByteArray(100)) + box("udta", chpl(0.0 to "Intro", 30.0 to "Main")))
        val f = File.createTempFile("chap", ".mp4").apply { writeBytes(box("ftyp", ByteArray(8)) + o.toByteArray() + moov); deleteOnExit() }
        assertEquals(listOf("Intro", "Main"), Mp4Chapters.read(f.path, 60_000).map { it.title })
        // The chapters as written, fitted later to the duration (unknown at first: the last one must not stay zero long once it is known).
        val raw = Mp4Chapters.readRaw(f.path)
        assertEquals(2, raw.size)
        assertEquals(60_000L, Chapters.normalize(raw, 60_000).last().endMs)
    }

    @Test fun malformed_files_never_throw_nor_loop() {
        fun file(bytes: ByteArray) = File.createTempFile("bad", ".mp4").apply { writeBytes(bytes); deleteOnExit() }.path
        val o = ByteArrayOutputStream(); val d = DataOutputStream(o)
        // A 64-bit size with the top bit set (negative), a size past the end, a zero-size box, a box smaller than its header.
        d.writeInt(1); d.writeBytes("mdat"); d.writeLong(Long.MIN_VALUE + 5)
        assertTrue(Mp4Chapters.read(file(o.toByteArray()), 60_000).isEmpty())
        assertTrue(Mp4Chapters.read(file(box("ftyp", ByteArray(8)).copyOf(40)), 60_000).isEmpty())
        val past = ByteArrayOutputStream().also { DataOutputStream(it).apply { writeInt(Int.MAX_VALUE); writeBytes("moov"); write(ByteArray(10)) } }.toByteArray()
        assertTrue(Mp4Chapters.read(file(past), 60_000).isEmpty())
        val small = ByteArrayOutputStream().also { DataOutputStream(it).apply { writeInt(4); writeBytes("free"); write(ByteArray(10)) } }.toByteArray()
        assertTrue(Mp4Chapters.read(file(small), 60_000).isEmpty())
        // A chapter count larger than what follows, a title length past the end.
        val lying = ByteArrayOutputStream().also { DataOutputStream(it).apply { writeInt(0x01000000); writeInt(0); writeByte(200); writeLong(0); writeByte(250); writeBytes("ab") } }.toByteArray()
        assertTrue(Mp4Chapters.read(file(box("moov", box("udta", box("chpl", lying)))), 60_000).isEmpty())
        assertTrue(Mp4Chapters.read(file(ByteArray(0)), 60_000).isEmpty())
        // A directory is not a file.
        assertTrue(Mp4Chapters.read(System.getProperty("java.io.tmpdir"), 60_000).isEmpty())
    }

    // ---------------------------------------------------------------- skip intro
    @Test fun intro_titles_are_recognised_in_the_app_languages_and_common_ones() {
        listOf(
            "Intro", "Introduction", "Opening credits", "Recap", "Previously on", "Générique", "Générique de début", "Précédemment dans la série", "Introducción", "Apertura",
            "Introdução", "Abertura", "片头", "前情提要", "Vorspann", "Sigla", "Заставка", "オープニング", "Intro - 0:00", "[Intro]",
        ).forEach { assertTrue("should match: $it", SkipIntro.isIntroTitle(it)) }
    }

    @Test fun other_titles_are_not_intros() {
        listOf(
            "", "The mountain", "Introspection", "Open the box", "Conclusion", "Outro", "Générique de fin", "End credits", "Closing titles", "Interview", "Q&A", "Reopening",
            // Content whose title starts with the word: a lesson, a speech, a foreword, a recap of the news.
            "Introduction to Kotlin", "Introduction à la programmation", "Opening statement", "Opening remarks", "Avant-propos", "Recap of the week's news",
            "Intro + sponsor", "Prologue", "Cold open", "开场白", "Ending", "片尾曲", "Créditos finales", "Abspann",
        ).forEach { assertFalse("should not match: $it", SkipIntro.isIntroTitle(it)) }
    }

    @Test fun real_openings_in_many_languages_are_recognised() {
        mapOf(
            "Intro" to SkipIntro.Kind.STRONG, "INTRO MUSIC" to SkipIntro.Kind.STRONG, "Intro / Générique" to SkipIntro.Kind.STRONG, "00:00 Intro" to SkipIntro.Kind.STRONG,
            "Générique" to SkipIntro.Kind.STRONG, "Previously on Breaking Bad" to SkipIntro.Kind.STRONG, "Recap" to SkipIntro.Kind.STRONG,
            "Dans les épisodes précédents" to SkipIntro.Kind.STRONG, "Anteriormente en La casa de papel" to SkipIntro.Kind.STRONG, "Abertura" to SkipIntro.Kind.STRONG,
            "Was bisher geschah" to SkipIntro.Kind.STRONG, "Sigla iniziale" to SkipIntro.Kind.STRONG, "Начальные титры" to SkipIntro.Kind.STRONG, "片头曲" to SkipIntro.Kind.STRONG,
            "Introduction" to SkipIntro.Kind.WEAK, "Introducción" to SkipIntro.Kind.WEAK, "Einleitung" to SkipIntro.Kind.WEAK,
        ).forEach { (t, k) -> assertEquals(t, k, SkipIntro.introKind(t)) }
    }

    @Test fun an_introduction_counts_only_when_short_and_an_intro_only_when_at_the_start() {
        // A documentary's two-minute introduction is content; a 40 s one is a jingle.
        val doc = Chapters.normalize(ch(0L to "Introduction", 120_000L to "Part 1", 1_500_000L to "Part 2"), 3_000_000)
        assertNull(SkipIntro.offer(doc, 10_000, 3_000_000))
        val jingle = Chapters.normalize(ch(0L to "Introduction", 40_000L to "Part 1", 600_000L to "Part 2"), 1_200_000)
        assertNotNull(SkipIntro.offer(jingle, 10_000, 1_200_000))
        // An "Intro" of four minutes is not an opening.
        val long = Chapters.normalize(ch(0L to "Intro", 240_000L to "Main"), 3_600_000)
        assertNull(SkipIntro.offer(long, 10_000, 3_600_000))
        // A cold open then the credits, two minutes in: offered.
        val show = Chapters.normalize(ch(0L to "Cold open", 120_000L to "Opening credits", 170_000L to "Act 1", 1_300_000L to "Act 2"), 2_600_000)
        assertNull(SkipIntro.offer(show, 60_000, 2_600_000))
        assertEquals(170_000L, SkipIntro.offer(show, 130_000, 2_600_000)?.targetMs)
        // A short clip whose "Intro" chapter comes after its first quarter: not an opening.
        val clip = Chapters.normalize(ch(0L to "Song", 100_000L to "Intro", 130_000L to "More"), 300_000)
        assertNull(SkipIntro.offer(clip, 110_000, 300_000))
        // Once the person jumped (or played) past the chapter, the pill is gone; seeking back brings it back.
        assertNull(SkipIntro.offer(jingle, 40_000, 1_200_000))
        assertNotNull(SkipIntro.offer(jingle, 5_000, 1_200_000))
    }

    private val chaptersWithIntro = Chapters.normalize(ch(0L to "Intro", 45_000L to "La montagne", 600_000L to "Générique"), 1_200_000)

    @Test fun the_pill_is_offered_during_the_intro_chapter_and_jumps_to_its_end() {
        val o = SkipIntro.offer(chaptersWithIntro, 10_000, 1_200_000)
        assertNotNull(o)
        assertEquals(45_000L, o!!.targetMs)
        assertEquals(0, o.chapterIndex)
        assertNull(SkipIntro.offer(chaptersWithIntro, 44_000, 1_200_000))
        assertNull(SkipIntro.offer(chaptersWithIntro, 100_000, 1_200_000))
    }

    @Test fun no_pill_when_off_late_in_the_media_or_when_the_chapter_is_most_of_it() {
        assertNull(SkipIntro.offer(chaptersWithIntro, 10_000, 1_200_000, enabled = false))
        assertNull(SkipIntro.offer(chaptersWithIntro, 900_000, 1_200_000)) // end credits are not an intro
        val late = Chapters.normalize(ch(0L to "Start", 900_000L to "Intro", 960_000L to "Rest"), 1_200_000)
        assertNull(SkipIntro.offer(late, 910_000, 1_200_000))
        val huge = Chapters.normalize(ch(0L to "Intro", 700_000L to "Rest"), 1_000_000)
        assertNull(SkipIntro.offer(huge, 10_000, 1_000_000))
        assertNull(SkipIntro.offer(emptyList(), 10_000, 1_000_000))
        val lastOnly = Chapters.normalize(ch(0L to "Talk", 100_000L to "Intro"), 130_000)
        assertNull(SkipIntro.offer(lastOnly, 110_000, 130_000))
    }

    // ---------------------------------------------------------------- subtitles
    private val tracks = listOf(LangTrack(1, "en"), LangTrack(2, "fr-CA"), LangTrack(3, "es"))

    @Test fun the_content_language_is_chosen_first_then_english() {
        assertEquals(2, SubtitleSelection.pick(tracks, SubtitleSelection.AUTO, "fr")?.index)
        assertEquals(1, SubtitleSelection.pick(tracks, SubtitleSelection.AUTO, "de", audioLanguage = "ja")?.index)
        // The sound does not say its language: only the person's own one, never English by default.
        assertNull(SubtitleSelection.pick(tracks, SubtitleSelection.AUTO, "de"))
        assertNull(SubtitleSelection.pick(tracks, SubtitleSelection.AUTO, "de", audioLanguage = "und"))
        assertEquals(3, SubtitleSelection.pick(tracks, SubtitleSelection.AUTO, "es")?.index)
        assertNull(SubtitleSelection.pick(listOf(LangTrack(9, "ja")), SubtitleSelection.AUTO, "fr"))
        assertNull(SubtitleSelection.pick(emptyList(), SubtitleSelection.AUTO, "fr"))
    }

    @Test fun a_stored_language_wins_and_off_means_none() {
        assertEquals(3, SubtitleSelection.pick(tracks, "es", "fr")?.index)
        assertEquals(2, SubtitleSelection.pick(tracks, "ja", "fr")?.index)
        assertNull(SubtitleSelection.pick(tracks, SubtitleSelection.OFF, "fr"))
        assertEquals(emptyList<String>(), SubtitleSelection.wanted(SubtitleSelection.OFF, "fr"))
        assertEquals(listOf("fr", "en"), SubtitleSelection.wanted(SubtitleSelection.AUTO, "fr"))
        assertEquals(listOf("es", "fr", "en"), SubtitleSelection.wanted("es", "fr"))
    }

    @Test fun sound_already_in_the_language_needs_no_subtitles_unless_chosen_by_hand() {
        assertNull(SubtitleSelection.pick(tracks, SubtitleSelection.AUTO, "fr", audioLanguage = "fr"))
        assertEquals(2, SubtitleSelection.pick(tracks, "fr", "fr", audioLanguage = "fr")?.index)
        assertEquals(1, SubtitleSelection.pick(tracks, SubtitleSelection.AUTO, "de", audioLanguage = "fr")?.index)
    }

    @Test fun the_choice_made_in_the_sheet_is_stored() {
        assertEquals("fr", SubtitleSelection.storeChoice(LangTrack(2, "fr-CA")))
        assertEquals(SubtitleSelection.OFF, SubtitleSelection.storeChoice(null))
        assertEquals(SubtitleSelection.AUTO, SubtitleSelection.storeChoice(LangTrack(2, null)))
    }

    @Test fun the_subtitle_style_round_trips_and_survives_garbage() {
        val s = SubtitleStyle(3, SubtitleBackground.SOLID, SubtitleEdge.SHADOW)
        assertEquals(s, SubtitleStyle.decode(s.encode()))
        assertEquals(SubtitleStyle(), SubtitleStyle.decode(null))
        assertEquals(SubtitleStyle(), SubtitleStyle.decode("nonsense"))
        assertEquals(3, SubtitleStyle.decode("9|DARK|OUTLINE").sizeStep)
        assertEquals(SubtitleBackground.DARK, SubtitleStyle.decode("1|PURPLE|NONE").background)
        // Four steps, growing.
        assertEquals(4, SubtitleStyle.SIZES.size)
        assertEquals(SubtitleStyle.SIZES.sorted(), SubtitleStyle.SIZES)
        assertEquals(0x00000000, SubtitleStyle(1, SubtitleBackground.NONE).backgroundArgb)
        assertEquals(0xFF000000.toInt(), SubtitleStyle(1, SubtitleBackground.SOLID).backgroundArgb)
    }

    // ---------------------------------------------------------------- speed
    @Test fun the_speeds_run_from_a_quarter_to_triple() {
        assertEquals(0.25f, PlaybackSpeeds.all.first(), 0f)
        assertEquals(3f, PlaybackSpeeds.all.last(), 0f)
        assertTrue(PlaybackSpeeds.all.contains(1f))
    }

    @Test fun videos_and_podcasts_each_remember_their_speed() {
        var p = PlaybackPrefs(defaultSpeed = 1f)
        p = SpeedMemory.remember(p, SpeedMemory.Kind.VIDEO, 1.5f)
        p = SpeedMemory.remember(p, SpeedMemory.Kind.PODCAST, 2f)
        p = SpeedMemory.remember(p, SpeedMemory.Kind.OTHER, 2.5f)
        assertEquals(1.5f, SpeedMemory.startSpeed(p, SpeedMemory.Kind.VIDEO), 0f)
        assertEquals(2f, SpeedMemory.startSpeed(p, SpeedMemory.Kind.PODCAST), 0f)
        assertEquals(1f, SpeedMemory.startSpeed(p, SpeedMemory.Kind.OTHER), 0f)
        assertEquals(3f, SpeedMemory.startSpeed(SpeedMemory.remember(p, SpeedMemory.Kind.VIDEO, 8f), SpeedMemory.Kind.VIDEO), 0f)
        assertEquals(SpeedMemory.Kind.VIDEO, SpeedMemory.kindOf(true, true))
        assertEquals(SpeedMemory.Kind.PODCAST, SpeedMemory.kindOf(false, true))
        assertEquals(SpeedMemory.Kind.OTHER, SpeedMemory.kindOf(false, false))
    }

    // ---------------------------------------------------------------- picture-in-picture
    @Test fun the_window_shape_stays_inside_what_the_system_takes() {
        assertEquals(16f / 9f, PipPlan.aspect(0f), 0.001f)
        assertEquals(PipPlan.MAX_ASPECT, PipPlan.aspect(5f), 0f)
        assertEquals(PipPlan.MIN_ASPECT, PipPlan.aspect(0.1f), 0f)
        assertEquals(1.5f, PipPlan.aspect(1.5f), 0f)
        assertEquals(16f / 9f, PipPlan.aspect(Float.NaN), 0.001f)
        // The system throws outside 1:2.39 .. 2.39:1.
        assertTrue(PipPlan.MIN_ASPECT >= 1f / 2.39f && PipPlan.MAX_ASPECT <= 2.39f)
        // The window is handed over as numerator / 1000: that fraction itself stays inside the limits at both ends.
        val tall = PipPlan.spec(0.1f, setting = false, isVideo = true, playing = false)
        assertTrue(tall.numerator.toFloat() / tall.denominator >= 1f / 2.39f)
        val wide = PipPlan.spec(5f, setting = false, isVideo = true, playing = false)
        assertTrue(wide.numerator.toFloat() / wide.denominator <= 2.39f)
    }

    @Test fun the_window_has_back_play_and_forward_and_enters_by_itself_only_for_a_playing_video() {
        val s = PipPlan.spec(16f / 9f, setting = true, isVideo = true, playing = true)
        assertEquals(listOf(PipPlan.Button.BACK, PipPlan.Button.PLAY_PAUSE, PipPlan.Button.FORWARD), s.buttons)
        assertTrue(s.autoEnter)
        assertEquals(1000, s.denominator)
        assertEquals(1777, s.numerator)
        assertFalse(PipPlan.spec(1f, setting = false, isVideo = true, playing = true).autoEnter)
        assertFalse(PipPlan.spec(1f, setting = true, isVideo = false, playing = true).autoEnter)
        assertFalse(PipPlan.spec(1f, setting = true, isVideo = true, playing = false).autoEnter)
        // A live picture cannot be skipped, but it can go on in the window.
        val live = PipPlan.spec(1f, setting = true, isVideo = true, playing = true, live = true)
        assertEquals(listOf(PipPlan.Button.PLAY_PAUSE), live.buttons)
        assertTrue(live.autoEnter)
        // Only from the video's own page (not the open row of a list, not the mini-player), never from the private section.
        assertFalse(PipPlan.spec(1f, setting = true, isVideo = true, playing = true, pageShown = false).autoEnter)
        assertFalse(PipPlan.spec(1f, setting = true, isVideo = true, playing = true, privateOpen = true).autoEnter)
        assertFalse(PipPlan.canEnter(isVideo = true, privateOpen = true))
        assertFalse(PipPlan.canEnter(isVideo = false, privateOpen = false))
        assertTrue(PipPlan.canEnter(isVideo = true, privateOpen = false))
    }

    private fun manifest(): String = File("src/main/AndroidManifest.xml").let { if (it.isFile) it else File("app/src/main/AndroidManifest.xml") }.readText()

    @Test fun the_manifest_lets_the_activity_float_and_resize_without_restarting() {
        val xml = manifest()
        val main = xml.substringAfter("android:name=\".MainActivity\"").substringBefore(">")
        assertTrue(main.contains("android:supportsPictureInPicture=\"true\""))
        assertTrue(main.contains("android:resizeableActivity=\"true\""))
        val changes = Regex("android:configChanges=\"([^\"]*)\"").find(main)!!.groupValues[1].split('|').toSet()
        listOf("orientation", "screenSize", "smallestScreenSize", "screenLayout").forEach { assertTrue("configChanges lacks $it", it in changes) }
    }

    @Test fun the_new_settings_default_on() {
        val p = PlayerPrefs()
        assertTrue(p.skipIntro)
        assertTrue(p.pip)
        assertEquals(SubtitleSelection.AUTO, p.subtitleLang)
        assertEquals(SubtitleStyle(), p.subtitleStyle)
    }
}

package app.grappin

import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.moments.*
import app.grappin.phone.Origin
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class MomentsTest {
    private val zone = ZoneId.of("Europe/Paris")
    private fun ms(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0, s: Int = 0) = LocalDateTime.of(y, m, d, h, min, s).atZone(zone).toInstant().toEpochMilli()
    private var n = 0
    private fun photo(at: Long, size: Long = 2_000_000, side: Int = 2000, origin: Origin = Origin.PHONE, name: String = "IMG_${n++}.jpg", folder: String = "Camera") =
        MomentItem("content://p/${n++}", name, false, at, side, size, 0, origin, folder)
    private fun clip(at: Long, dur: Long = 8_000, size: Long = 9_000_000) = MomentItem("content://v/${n++}", "VID_${n++}.mp4", true, at, 1080, size, dur, Origin.PHONE, "Camera")
    /** [count] photos spread one every 10 minutes from [h] o'clock of the day. */
    private fun day(y: Int, m: Int, d: Int, count: Int, h: Int = 9) = (0 until count).map { photo(ms(y, m, d, h, 0) + it * 600_000L + it * 7L, size = 1_000_000L + it * 10_007L) }

    // ---- clustering
    @Test fun aBusyDayIsAMomentAndAQuietOneIsNot() {
        val items = day(2025, 3, 5, 9) + day(2025, 3, 8, 3)
        val m = MomentClusters.cluster(items, ms(2026, 6, 1), zone)
        assertEquals(1, m.size)
        assertEquals(MomentKind.DAY, m[0].kind)
        assertEquals("2025-03-05..2025-03-05", m[0].id)
    }

    @Test fun twoDaysWithASaturdayAreAWeekend() {
        val m = MomentClusters.cluster(day(2025, 10, 11, 6) + day(2025, 10, 12, 5), ms(2026, 6, 1), zone)  // Sat + Sun
        assertEquals(listOf(MomentKind.WEEKEND), m.map { it.kind })
        assertEquals(2, m[0].dayCount)
    }

    @Test fun threeToSevenDaysAreATripAboveFifteenItems() {
        val trip = (13..16).flatMap { day(2025, 5, it, 5) }  // Tue..Fri, 20 items
        assertEquals(listOf(MomentKind.TRIP), MomentClusters.cluster(trip, ms(2026, 6, 1), zone).map { it.kind })
        val few = (13..15).flatMap { day(2025, 5, it, 4) }   // 12 items: too few
        assertTrue(MomentClusters.cluster(few, ms(2026, 6, 1), zone).isEmpty())
    }

    @Test fun aLongRunIsEverydayLifeOnlyBusyDaysCount() {
        val run = (1..12).flatMap { day(2025, 4, it, if (it == 5) 10 else 2) }
        val m = MomentClusters.cluster(run, ms(2026, 6, 1), zone)
        assertEquals(1, m.size); assertEquals(MomentKind.DAY, m[0].kind); assertEquals("2025-04-05..2025-04-05", m[0].id)
    }

    @Test fun twoWeekdaysAreNotAMomentTogether() {
        assertTrue(MomentClusters.cluster(day(2025, 5, 13, 5) + day(2025, 5, 14, 5), ms(2026, 6, 1), zone).isEmpty())
    }

    @Test fun nightPhotosBelongToTheEveningBefore() {
        val late = ms(2025, 3, 6, 1, 30)
        assertEquals(LocalDate.of(2025, 3, 5), MomentClusters.dayOf(late, zone))
        assertEquals(LocalDate.of(2025, 3, 6), MomentClusters.dayOf(ms(2025, 3, 6, 5), zone))
    }

    @Test fun aYearAgoComesFirstThenTheMostRecent() {
        val now = ms(2026, 6, 10)
        val items = day(2025, 6, 9, 9) + day(2026, 1, 20, 9) + day(2026, 5, 2, 9)
        val s = MomentClusters.suggest(items, now, zone = zone)
        assertEquals(listOf(MomentKind.YEAR_AGO, MomentKind.DAY, MomentKind.DAY), s.map { it.kind })
        assertEquals("2026-05-02..2026-05-02", s[1].id)
    }

    @Test fun hiddenMomentsAreNotSuggestedAndTheListIsCapped() {
        val items = (1..9).flatMap { day(2025, it, 5, 9) }
        assertEquals(MomentClusters.MAX_SUGGESTIONS, MomentClusters.suggest(items, ms(2026, 6, 1), zone = zone).size)
        val hide = setOf("2025-09-05..2025-09-05")
        assertTrue(MomentClusters.suggest(items, ms(2026, 6, 1), hide, zone).none { it.id in hide })
    }

    // ---- what counts
    private fun entry(type: LibraryType, name: String, origin: Origin = Origin.PHONE, folder: String = "Camera", at: Long = 1000) =
        LibraryEntry("content://x/$name", name, name.substringBeforeLast('.'), type, null, 1_000_000, at, folder, origin = origin, height = 1500, durationMs = 9000)

    @Test fun onlyPersonalPhotosAndClipsCount() {
        val es = listOf(
            entry(LibraryType.PHOTOS, "a.jpg"), entry(LibraryType.PHOTOS, "Screenshot_1.png", folder = "Screenshots"), entry(LibraryType.PHOTOS, "sticker.webp"),
            entry(LibraryType.VIDEOS, "v.mp4"), entry(LibraryType.VIDEOS, "dl.mp4", origin = Origin.GRAPPIN, folder = "Some channel"),
            entry(LibraryType.VIDEOS, "Film.mp4", origin = Origin.GRAPPIN, folder = "Moments"), entry(LibraryType.MUSIC, "s.mp3"),
            entry(LibraryType.PHOTOS, "g.jpg", origin = Origin.GRAPPIN, folder = "Gallery"), entry(LibraryType.PHOTOS, "nodate.jpg", at = 0),
        )
        assertEquals(listOf("a.jpg", "v.mp4", "g.jpg"), MomentSources.items(es).map { it.name })
    }

    @Test fun aFilmOfMomentsIsRecognised() {
        assertTrue(MomentsFolder.isFilm(entry(LibraryType.VIDEOS, "f.mp4", Origin.GRAPPIN, "Moments")))
        assertFalse(MomentsFolder.isFilm(entry(LibraryType.VIDEOS, "f.mp4", Origin.PHONE, "Moments")))
    }

    // ---- picking
    @Test fun aBurstKeepsItsBestShot() {
        val t = ms(2025, 3, 5)
        val burst = listOf(photo(t, size = 500_000, side = 1000), photo(t + 1000, size = 3_000_000, side = 3000), photo(t + 2000, size = 900_000, side = 1000), photo(t + 60_000_0, size = 1_234_567))
        val out = MomentPicker.withoutDuplicates(burst)
        assertEquals(2, out.size)
        assertEquals(3_000_000L, out[0].sizeBytes)
    }

    @Test fun aCopyOfTheSameFileIsDropped() {
        val t = ms(2025, 3, 5)
        val out = MomentPicker.withoutDuplicates(listOf(photo(t, size = 777), photo(t + 30_000, size = 777), photo(t + 40_000, size = 778)))
        assertEquals(2, out.size)
    }

    @Test fun pickKeepsAtMostTwentySpreadOverTheMomentWithSomeClips() {
        val photos = (0 until 60).map { photo(ms(2025, 3, 5, 8) + it * 900_000L, size = 1_000_000L + it * 97) }
        val clips = (0 until 10).map { clip(ms(2025, 3, 5, 8) + it * 5_400_000L + 123_000) }
        val picked = MomentPicker.pick(photos + clips)
        assertEquals(20, picked.size)
        assertEquals(picked.map { it.item.takenAt }, picked.map { it.item.takenAt }.sorted())
        assertEquals(5, picked.count { it.item.video })
        assertTrue(picked.first().item.takenAt < ms(2025, 3, 5, 10)); assertTrue(picked.last().item.takenAt > ms(2025, 3, 5, 20))
    }

    @Test fun pickKeepsEverythingWhenThereIsLittleAndDropsTooShortClips() {
        val items = day(2025, 3, 5, 9) + clip(ms(2025, 3, 5, 20), dur = 1500)
        assertEquals(9, MomentPicker.pick(items).size)
    }

    @Test fun aSharperPhotoScoresHigher() {
        assertTrue(MomentPicker.score(photo(0, size = 4_000_000, side = 3000)) > MomentPicker.score(photo(0, size = 100_000, side = 800)))
    }

    // ---- music
    private fun song(name: String, ms: Long = 200_000, loc: String = "content://m/$name", ext: String = "mp3", id: Long? = 1) =
        LibraryEntry(loc, "$name.$ext", name, LibraryType.MUSIC, null, 4_000_000, 1, "", mediaId = id, durationMs = ms)

    @Test fun musicNeverComesFromAStreamAProtectedFileOrAnUnplayableOne() {
        val all = listOf(song("ok"), song("stream", loc = "stream:https://x"), song("drm", ext = "m4p"), song("short", ms = 20_000), song("noid", id = null))
        assertEquals(listOf("ok"), MomentMusic.rank(all, emptySet(), emptyMap()).map { it.entry.title })
    }

    @Test fun favouritesThenRecentlyPlayedThenTheRest() {
        val all = listOf(song("a"), song("b"), song("c"), song("d"))
        val r = MomentMusic.rank(all, setOf("content://m/c"), mapOf("content://m/b" to 50L, "content://m/d" to 10L)).map { it.entry.title }
        assertEquals(listOf("c", "b", "d", "a"), r)
        assertEquals("c", (MomentMusic.choose(all, setOf("content://m/c"), emptyMap()) as MusicSource.Track).title)
    }

    @Test fun noMusicGivesTheCalmDefault() {
        assertEquals(MusicSource.Calm, MomentMusic.choose(emptyList(), emptySet(), emptyMap()))
    }

    @Test fun aTrackAtLeastAsLongAsTheFilmFitsBetter() {
        val r = MomentMusic.rank(listOf(song("short", 61_000), song("fit", 120_000)), emptySet(), emptyMap(), 90_000).map { it.entry.title }
        assertEquals("fit", r[0])
    }

    @Test fun calmPadIsQuietSilentAtTheEndsAndAValidWav() {
        val s = CalmPad.samples(8)
        assertEquals(8 * CalmPad.SAMPLE_RATE, s.size)
        assertTrue(CalmPad.peak(s) in 1000..(Short.MAX_VALUE / 2))
        assertTrue(Math.abs(s[0].toInt()) < 50); assertTrue(Math.abs(s.last().toInt()) < 50)
        val w = CalmPad.wav(s)
        assertEquals("RIFF", String(w, 0, 4)); assertEquals("WAVE", String(w, 8, 4)); assertEquals(44 + s.size * 2, w.size)
    }

    // ---- timeline
    private fun picked(photos: Int, clips: Int = 0): List<Picked> =
        (0 until photos).map { Picked(photo(it * 100_000L), 1.0 + it * 0.01) } + (0 until clips).map { Picked(clip(1_000_000L + it), 1.5) }

    @Test fun theFilmFitsTheMusicBetween30And60Seconds() {
        assertEquals(45_000, TimelinePlanner.targetMs(null))
        assertEquals(30_000, TimelinePlanner.targetMs(12_000)); assertEquals(60_000, TimelinePlanner.targetMs(240_000)); assertEquals(50_000, TimelinePlanner.targetMs(50_000))
        val t = TimelinePlanner.plan(picked(16, 4), 50_000)
        assertTrue("total ${t.totalMs}", t.totalMs in 44_000..50_000)
        assertEquals(2_000, t.endCardMs)
    }

    @Test fun clipsGetThreeToFiveSecondsAndPhotosTwoToFour() {
        val t = TimelinePlanner.plan(picked(14, 3), null)
        for (s in t.segments) if (s.item.video) assertTrue(s.durationMs in 3_000..5_000) else assertTrue(s.durationMs in 1_800..4_000)
        assertTrue(t.segments.filter { it.item.photo }.all { it.motion != Motion.NONE }); assertTrue(t.segments.filter { it.item.video }.all { it.motion == Motion.NONE })
    }

    @Test fun tooManyItemsDropTheWorstOnes() {
        val many = picked(40)
        val t = TimelinePlanner.plan(many, 30_000)
        assertTrue(t.totalMs <= 31_000); assertTrue(t.segments.size < 40)
        val lowest = many.minBy { it.score }.item
        assertTrue(t.segments.none { it.item == lowest })
    }

    @Test fun fewItemsAreShownLongerButNeverBeyondFourSeconds() {
        val t = TimelinePlanner.plan(picked(8), 45_000)
        assertTrue(t.segments.all { it.durationMs == 4_000L }); assertEquals(34_000, t.totalMs)
    }

    @Test fun aClipSegmentStartsInsideTheClipWithRoomLeft() {
        val c = clip(0, 10_000)
        assertEquals(2_500, TimelinePlanner.clipStart(c, 4_000))
        assertEquals(0, TimelinePlanner.clipStart(clip(0, 3_500), 3_500))
        assertEquals(1_000, TimelinePlanner.clipStart(clip(0, 5_000), 4_000))
    }

    @Test fun kenBurnsNeverShowsAnEdge() {
        for (m in Motion.entries) for (i in 0..20) {
            val p = MomentMotion.placement(m, i / 20f)
            assertTrue("$m $i", Math.abs(p.dx) <= p.scale - 1f + 1e-4f && Math.abs(p.dy) <= p.scale - 1f + 1e-4f)
        }
        assertEquals(1f, MomentMotion.placement(Motion.ZOOM_IN, 0f).scale, 1e-5f); assertTrue(MomentMotion.placement(Motion.ZOOM_IN, 1f).scale > 1.1f)
    }

    @Test fun piecesFadeThroughBlackAtTheirEnds() {
        assertEquals(0f, MomentMotion.brightness(0, 3000), 1e-5f); assertEquals(1f, MomentMotion.brightness(1500, 3000), 1e-5f)
        assertEquals(0f, MomentMotion.brightness(3000, 3000), 1e-5f); assertEquals(0.5f, MomentMotion.brightness(125, 3000), 1e-5f)
        assertEquals(1f, MomentMotion.brightness(0, 3000, fadeIn = false), 1e-5f)
    }

    @Test fun effectTimeIsUnderstoodRelativeOrAbsolute() {
        assertEquals(500, MomentMotion.localMs(500, 9000)); assertEquals(500, MomentMotion.localMs(9500, 9000)); assertEquals(500, MomentMotion.localMs(500, 0))
    }

    @Test fun musicFadesInQuicklyAndOutSlowly() {
        assertEquals(0f, MomentMotion.musicGain(0, 40_000), 1e-5f); assertEquals(1f, MomentMotion.musicGain(20_000, 40_000), 1e-5f)
        assertEquals(0.5f, MomentMotion.musicGain(39_000, 40_000), 1e-5f); assertEquals(0f, MomentMotion.musicGain(40_000, 40_000), 1e-5f)
    }

    @Test fun thePlanSurvivesItsTrip() {
        val tl = TimelinePlanner.plan(picked(10, 2), 40_000, musicStartMs = 5_000)
        val plan = RenderPlan("2025-03-05..2025-03-05", "Wednesday | 5 March & co", tl, MusicSource.Track("content://m/a b|c", "Song, \"x\"", null))
        val back = RenderPlanCodec.decode(RenderPlanCodec.encode(plan))!!
        assertEquals(plan, back)
        assertEquals(RenderPlan("i", "t", tl, MusicSource.Calm), RenderPlanCodec.decode(RenderPlanCodec.encode(RenderPlan("i", "t", tl, MusicSource.Calm))))
        assertNull(RenderPlanCodec.decode("garbage"))
    }

    // ---- end card and titles
    @Test fun theEndCardSignsDiscreetlyWithTheLink() {
        assertEquals(listOf("Made with Grappin", "github.com/Nic69Han/Grappin"), EndCard.lines(" Made with Grappin "))
        assertEquals("Fait avec Grappin\nhttps://github.com/Nic69Han/Grappin", EndCard.shareText("Fait avec Grappin"))
        assertEquals(listOf("x", EndCard.LINK), EndCard.shareText("x").lines())
    }

    @Test fun filmNamesAreSafeAndUnique() {
        assertEquals("Trip- Oct (2025-10-11).mp4", EndCard.fileName("Trip/ Oct", "2025-10-11..2025-10-13"))
        assertEquals("Moment (2025-10-11).mp4", EndCard.fileName("...", "2025-10-11..2025-10-11"))
    }

    @Test fun titlesAreDatesInTheLanguageOfThePerson() {
        val w = TitleWords("A year ago", { "Weekend of $it" }, { "Trip, $it" })
        fun m(k: MomentKind, a: String, b: String = a) = Moment(k, a, b, 0, 0, emptyList())
        assertEquals("Saturday 11 October", MomentTitles.title(m(MomentKind.DAY, "2025-10-11"), Locale.ENGLISH, w))
        assertEquals("Samedi 11 octobre", MomentTitles.title(m(MomentKind.DAY, "2025-10-11"), Locale.FRENCH, w))
        assertEquals("Weekend of 11 October", MomentTitles.title(m(MomentKind.WEEKEND, "2025-10-11", "2025-10-12"), Locale.ENGLISH, w))
        assertEquals("Trip, October 2025", MomentTitles.title(m(MomentKind.TRIP, "2025-10-11", "2025-10-15"), Locale.ENGLISH, w))
        assertEquals("A year ago", MomentTitles.title(m(MomentKind.YEAR_AGO, "2025-10-11"), Locale.ENGLISH, w))
        assertEquals("October 2025", MomentTitles.subtitle(m(MomentKind.YEAR_AGO, "2025-10-11"), Locale.ENGLISH))
        assertNull(MomentTitles.subtitle(m(MomentKind.DAY, "2025-10-11"), Locale.ENGLISH))
    }

    @Test fun aWaitingJobIsShownOnItsOwnCard() {
        val info = androidx.work.WorkInfo(java.util.UUID.randomUUID(), androidx.work.WorkInfo.State.ENQUEUED, setOf(MomentJobs.TAG, MomentJobs.ID_TAG + "2025-10-11..2025-10-13"))
        assertEquals(RenderState.Queued("2025-10-11..2025-10-13"), MomentJobs.stateOf(info))
        assertEquals(RenderState.Idle, MomentJobs.stateOf(null))
    }

    @Test fun momentsFolderIsATypeFolderOfTheLayout() {
        assertTrue(app.grappin.engine.LayoutFolders.isTypeFolder("Moments"))
        assertEquals("Moments", app.grappin.engine.DownloadLayout.groupOf("Moments"))
        assertEquals("Moments", app.grappin.engine.DownloadLayout.below("Download/Grappin/Moments/"))
    }

    @Test fun aJobForAnotherMomentIsNeverReplaced() {
        val c = app.grappin.ui.MomentsController.Companion
        assertTrue(c.busyWithOther(RenderState.Running("a", 10), "b"))
        assertTrue(c.busyWithOther(RenderState.Queued("a"), "b"))
        assertFalse(c.busyWithOther(RenderState.Running("a", 10), "a"))
        assertFalse(c.busyWithOther(RenderState.Idle, "b"))
        assertFalse(c.busyWithOther(RenderState.Failed("a"), "b"))
    }
}

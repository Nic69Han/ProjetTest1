package app.grappin

import app.grappin.library.FileClassifier
import app.grappin.library.HomeLogic
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryIndex
import app.grappin.library.LibraryType
import app.grappin.phone.FolderStat
import app.grappin.phone.Origin
import app.grappin.phone.OriginFilter
import app.grappin.phone.PhoneFilter
import app.grappin.phone.PhoneKind
import app.grappin.phone.PhoneRow
import app.grappin.phone.PhoneRules
import app.grappin.phone.PhoneScanLogic
import app.grappin.phone.PhoneScanResult
import app.grappin.phone.PhoneScanner
import app.grappin.phone.PhoneSource
import app.grappin.phone.PhoneSources
import app.grappin.phone.SkipReason
import app.grappin.player.Library
import app.grappin.player.LibraryItem
import app.grappin.player.LibraryQuery
import app.grappin.player.MediaAccess
import app.grappin.player.MediaKind
import app.grappin.player.PlayerPrefs
import app.grappin.player.ScanMerge
import app.grappin.player.ScanRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone-wide scan: every filter rule of the spec, the path rules, the merge with Download/Grappin, the origin chips. */
class PhoneSourcesTest {
    private val s = PhoneSources()

    private fun track(
        id: Long = 1, path: String = "Music/Artist/Album/", name: String = "song$id.mp3", durMs: Long = 180_000, size: Long = 4_000_000,
        music: Boolean = true, podcast: Boolean = false, ringtone: Boolean = false, notification: Boolean = false, alarm: Boolean = false, recording: Boolean = false,
    ) = PhoneRow(
        id, PhoneKind.AUDIO, name, "audio/mpeg", path, size, durMs, addedSeconds = id, uri = "content://media/external/audio/media/$id",
        isMusic = music, isPodcast = podcast, isRingtone = ringtone, isNotification = notification, isAlarm = alarm, isRecording = recording,
    )

    private fun video(id: Long = 1, path: String = "DCIM/Camera/", name: String = "clip$id.mp4", durMs: Long = 30_000, size: Long = 9_000_000) =
        PhoneRow(id, PhoneKind.VIDEO, name, "video/mp4", path, size, durMs, 1920, 1080, uri = "content://media/external/video/media/$id")

    private fun photo(id: Long = 1, path: String = "DCIM/Camera/", name: String = "IMG_$id.jpg", size: Long = 2_000_000, w: Int = 4000, h: Int = 3000) =
        PhoneRow(id, PhoneKind.IMAGE, name, "image/jpeg", path, size, 0, w, h, uri = "content://media/external/images/media/$id")

    private fun reason(r: PhoneRow, src: PhoneSources = s) = PhoneFilter.skipReason(r, src)

    // ---- music

    @Test fun aNormalTrackIsKept() = assertNull(reason(track()))

    @Test fun aPodcastIsKeptAsMusic() = assertNull(reason(track(music = false, podcast = true)))

    @Test fun somethingThatIsNeitherMusicNorPodcastIsLeftOut() = assertEquals(SkipReason.NOT_MUSIC, reason(track(music = false)))

    @Test fun ringtonesNotificationsAndAlarmsAreLeftOut() {
        assertEquals(SkipReason.SYSTEM_SOUND, reason(track(ringtone = true)))
        assertEquals(SkipReason.SYSTEM_SOUND, reason(track(notification = true)))
        assertEquals(SkipReason.SYSTEM_SOUND, reason(track(alarm = true)))
        // Even when MediaStore also says "music" (some ringtones are tagged so).
        assertEquals(SkipReason.SYSTEM_SOUND, reason(track(music = true, ringtone = true)))
    }

    @Test fun voiceNotesAndCallRecordingsAreLeftOut() = assertEquals(SkipReason.RECORDING, reason(track(recording = true)))

    @Test fun musicThresholdsAre60SecondsAnd500Kb() {
        assertEquals(SkipReason.TOO_SHORT, reason(track(durMs = 59_999)))
        assertNull(reason(track(durMs = 60_000)))
        assertEquals(SkipReason.TOO_SMALL, reason(track(size = 500 * 1024L - 1)))
        assertNull(reason(track(size = 500 * 1024L)))
    }

    @Test fun anUnknownDurationFallsBackOnTheSize() {
        assertNull(reason(track(durMs = 0)))
        assertEquals(SkipReason.TOO_SMALL, reason(track(durMs = 0, size = 10_000)))
    }

    @Test fun thresholdsFollowTheSettings() {
        val strict = s.copy(minMusicSeconds = 120, minMusicKb = 2000)
        assertEquals(SkipReason.TOO_SHORT, reason(track(durMs = 100_000), strict))
        assertEquals(SkipReason.TOO_SMALL, reason(track(size = 1_500_000), strict))
        assertNull(reason(track(durMs = 100_000, size = 100), s.copy(minMusicSeconds = 0, minMusicKb = 0)))
    }

    // ---- videos

    @Test fun videosNeedTenSeconds() {
        assertEquals(SkipReason.TOO_SHORT, reason(video(durMs = 9_999)))
        assertNull(reason(video(durMs = 10_000)))
        assertNull(reason(video(durMs = 0)))
        assertEquals(SkipReason.TOO_SHORT, reason(video(durMs = 20_000), s.copy(minVideoSeconds = 30)))
    }

    @Test fun screenRecordingsAreLeftOutUnlessSwitchedOn() {
        val rec = video(path = "Movies/Screen recordings/")
        assertEquals(SkipReason.SCREEN_RECORDING, reason(rec))
        assertEquals(SkipReason.SCREEN_RECORDING, reason(video(path = "DCIM/", name = "Screenrecorder-2024.mp4")))
        assertEquals(SkipReason.SCREEN_RECORDING, reason(video(path = "DCIM/", name = "Screen_Recording_20240101.mp4")))
        assertNull(reason(rec, s.copy(screenRecordings = true)))
        assertNull(reason(video(path = "DCIM/Camera/")))
    }

    // ---- photos

    @Test fun photosNeed50KbAnd400Pixels() {
        assertNull(reason(photo()))
        assertEquals(SkipReason.TOO_SMALL, reason(photo(size = 50 * 1024L - 1)))
        assertNull(reason(photo(size = 50 * 1024L)))
        assertEquals(SkipReason.LOW_RESOLUTION, reason(photo(w = 399, h = 3000)))
        assertEquals(SkipReason.LOW_RESOLUTION, reason(photo(w = 4000, h = 300)))
        assertNull(reason(photo(w = 400, h = 400)))
        // Unknown size of the picture: only the file size decides.
        assertNull(reason(photo(w = 0, h = 0)))
    }

    @Test fun thumbnailsStickersAndAndroidDataAreAlwaysLeftOut() {
        assertEquals(SkipReason.SYSTEM_FOLDER, reason(photo(path = "DCIM/.thumbnails/")))
        assertEquals(SkipReason.SYSTEM_FOLDER, reason(photo(path = "Pictures/thumbnails/")))
        assertEquals(SkipReason.SYSTEM_FOLDER, reason(photo(path = "Android/data/com.some.app/files/")))
        assertEquals(SkipReason.STICKER, reason(photo(path = "WhatsApp/Media/WhatsApp Stickers/")))
        assertEquals(SkipReason.STICKER, reason(photo(path = "Pictures/", name = "sticker_12.webp")))
        // A choice of the person never lets them in.
        val chosen = s.copy(folders = mapOf("Android/data" to true))
        assertEquals(SkipReason.SYSTEM_FOLDER, reason(photo(path = "Android/data/x/"), chosen))
    }

    @Test fun screenshotsAreLeftOutUnlessSwitchedOn() {
        assertEquals(SkipReason.SCREENSHOT, reason(photo(path = "Pictures/Screenshots/")))
        assertEquals(SkipReason.SCREENSHOT, reason(photo(path = "DCIM/", name = "Screenshot_2024-01-01.png")))
        assertNull(reason(photo(path = "Pictures/Screenshots/"), s.copy(screenshots = true)))
    }

    @Test fun theGrappinFolderIsNeverThePhone() {
        assertEquals(SkipReason.GRAPPIN_FOLDER, reason(track(path = "Download/Grappin/Music/A/")))
        assertEquals(SkipReason.GRAPPIN_FOLDER, reason(track(path = "download/grappin/")))
        assertNull(reason(track(path = "Download/Other/")))
        assertNull(reason(track(path = "Download/GrappinFan/")))
    }

    // ---- folders and path rules

    @Test fun folderKeys() {
        assertEquals("Music", PhoneRules.folderKey("Music/Artist/Album/"))
        assertEquals("DCIM/Camera", PhoneRules.folderKey("DCIM/Camera/"))
        assertEquals("Pictures/Screenshots", PhoneRules.folderKey("Pictures/Screenshots/"))
        assertEquals("Movies/Clips", PhoneRules.folderKey("Movies/Clips/2024/"))
        assertEquals("WhatsApp", PhoneRules.folderKey("WhatsApp/Media/WhatsApp Audio/"))
        assertEquals("Android/media/com.whatsapp", PhoneRules.folderKey("Android/media/com.whatsapp/WhatsApp/Media/"))
        assertEquals("Recordings", PhoneRules.folderKey("Recordings/Voice Recorder/"))
        assertEquals("", PhoneRules.folderKey(""))
        assertEquals("Camera", PhoneRules.groupOf("DCIM/Camera/"))
        assertEquals("", PhoneRules.groupOf(""))
    }

    @Test fun chatAppsAndRecordersAreLeftOutByDefault() {
        for (p in listOf("WhatsApp/Media/WhatsApp Audio/", "Telegram/Telegram Audio/", "Android/media/com.whatsapp/WhatsApp/Media/", "Signal/"))
            assertFalse(p, PhoneFilter.included(track(path = p), s))
        for (p in listOf("Recordings/Voice Recorder/", "Recordings/Call/", "Voice Recorder/", "Sounds/Voice Recorder/", "Call recordings/", "Call/"))
            assertFalse(p, PhoneFilter.included(track(path = p), s))
        for (p in listOf("Music/", "Download/", "Podcasts/Show/", "Audiobooks/", "Music/Artist/Live Recordings/", "Music/The Recording Sessions/"))
            assertTrue(p, PhoneFilter.included(track(path = p), s))
        // Recorders only matter for music: a video in "Screen recordings" is not "Recordings".
        assertTrue(PhoneFilter.included(video(path = "Movies/Screen recordings/"), s))
        assertFalse(PhoneFilter.included(video(path = "WhatsApp/Media/WhatsApp Video/"), s))
    }

    @Test fun theFolderChoiceOfThePersonWinsOverTheDefaultRules() {
        val wa = track(path = "WhatsApp/Media/WhatsApp Audio/")
        assertTrue(PhoneFilter.included(wa, s.copy(folders = mapOf("WhatsApp" to true))))
        assertFalse(PhoneFilter.included(track(path = "Music/A/"), s.copy(folders = mapOf("Music" to false))))
    }

    @Test fun hiddenFoldersAreNeverListed() {
        assertEquals(SkipReason.SYSTEM_FOLDER, reason(track(path = "Music/.hidden/")))
        assertEquals(SkipReason.SYSTEM_FOLDER, reason(video(path = ".Trash/")))
    }

    // ---- the scan result

    @Test fun theScanCountsWhatItAddsAndWhatItLeavesOut() {
        val rows = listOf(
            track(1), track(2, durMs = 5_000), track(3, ringtone = true), track(4, path = "WhatsApp/Media/WhatsApp Audio/"),
            video(5), video(6, durMs = 2_000), photo(7),
        )
        val r = PhoneScanLogic.evaluate(rows, s) // photos are off by default
        assertEquals(listOf(1L, 5L), r.rows.map { it.id })
        assertEquals(1, r.music); assertEquals(1, r.videos); assertEquals(0, r.photos)
        assertEquals(4, r.ignored) // short track, ringtone, WhatsApp, short clip; the photo is not counted (the source is off)
        assertTrue(r.rows.all { it.origin == Origin.PHONE && !it.owned })
    }

    @Test fun switchingPhotosOnAddsThem() {
        val r = PhoneScanLogic.evaluate(listOf(photo(1), photo(2, size = 100)), s.copy(photos = true))
        assertEquals(1, r.photos)
        assertEquals(1, r.ignored)
    }

    @Test fun foldersAreListedWithTheirCountsAndState() {
        val rows = listOf(
            track(1, path = "Music/A/"), track(2, path = "Music/B/"), video(3, path = "DCIM/Camera/"),
            track(4, path = "WhatsApp/Media/WhatsApp Audio/"), track(5, path = "Recordings/Voice Recorder/"),
        )
        val folders = PhoneScanLogic.evaluate(rows, s).folders.associateBy { it.key }
        assertEquals(FolderStat("Music", music = 2, included = true), folders.getValue("Music"))
        assertEquals(1, folders.getValue("DCIM/Camera").videos)
        assertFalse(folders.getValue("WhatsApp").included)
        assertTrue(folders.getValue("WhatsApp").defaultExcluded)
        assertFalse(folders.getValue("Recordings").included)
        // Included folders first, the biggest first.
        assertEquals(listOf("Music", "DCIM/Camera"), PhoneScanLogic.evaluate(rows, s).folders.take(2).map { it.key })
    }

    @Test fun includingAnExcludedFolderBringsItsFilesIn() {
        val rows = listOf(track(1, path = "WhatsApp/Media/WhatsApp Audio/"))
        assertEquals(0, PhoneScanLogic.evaluate(rows, s).added)
        val r = PhoneScanLogic.evaluate(rows, s.withFolder("WhatsApp", true))
        assertEquals(1, r.added)
        assertTrue(r.folders.single().included)
        assertEquals(0, PhoneScanLogic.evaluate(rows, s.withFolder("WhatsApp", true).withFolder("WhatsApp", null)).added) // back on the default
    }

    @Test fun aFolderThatWouldAddNothingIsNotListed() {
        val r = PhoneScanLogic.evaluate(listOf(track(1, path = "Ringtones/", ringtone = true)), s)
        assertTrue(r.folders.isEmpty())
        assertEquals(1, r.ignored)
    }

    @Test fun aKindThatIsOffIsNotCounted() {
        val r = PhoneScanLogic.evaluate(listOf(track(1), video(2)), s.copy(music = false))
        assertEquals(listOf(2L), r.rows.map { it.id })
        assertEquals(0, r.ignored)
    }

    // ---- merge with Download/Grappin

    private fun grappinRow(id: Long, uri: String = "content://media/external/downloads/$id", path: String = "Download/Grappin/Music/A/") =
        ScanRow(id, "g$id.mp3", "audio/mpeg", path, 1, 1000, 10, 1, null, null, null, uri)

    @Test fun aFileKnownToGrappinIsListedOnceAndStaysGrappins() {
        val phone = listOf(
            track(1).toScanRow(), track(2).toScanRow(), track(3, path = "Download/Grappin/Music/A/").toScanRow(),
            track(4).toScanRow().copy(uri = "content://media/external/downloads/9"),
        )
        val merged = PhoneScanLogic.merge(listOf(grappinRow(1), grappinRow(9, "content://media/external/downloads/9")), phone)
        assertEquals(listOf(1L, 9L, 2L), merged.map { it.id }) // 1: same MediaStore id, 3: under Download/Grappin, 4: same uri as 9
        assertEquals(Origin.GRAPPIN, merged.first { it.id == 1L }.origin)
        assertEquals(Origin.PHONE, merged.first { it.id == 2L }.origin)
    }

    @Test fun mergingWithNothingChangesNothing() {
        val g = listOf(grappinRow(1))
        assertEquals(g, PhoneScanLogic.merge(g, emptyList()))
        assertEquals(listOf(2L), PhoneScanLogic.merge(emptyList(), listOf(track(2).toScanRow())).map { it.id })
    }

    @Test fun phoneRowsBecomeMediaGroupedByTheirFolder() {
        val scan = ScanMerge.toScan(listOf(track(5, path = "Music/Artist/Album/", name = "x.mp3").toScanRow(), grappinRow(6)))
        val phone = scan.media.first { it.stableId == 5L }
        assertEquals(Origin.PHONE, phone.origin)
        assertEquals("Album", phone.folder)
        assertEquals(Origin.GRAPPIN, scan.media.first { it.stableId == 6L }.origin)
        assertEquals("A", scan.media.first { it.stableId == 6L }.folder.substringAfter(" / ")) // Grappin's own grouping is unchanged
    }

    @Test fun theLibraryKeepsTheOriginOfEveryItem() {
        val scan = ScanMerge.toScan(listOf(track(5).toScanRow(), grappinRow(6)))
        val items = Library.fromDisk(scan.media, emptySet())
        assertEquals(Origin.PHONE, items.first { it.id == Library.diskId(5) }.origin)
        assertEquals(Origin.GRAPPIN, items.first { it.id == Library.diskId(6) }.origin)
    }

    @Test fun theIndexListsPhonePhotosAndMarksTheirOrigin() {
        val rows = listOf(photo(10).toScanRow(), photo(11).toScanRow())
        val scan = ScanMerge.toScan(rows)
        val items = Library.fromDisk(scan.media, emptySet())
        val entries = LibraryIndex.build(items, emptyList(), rows, emptyMap()) { true }
        assertEquals(2, entries.count { it.type == LibraryType.PHOTOS && it.origin == Origin.PHONE })
        assertEquals("Camera", entries.first().folder)
    }

    @Test fun theIndexKeepsMusicAndVideosOfThePhoneWithTheirOrigin() {
        val rows = listOf(track(1).toScanRow(), video(2).toScanRow())
        val items = Library.fromDisk(ScanMerge.toScan(rows).media, emptySet())
        val entries = LibraryIndex.build(items, emptyList(), rows, emptyMap()) { true }
        assertEquals(setOf(LibraryType.MUSIC, LibraryType.VIDEOS), entries.map { it.type }.toSet())
        assertTrue(entries.all { it.origin == Origin.PHONE })
        assertEquals(1, LibraryIndex.counts(entries).getValue(LibraryType.MUSIC))
    }

    // ---- the origin chips

    private fun item(id: Long, origin: Origin, kind: MediaKind = MediaKind.AUDIO) =
        LibraryItem(id, "loc$id", "t$id", "t$id.mp3", "P", kind, null, id, 1000, origin = origin)

    @Test fun theChipFiltersTheLibraryByOrigin() {
        val all = listOf(item(1, Origin.GRAPPIN), item(2, Origin.PHONE), item(3, Origin.PHONE), item(4, Origin.GRAPPIN))
        fun ids(f: OriginFilter) = Library.apply(all, LibraryQuery(origin = f)).map { it.id }.sorted()
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(OriginFilter.ALL))
        assertEquals(listOf(1L, 4L), ids(OriginFilter.GRAPPIN))
        assertEquals(listOf(2L, 3L), ids(OriginFilter.PHONE))
    }

    @Test fun theChipDecidesWhatPlaybackFollows() {
        val all = listOf(item(1, Origin.GRAPPIN), item(2, Origin.PHONE))
        val p = PlayerPrefs(origin = OriginFilter.PHONE)
        assertEquals(listOf(2L), Library.playOrder(all, p.libraryQuery()).map { it.id })
        assertEquals(listOf(1L), Library.playOrder(all, p.copy(origin = OriginFilter.GRAPPIN).queryFor(video = false)).map { it.id })
    }

    @Test fun everyOriginMatchesItself() {
        for (o in Origin.entries) assertTrue(OriginFilter.ALL.matches(o))
        assertTrue(OriginFilter.GRAPPIN.matches(Origin.GRAPPIN)); assertFalse(OriginFilter.GRAPPIN.matches(Origin.PHONE))
        assertTrue(OriginFilter.PHONE.matches(Origin.PHONE)); assertFalse(OriginFilter.PHONE.matches(Origin.GRAPPIN))
    }

    @Test fun theHomeNeverCallsThePhonesFilesAddedRecently() {
        fun e(n: String, o: Origin, at: Long) = LibraryEntry("l$n", "$n.mp4", n, LibraryType.VIDEOS, null, 1, at, "", origin = o)
        val r = HomeLogic.recentlyAdded(listOf(e("a", Origin.PHONE, 9), e("b", Origin.GRAPPIN, 5), e("c", Origin.GRAPPIN, 7)))
        assertEquals(listOf("c", "b"), r.map { it.title })
    }

    // ---- settings

    @Test fun theDefaultsAreTheSpecOnes() {
        val d = PhoneSources()
        assertTrue(d.music); assertTrue(d.videos); assertFalse(d.photos)
        assertEquals(60, d.minMusicSeconds); assertEquals(500, d.minMusicKb); assertEquals(10, d.minVideoSeconds)
        assertEquals(50, d.minPhotoKb); assertEquals(400, d.minPhotoPx)
        assertFalse(d.screenRecordings); assertFalse(d.screenshots)
        assertTrue(d.folders.isEmpty())
    }

    @Test fun foldersSurviveTheStorageForm() {
        val m = mapOf("WhatsApp" to true, "Music" to false, "DCIM/Camera" to true)
        assertEquals(m, PhoneSources.decodeFolders(PhoneSources.encodeFolders(m)))
        assertEquals(emptyMap<String, Boolean>(), PhoneSources.decodeFolders(null))
        assertEquals(mapOf("A" to true), PhoneSources.decodeFolders(listOf("+A", "?B", "", "-")))
    }

    @Test fun storedValuesOutOfRangeAreBroughtBack() {
        val x = PhoneSources(minMusicSeconds = -5, minMusicKb = 999_999_999, minPhotoPx = 1_000_000).sanitized()
        assertEquals(0, x.minMusicSeconds); assertEquals(100_000, x.minMusicKb); assertEquals(10_000, x.minPhotoPx)
    }

    @Test fun resettingTheFiltersKeepsTheSwitchesAndFolders() {
        val x = PhoneSources(photos = true, minMusicSeconds = 5, screenshots = true, folders = mapOf("A" to false)).withDefaultFilters()
        assertTrue(x.photos); assertEquals(mapOf("A" to false), x.folders)
        assertEquals(60, x.minMusicSeconds); assertFalse(x.screenshots)
    }

    // ---- permissions

    @Test fun photosAreReadableWithThePhotosPermissionOrAPartialGrant() {
        assertTrue(MediaAccess.of(33) { it == "android.permission.READ_MEDIA_IMAGES" }.images)
        assertFalse(MediaAccess.of(33) { it == "android.permission.READ_MEDIA_VIDEO" }.images)
        // Android 14: "Select photos" grants only the user-selected permission; the scan then lists what was shared.
        assertTrue(MediaAccess.of(34) { it == MediaAccess.VISUAL_USER_SELECTED }.images)
        assertFalse(MediaAccess.of(33) { it == MediaAccess.VISUAL_USER_SELECTED }.images)
        // Android 11-12: one permission for everything.
        assertEquals(MediaAccess(true, true, true), MediaAccess.of(31) { it == "android.permission.READ_EXTERNAL_STORAGE" })
    }

    @Test fun onlyWhatASourceNeedsIsAsked() {
        assertEquals(listOf("android.permission.READ_MEDIA_AUDIO"), MediaAccess.permissionsFor(33, listOf(PhoneKind.AUDIO)).toList())
        assertEquals(listOf("android.permission.READ_MEDIA_IMAGES"), MediaAccess.permissionsFor(33, listOf(PhoneKind.IMAGE)).toList())
        assertEquals(
            listOf("android.permission.READ_MEDIA_IMAGES", MediaAccess.VISUAL_USER_SELECTED), MediaAccess.permissionsFor(34, listOf(PhoneKind.IMAGE)).toList(),
        )
        assertEquals(listOf("android.permission.READ_EXTERNAL_STORAGE"), MediaAccess.permissionsFor(31, listOf(PhoneKind.VIDEO, PhoneKind.IMAGE)).toList())
        assertTrue(MediaAccess.permissionsFor(33, emptyList()).isEmpty())
    }

    // ---- the scanner

    private class FakeSource(val rows: Map<PhoneKind, List<PhoneRow>>, val failing: Set<PhoneKind> = emptySet()) : PhoneSource {
        val asked = mutableListOf<PhoneKind>()
        override fun query(kind: PhoneKind): List<PhoneRow> { asked += kind; if (kind in failing) error("boom"); return rows[kind].orEmpty() }
    }

    @Test fun theScannerReadsOnlyWhatIsOnAndAllowed() {
        val src = FakeSource(mapOf(PhoneKind.AUDIO to listOf(track(1)), PhoneKind.VIDEO to listOf(video(2)), PhoneKind.IMAGE to listOf(photo(3))))
        val r = PhoneScanner({ MediaAccess(audio = true, video = false, images = true) }, src).scan(s.copy(photos = true))
        assertEquals(listOf(PhoneKind.AUDIO, PhoneKind.IMAGE), src.asked)
        assertEquals(setOf(PhoneKind.VIDEO), r.needsPermission)
        assertEquals(listOf(1L, 3L), r.rows.map { it.id })
    }

    @Test fun nothingIsReadWithoutPermissionOrWithEverySourceOff() {
        val src = FakeSource(mapOf(PhoneKind.AUDIO to listOf(track(1))))
        assertEquals(PhoneScanResult.EMPTY, PhoneScanner({ MediaAccess.NONE }, src).scan(s.copy(music = false, videos = false)))
        assertTrue(src.asked.isEmpty())
        assertEquals(setOf(PhoneKind.AUDIO, PhoneKind.VIDEO), PhoneScanner({ MediaAccess.NONE }, src).scan(s).needsPermission)
        assertTrue(src.asked.isEmpty())
    }

    @Test fun aFailingCollectionDoesNotHideTheOthers() {
        val src = FakeSource(mapOf(PhoneKind.VIDEO to listOf(video(2))), failing = setOf(PhoneKind.AUDIO))
        assertEquals(listOf(2L), PhoneScanner({ MediaAccess(true, true) }, src).scan(s).rows.map { it.id })
    }

    @Test fun anUnchangedGenerationIsNotReadAgain() {
        val src = FakeSource(mapOf(PhoneKind.AUDIO to listOf(track(1))))
        var gen = 10L
        val sc = PhoneScanner({ MediaAccess(true, true) }, src) { gen }
        val a = sc.scan(s)
        val b = sc.scan(s)
        assertEquals(2, src.asked.size) // audio + video once
        assertTrue(a === b)
        gen = 11 // something changed in MediaStore
        sc.scan(s)
        assertEquals(4, src.asked.size)
        sc.scan(s.copy(minMusicKb = 0)) // a setting changed
        assertEquals(6, src.asked.size)
        sc.invalidate(); sc.scan(s.copy(minMusicKb = 0))
        assertEquals(8, src.asked.size)
    }

    @Test fun anUnknownGenerationIsNeverCached() {
        val src = FakeSource(mapOf(PhoneKind.AUDIO to listOf(track(1))))
        val sc = PhoneScanner({ MediaAccess(true, true) }, src) { -1L }
        sc.scan(s); sc.scan(s)
        assertEquals(4, src.asked.size)
    }

    // ---- no jank on a big library

    @Test fun aLibraryOfThirtyThousandFilesIsFilteredMergedAndIndexedQuickly() {
        val rnd = java.util.Random(7)
        val rows = ArrayList<PhoneRow>()
        for (i in 1..30_000L) rows += when (i % 3) {
            0L -> track(i, path = if (i % 7 == 0L) "WhatsApp/Media/WhatsApp Audio/" else "Music/Artist${i % 50}/Album${i % 400}/", durMs = if (i % 11 == 0L) 5_000 else 200_000, size = 3_000_000L + rnd.nextInt(1000))
            1L -> video(i, path = "DCIM/Camera/", durMs = if (i % 5 == 0L) 3_000 else 40_000)
            else -> photo(i, path = if (i % 4 == 0L) "Pictures/Screenshots/" else "DCIM/Camera/")
        }
        val grappin = (100_001L..100_500L).map { grappinRow(it) }
        val start = System.nanoTime()
        val result = PhoneScanLogic.evaluate(rows, s.copy(photos = true))
        val merged = PhoneScanLogic.merge(grappin, result.rows)
        val scan = ScanMerge.toScan(merged)
        val items = Library.fromDisk(scan.media, emptySet())
        val entries = LibraryIndex.build(items, emptyList(), merged, emptyMap()) { true }
        val shown = Library.apply(items, LibraryQuery(origin = OriginFilter.PHONE))
        val ms = (System.nanoTime() - start) / 1_000_000
        println("phone scan logic on ${rows.size} rows: $ms ms (${result.added} added, ${result.ignored} ignored, ${entries.size} entries)")
        assertTrue(result.added > 15_000)
        assertEquals(result.added + grappin.size, entries.size)
        assertTrue(shown.isNotEmpty())
        // Generous: it runs off the main thread, on a loaded CI machine; the point is that it is linear, not quadratic.
        assertTrue("took $ms ms", ms < 6_000)
    }

    @Test fun classifierStillSendsPhoneImagesToPhotos() = assertEquals(LibraryType.PHOTOS, FileClassifier.classify("IMG_1.heic", "image/heic"))

    @Test fun phonePodcastsAndAudiobooksAreFiledUnderPodcasts() {
        assertTrue(track(music = false, podcast = true).toScanRow().podcast)
        assertTrue(PhoneRow(2, PhoneKind.AUDIO, "b.m4b", "audio/mp4", "Audiobooks/", 9_000_000, 600_000, isAudiobook = true).toScanRow().podcast)
        assertFalse(track().toScanRow().podcast)
        assertNull(PhoneFilter.skipReason(PhoneRow(2, PhoneKind.AUDIO, "b.m4b", "audio/mp4", "Audiobooks/", 9_000_000, 600_000, isAudiobook = true), s))
        assertFalse(video().toScanRow().podcast)
    }
}

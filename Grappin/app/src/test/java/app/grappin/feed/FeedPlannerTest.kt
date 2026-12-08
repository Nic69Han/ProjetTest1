package app.grappin.feed

import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ResultType
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedPlannerTest {
    private fun video(n: Int, sec: Long? = 30, live: Boolean = false, title: String = "Clip $n clip", url: String = "https://www.youtube.com/watch?v=vid$n") =
        FeedItems.video(ExplorerResult(ResultType.VIDEO, title, url, ExplorerSource.YOUTUBE, durationSec = sec, live = live))

    private fun song(n: Int) = FeedItem(id = "song:t$n|a", kind = FeedKind.MUSIC, title = "Title $n", subtitle = "Artist")
    private fun photo(n: Int) = FeedItems.memory("content://p/$n", "P$n", FeedMemory(false, 0, "Trip"))

    private fun pools() = FeedPools((1..30).map { video(it) }, (1..30).map { song(it) }, (1..30).map { photo(it) })

    @Test fun allChipInterleavesThreeTwoOne() {
        val plan = FeedPlanner.plan(FeedChip.ALL, pools(), emptySet(), 12)
        val kinds = plan.map { it.kind }
        assertEquals(FeedPlanner.RATIO + FeedPlanner.RATIO, kinds)
        assertEquals(6, kinds.count { it == FeedKind.VIDEO })
        assertEquals(4, kinds.count { it == FeedKind.MUSIC })
        assertEquals(2, kinds.count { it == FeedKind.MEMORY })
    }

    @Test fun singleChipsOnlyGiveTheirKind() {
        assertTrue(FeedPlanner.plan(FeedChip.VIDEOS, pools(), emptySet()).all { it.kind == FeedKind.VIDEO })
        assertTrue(FeedPlanner.plan(FeedChip.MUSIC, pools(), emptySet()).all { it.kind == FeedKind.MUSIC })
        assertTrue(FeedPlanner.plan(FeedChip.MEMORIES, pools(), emptySet()).all { it.kind == FeedKind.MEMORY })
    }

    @Test fun aKindThatRunsOutLeavesItsTurnToTheOthers() {
        val p = FeedPools((1..5).map { video(it) }, (1..5).map { song(it) }, emptyList())
        val plan = FeedPlanner.plan(FeedChip.ALL, p, emptySet(), 20)
        assertEquals(10, plan.size)
        assertTrue(plan.none { it.kind == FeedKind.MEMORY })
    }

    @Test fun pageHoldsTwentyAtMost() {
        assertEquals(20, FeedPlanner.plan(FeedChip.ALL, pools(), emptySet()).size)
    }

    @Test fun videosOnlyKeepShortOnesThatAreNotLiveOrProtected() {
        val list = listOf(
            video(1, sec = 90), video(2, sec = 91), video(3, sec = 0), video(4, sec = null), video(5, live = true),
            video(6).copy(protectedMedia = true), video(7, sec = 1),
        )
        val ids = FeedPlanner.videos(list, null, emptySet(), 100).map { it.id }.toSet()
        assertEquals(setOf(list[0].id, list[6].id), ids)
    }

    @Test fun contentLanguageComesFirst() {
        val fr = (1..5).map { video(it).copy(language = "fr") }
        val en = (6..10).map { video(it).copy(language = "en") }
        val none = (11..12).map { video(it).copy(language = null) }
        val out = FeedPlanner.videos(en + none + fr, "fr", emptySet(), 100)
        assertTrue(out.take(5).all { it.language == "fr" })
        assertTrue(out.drop(5).take(2).all { it.language == null })
        assertTrue(out.drop(7).all { it.language == "en" })
    }

    @Test fun everyFormOfAnAddressIsOneVideo() {
        val a = video(1, url = "https://www.youtube.com/watch?v=abcdefghijk")
        val b = video(2, url = "https://www.youtube.com/shorts/abcdefghijk")
        val c = video(3, url = "https://youtu.be/abcdefghijk")
        assertEquals(1, FeedPlanner.videos(listOf(a, b, c), null, emptySet(), 100).size)
    }

    @Test fun seenCardsDoNotComeBack() {
        val all = (1..10).map { video(it) }
        val seen = all.take(4).map { it.id }.toSet()
        val out = FeedPlanner.videos(all, null, seen, 100)
        assertEquals(6, out.size)
        assertTrue(out.none { it.id in seen })
        assertTrue(FeedPlanner.plan(FeedChip.VIDEOS, FeedPools(videos = all), seen).none { it.id in seen })
    }

    @Test fun theDaySeedKeepsTheOrderStableAndChangesItTomorrow() {
        val all = (1..40).map { video(it) }
        val a = FeedPlanner.videos(all, null, emptySet(), 20_000).map { it.id }
        val b = FeedPlanner.videos(all, null, emptySet(), 20_000).map { it.id }
        val c = FeedPlanner.videos(all, null, emptySet(), 20_001).map { it.id }
        assertEquals(a, b)
        assertFalse(a == c)
        val d = FeedPlanner.videos(all.reversed(), null, emptySet(), 20_000).map { it.id }.toSet()
        assertEquals(a.toSet(), d)
    }

    @Test fun musicDropsRepeatsAndSeen() {
        val l = listOf(song(1), song(1), song(2))
        assertEquals(2, FeedPlanner.music(l, emptySet(), 1).size)
        assertEquals(1, FeedPlanner.music(l, setOf(song(1).id), 1).size)
    }

    @Test fun memoriesOnThisDayComeFirstWithAMusicBackground() {
        val zone = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 6, 15, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        fun at(y: Int, m: Int, d: Int) = ZonedDateTime.of(y, m, d, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        val photos = listOf(
            MemorySource("a", "a", false, at(2025, 1, 3), 0, "x"), MemorySource("b", "b", false, at(2024, 6, 14), 0, "x"),
            MemorySource("c", "c", false, at(2026, 6, 14), 0, "x"),
        )
        val songs = listOf(MusicSource("s1", "S1", "A", 200_000, 1, false), MusicSource("s2", "S2", "A", 200_000, 2, true))
        val out = FeedPlanner.memories(photos, songs, emptySet(), 100, now, zone)
        assertEquals("memory:b", out.first().id)
        assertEquals(3, out.size)
        assertTrue(out.all { it.memory?.music?.location == "s2" })
        assertEquals(out, FeedPlanner.memories(photos, songs, emptySet(), 100, now, zone))
    }

    @Test fun memoryWithoutSongsHasNoMusicAndAClipHasItsOwnSound() {
        val out = FeedPlanner.memories(listOf(MemorySource("a", "a", false, 0, 0, ""), MemorySource("v", "v", true, 0, 5000, "")), emptyList(), emptySet(), 1, 0)
        assertEquals(null, out.first { it.id == "memory:a" }.memory?.music)
        assertFalse(out.first { it.id == "memory:a" }.hasSound)
        assertTrue(out.first { it.id == "memory:v" }.hasSound)
    }

    @Test fun backgroundNeverRepeatsThePreviousSong() {
        val songs = listOf(MusicSource("s1", "S1", "A", 1, 1, false), MusicSource("s2", "S2", "A", 1, 2, false))
        for (k in 1..20) assertTrue(FeedPlanner.pickBackground("p$k", songs, 5, avoid = "s1")?.location != "s1")
    }

    @Test fun memoryAccessAndNetwork() {
        assertEquals(MemoryAccess.NEEDS_PERMISSION, MemoryAccess.of(false, true, 0))
        assertEquals(MemoryAccess.NEEDS_PERMISSION, MemoryAccess.of(true, false, 0))
        assertEquals(MemoryAccess.EMPTY, MemoryAccess.of(true, true, 0))
        assertEquals(MemoryAccess.OK, MemoryAccess.of(false, false, 3))
        assertEquals(FeedNetwork.OFFLINE, FeedNetwork.of(false, true, true))
        assertEquals(FeedNetwork.WIFI_ONLY, FeedNetwork.of(true, false, false))
        assertEquals(FeedNetwork.ONLINE, FeedNetwork.of(true, false, true))
        assertEquals(FeedNetwork.ONLINE, FeedNetwork.of(true, true, false))
        assertFalse(FeedNetwork.WIFI_ONLY.streams)
    }
}

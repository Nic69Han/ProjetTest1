package app.grappin

import app.grappin.player.LibraryItem
import app.grappin.player.MediaKind
import app.grappin.player.RowState
import app.grappin.player.StreamEntryMeta
import app.grappin.player.StreamLocations
import app.grappin.player.StreamingPlaylists
import app.grappin.streaming.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingPlaylistsTest {
    private fun file(id: Long, title: String, available: Boolean = true) =
        LibraryItem(id, "content://f/$id", title, "$title.mp3", "P", MediaKind.AUDIO, null, 1, 100_000, available = available, artist = "Band")

    private fun meta(url: String, title: String) = StreamEntryMeta(StreamLocations.locationOf(url), title, "Band", "https://c/$title", 120_000)

    @Test fun aStreamedTitleIsACloudRowUntilItsFileIsOnThePhone() {
        val locs = listOf("content://f/1", StreamLocations.locationOf("https://v/a"), StreamLocations.locationOf("https://v/b"))
        val byLoc = mapOf("content://f/1" to file(1, "One"), "content://f/22" to file(22, "Bee"))
        val metas = listOf(meta("https://v/a", "Aye"), meta("https://v/b", "Bee")).associateBy { it.location }
        // "b" has been downloaded to content://f/22; "a" has not.
        val rows = StreamingPlaylists.resolve(locs, byLoc, metas) { url -> if (url == "https://v/b") "content://f/22" else null }
        assertEquals(listOf(RowState.LOCAL, RowState.CLOUD, RowState.LOCAL), rows.map(StreamingPlaylists::stateOf))
        assertEquals("Aye", rows[1]!!.title)
        assertEquals("https://c/Aye", rows[1]!!.thumbnailUrl)
        assertEquals("Bee", rows[2]!!.title)
        assertEquals(1 to 2, StreamingPlaylists.split(rows).let { it.second to it.first })
    }

    @Test fun aDownloadedFileThatWasDeletedGoesBackToTheCloud() {
        val loc = StreamLocations.locationOf("https://v/a")
        val rows = StreamingPlaylists.resolve(listOf(loc), mapOf("content://f/9" to file(9, "A", available = false)), mapOf(loc to meta("https://v/a", "A"))) { "content://f/9" }
        assertEquals(RowState.CLOUD, StreamingPlaylists.stateOf(rows.single()))
    }

    @Test fun aStreamEntryWithoutMemoryIsGoneAndAMissingFileToo() {
        val rows = StreamingPlaylists.resolve(listOf(StreamLocations.locationOf("https://v/x"), "content://f/404"), emptyMap(), emptyMap()) { null }
        assertEquals(listOf(null, null), rows)
        assertEquals(RowState.GONE, StreamingPlaylists.stateOf(null))
        assertEquals(RowState.GONE, StreamingPlaylists.stateOf(file(1, "x", available = false)))
    }

    @Test fun cloudItemsKeepTheirStreamIdentity() {
        val item = StreamingPlaylists.cloudItem(meta("https://v/a", "A"))
        assertTrue(StreamLocations.isStreamId(item.id))
        assertEquals(StreamLocations.locationOf("https://v/a"), item.location)
        assertEquals(MediaKind.AUDIO, item.kind)
        assertTrue(item.available)
    }

    @Test fun onlyStreamingPlaylistsAcceptStreamEntries() {
        val l = listOf("content://f/1", StreamLocations.locationOf("https://v/a"))
        assertEquals(l, StreamingPlaylists.acceptable(l, intoStreaming = true))
        assertEquals(listOf("content://f/1"), StreamingPlaylists.acceptable(l, intoStreaming = false))
    }

    @Test fun savingAgainKeepsThePlannedOrderThenWhatWasThere() {
        val existing = listOf("b", "x", "a")
        assertEquals(listOf("a", "b", "c", "x"), StreamingPlaylists.merge(existing, listOf("a", "b", "c")))
        assertEquals(listOf("a", "b"), StreamingPlaylists.merge(emptyList(), listOf("a", "b")))
    }

    @Test fun keepAllTakesTheCloudTitlesOnly() {
        val a = StreamingPlaylists.cloudItem(meta("https://v/a", "A"))
        val urls = StreamingPlaylists.cloudUrls(listOf(file(1, "One"), a, null, a))
        assertEquals(listOf("https://v/a"), urls)
    }

    // ---- from a session

    private fun session(createList: Boolean = true): StreamSession {
        val tracks = (1..3).map { StreamTrack("Song $it", listOf("Band"), "Album", 200_000, coverUrl = if (it == 2) null else "https://c/$it", position = it) }
        val col = StreamCollection(StreamKind.PLAYLIST, StreamService.SPOTIFY, "  This Is HolyBrune ", "https://c/list", tracks, owner = "me")
        var s = StreamSession(1, "https://open.spotify.com/playlist/x", StreamService.SPOTIFY, StreamPhase.RESULTS, collection = col, createList = createList, rows = tracks.mapIndexed { i, t -> StreamRow(i, t) })
        fun cand(n: Int) = SourceCandidate("https://v/$n", "t", "Band - Topic", 200, thumbnail = "https://thumb/$n")
        s = s.withMatch(2, TrackMatch(MatchState.MATCH, ScoredCandidate(cand(3), 90, MatchState.MATCH, null, 0), listOf(ScoredCandidate(cand(3), 90, MatchState.MATCH, null, 0))))
        s = s.withMatch(0, TrackMatch(MatchState.MATCH, ScoredCandidate(cand(1), 90, MatchState.MATCH, null, 0), listOf(ScoredCandidate(cand(1), 90, MatchState.MATCH, null, 0))))
        s = s.withMatch(1, TrackMatch(MatchState.NOT_FOUND, null, emptyList()))
        return s
    }

    @Test fun aSessionBecomesAPlaylistNamedAfterItsSourceInTheOrderOfTheList() {
        val plan = StreamingPlaylists.planOf(session())!!
        assertEquals("This Is HolyBrune", plan.title)
        assertEquals("https://c/list", plan.coverUrl)
        assertEquals("SPOTIFY", plan.service)
        assertEquals("https://open.spotify.com/playlist/x", plan.sourceUrl)
        // The title that was not found is not in it; the others keep their place and their own cover.
        assertEquals(listOf("https://v/1", "https://v/3"), plan.tracks.map { it.url })
        assertEquals(listOf("Song 1", "Song 3"), plan.tracks.map { it.title })
        assertEquals(listOf("https://c/1", "https://c/3"), plan.tracks.map { it.coverUrl })
        assertTrue(plan.tracks.all { it.dlKind == "MEDIA" && it.ytdlpOptions != null })
    }

    @Test fun onlyTheTickedTitlesAreInThePlanOfADownload() {
        val s = session().toggleRow(0)
        assertEquals(listOf("https://v/3"), StreamingPlaylists.planOf(s, s.selectedRows)!!.tracks.map { it.url })
        assertNull(StreamingPlaylists.planOf(s, emptyList()))
    }

    @Test fun aTrackShowsItsOwnPictureNotTheListsOne() {
        val s = session()
        assertEquals("https://c/1", s.rows[0].coverFor("https://c/list"))
        // No cover of its own: the picture of the version that was found, then the list's.
        assertEquals("https://thumb/3", s.rows[2].copy(track = s.rows[2].track.copy(coverUrl = null)).coverFor("https://c/list"))
        assertEquals("https://c/list", s.rows[1].coverFor("https://c/list"))
        assertNotNull(StreamingPlaylists.planOf(s)!!.tracks[1].coverUrl)
        assertFalse(StreamingPlaylists.planOf(s)!!.tracks.any { it.coverUrl == "https://c/list" })
    }
}

package app.grappin

import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.Related
import app.grappin.library.Relation
import app.grappin.library.RelatedIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Aussi dans ta bibliothèque": names, versions, relations, ranking, caps, exclusions and speed. */
class RelatedTest {
    private var next = 1L

    private fun entry(
        title: String, type: LibraryType, artist: String? = null, folder: String = "", sec: Long = 200, file: String? = null, id: Long = next++,
    ) = LibraryEntry(
        location = "content://x/$id", fileName = file ?: (title + if (type == LibraryType.VIDEOS) ".mp4" else if (type == LibraryType.BOOKS) ".epub" else ".mp3"),
        title = title, type = type, mime = null, sizeBytes = 1000, addedAt = 1_000_000L + id, folder = folder,
        mediaId = if (type.isAudioVideo) id else null, durationMs = sec * 1000, artist = artist,
    )

    private fun song(title: String, artist: String?, folder: String = "", sec: Long = 200, file: String? = null) = entry(title, LibraryType.MUSIC, artist, folder, sec, file)
    private fun video(title: String, folder: String = "", sec: Long = 200, artist: String? = null) = entry(title, LibraryType.VIDEOS, artist, folder, sec)
    private fun book(title: String) = entry(title, LibraryType.BOOKS)
    private fun podcast(title: String, show: String) = entry(title, LibraryType.PODCASTS, null, show, 3000)

    private fun index(vararg e: LibraryEntry) = RelatedIndex.build(e.toList())
    private fun List<Related>.of(rel: Relation) = filter { it.relation == rel }

    // ---------------------------------------------------------------- names

    @Test fun `decorations of a title are removed`() {
        fun bases(t: String) = RelatedIndex.baseReadings(t, RelatedIndex.titleParts(t))
        assertTrue("neon rain" in bases("Neon Rain (Official Video)"))
        assertTrue("neon rain" in bases("Neon Rain [Official Music Video] (HD)"))
        assertTrue("neon rain" in bases("Neon Rain (feat. Solenne)"))
        assertTrue("neon rain" in bases("Neon Rain - Live at Olympia 2024"))
        assertTrue("neon rain" in bases("Neon Rain live à l'Olympia"))
        assertTrue("neon rain" in bases("Mira Vale - Neon Rain (Clip officiel)"))
        assertTrue("neon rain" in bases("Neon Rain - Version acoustique"))
        assertTrue("neon rain" in bases("NEON RAIN (Lyric Video)"))
        assertTrue("etre ou ne pas etre" in bases("Être ou ne pas être (Paroles)"))
        assertTrue("l ete indien" in bases("L'été indien - Remix"))
    }

    @Test fun `a title that contains live is not cut`() {
        fun bases(t: String) = RelatedIndex.baseReadings(t, RelatedIndex.titleParts(t))
        assertTrue("long live rock" in bases("Long Live Rock"))
        assertTrue("live forever" in bases("Live Forever"))
        assertNull(RelatedIndex.variantOf("Long Live Rock"))
        assertNull(RelatedIndex.variantOf("Live Forever"))
        assertNull(RelatedIndex.variantOf("Alive"))
    }

    @Test fun `titles made of live and cover words are not versions`() {
        for (t in listOf("Live and Let Die", "Live Another Day", "Live Inside", "Long Live", "Let Me Live", "Live Wire", "Paul McCartney - Live and Let Die (Official Video)")) {
            assertTrue(t, RelatedIndex.variantOf(t)?.name != "LIVE")
        }
        assertNull(RelatedIndex.variantOf("Cover Me"))
        assertNull(RelatedIndex.variantOf("Under Cover of Darkness"))
        assertEquals("LIVE", RelatedIndex.variantOf("Neon Rain - Live")?.name)
        assertEquals("LIVE", RelatedIndex.variantOf("Neon Rain [Live]")?.name)
        assertEquals("LIVE", RelatedIndex.variantOf("Live")?.name) // a folder named "Live"
        assertEquals("LIVE", RelatedIndex.variantOf("Neon Rain live 2024")?.name)
        assertEquals("COVER", RelatedIndex.variantOf("Neon Rain (Piano Cover)")?.name)
        assertEquals("COVER", RelatedIndex.variantOf("Neon Rain - Cover")?.name)
        // "Artist - Live Forever": the title is kept, not taken for a decoration.
        fun bases(t: String) = RelatedIndex.baseReadings(t, RelatedIndex.titleParts(t))
        assertTrue("live forever" in bases("Oasis - Live Forever (Official Video)"))
        assertTrue("cover me" in bases("Bruce Springsteen - Cover Me (Official Video)"))
        assertTrue("neon rain" in bases("Neon Rain - Live"))
    }

    @Test fun `a studio clip whose title says live is not a live video of the artist`() {
        val a = song("Band on the Run", "Paul McCartney", "Band on the Run")
        val clip = video("Paul McCartney - Live and Let Die (Official Video)", "Paul McCartney", 190)
        val lyric = video("Paul McCartney - Let Me Live (Lyric Video)", "Paul McCartney", 200)
        assertTrue(index(a, clip, lyric).relatedTo(a.location).none { it.relation == Relation.LIVE })
        val studio = song("Live Forever", "Oasis", "Definitely Maybe", 276)
        val v = video("Oasis - Live Forever (Official Video)", "Oasis", 280)
        assertEquals(Relation.CLIP, index(studio, v).relatedTo(studio.location).single().relation)
    }

    @Test fun `versions are recognised in english and french`() {
        fun v(t: String) = RelatedIndex.variantOf(t)?.name
        assertEquals("LIVE", v("Neon Rain (Live)"))
        assertEquals("LIVE", v("Neon Rain - Live at Wembley"))
        assertEquals("LIVE", v("Neon Rain en concert"))
        assertEquals("LIVE", v("Concert Live 2026"))
        assertEquals("ACOUSTIC", v("Neon Rain (Acoustic Version)"))
        assertEquals("ACOUSTIC", v("Neon Rain - Version acoustique"))
        assertEquals("REMIX", v("Neon Rain (DJ Foo Remix)"))
        assertEquals("COVER", v("Neon Rain (cover by Bar)"))
        assertEquals("LYRICS", v("Neon Rain (Lyric Video)"))
        assertEquals("LYRICS", v("Neon Rain (Paroles)"))
        assertEquals("CLIP", v("Neon Rain (Official Video)"))
        assertEquals("CLIP", v("Neon Rain (Clip officiel)"))
        assertNull(v("Neon Rain"))
        assertNull(v("Neon Rain (Remastered 2011)"))
    }

    @Test fun `artists are split and cleaned`() {
        assertEquals(listOf("mira vale", "solenne"), RelatedIndex.artistNames("Mira Vale feat. Solenne"))
        assertEquals(listOf("mira vale", "solenne"), RelatedIndex.artistNames("Mira Vale, Solenne"))
        assertEquals(listOf("mira vale"), RelatedIndex.artistNames("Mira Vale - Topic"))
        assertEquals(listOf("mira vale"), RelatedIndex.artistNames("Mira ValeVEVO"))
    }

    // ---------------------------------------------------------------- the same song

    @Test fun `the clip of a song and the song as audio`() {
        val a = song("Neon Rain", "Mira Vale", "Late Drive")
        val v = video("Mira Vale - Neon Rain (Official Video)", "Mira Vale", 203)
        val idx = index(a, v)
        val fromSong = idx.relatedTo(a.location)
        assertEquals(listOf(v.location), fromSong.map { it.entry.location })
        assertEquals(Relation.CLIP, fromSong.single().relation)
        val fromClip = idx.relatedTo(v.location)
        assertEquals(Relation.AUDIO, fromClip.single().relation)
        assertEquals(a.location, fromClip.single().entry.location)
    }

    @Test fun `live acoustic remix and cover versions`() {
        val studio = song("Neon Rain", "Mira Vale", "Late Drive", 190)
        val live = video("Neon Rain (Live at Olympia)", "Mira Vale", 260)
        val acoustic = song("Neon Rain - Version acoustique", "Mira Vale", "Sessions", 210)
        val remix = song("Neon Rain (DJ Foo Remix)", "Mira Vale", "Remixes", 300)
        val cover = song("Neon Rain (cover)", "Bar", "Covers", 200)
        val r = index(studio, live, acoustic, remix, cover).relatedTo(studio.location)
        assertEquals(Relation.LIVE, r.single { it.entry == live }.relation)
        assertEquals(Relation.ACOUSTIC, r.single { it.entry == acoustic }.relation)
        assertEquals(Relation.REMIX, r.single { it.entry == remix }.relation)
        // Another artist's song of the same name is not this song; a cover is, but only when the artist is the same or unknown.
        assertTrue(r.none { it.entry == cover })
    }

    @Test fun `from a live version the studio version is the original`() {
        val studio = song("Neon Rain", "Mira Vale", "Late Drive", 190)
        val live = song("Neon Rain (Live)", "Mira Vale", "Live Sessions", 250)
        val r = index(studio, live).relatedTo(live.location)
        assertEquals(Relation.ORIGINAL, r.single().relation)
    }

    @Test fun `exact duplicates and the item itself are never suggested`() {
        val a = song("Neon Rain", "Mira Vale", "Late Drive", 190)
        val copy = song("Neon Rain", "Mira Vale", "Downloads", 190, file = "Neon Rain (1).mp3")
        val remaster = song("Neon Rain (Remastered 2011)", "Mira Vale", "Best of", 191)
        val idx = index(a, copy, remaster)
        assertTrue(idx.relatedTo(a.location).isEmpty())
        assertTrue(idx.relatedTo("content://unknown").isEmpty())
    }

    @Test fun `two clips of the same song are one suggestion`() {
        val a = song("Neon Rain", "Mira Vale", "Late Drive", 190)
        val v1 = video("Neon Rain (Official Video)", "Mira Vale", 200)
        val v2 = video("Neon Rain (Official Video)", "Mira Vale", 201)
        val r = index(a, v1, v2).relatedTo(a.location)
        assertEquals(1, r.size)
    }

    @Test fun `two videos of an artist are not the same song because of the artist's name`() {
        val clip = video("Mira Vale - Neon Rain (Official Video)", "Mira Vale", 203)
        val lyric = video("Mira Vale - Glass Tide (Lyrics)", "Mira Vale", 211)
        val live = video("Mira Vale - Glass Tide (Live at Olympia)", "Mira Vale", 260)
        val other = video("Mira Vale - Late Drive", "Mira Vale", 192)
        val tagged = video("Mira Vale - Neon Rain (Acoustic)", "Some Label", 200, artist = "Mira Vale")
        val idx = index(clip, lyric, live, other, tagged)
        assertEquals(listOf(tagged.location), idx.relatedTo(clip.location).filter { it.relation != Relation.LIVE }.map { it.entry.location })
        assertTrue(idx.relatedTo(live.location).none { it.entry == other || it.entry == clip || it.entry == tagged })
        // The title of a "Title - Artist" video is still read.
        val song = song("Neon Rain", "Mira Vale", "Late Drive", 200)
        assertEquals(Relation.CLIP, index(song, video("Neon Rain - Mira Vale (Clip officiel)", "Mira Vale", 205)).relatedTo(song.location).single().relation)
    }

    @Test fun `the same title by another artist is another song`() {
        val a = song("Hold On", "Mira Vale", "Late Drive")
        val v = video("Hold On (Official Video)", "Some Band", 200, artist = "Some Band")
        assertTrue(index(a, v).relatedTo(a.location).isEmpty())
    }

    @Test fun `an unknown artist needs a compatible length`() {
        val a = song("Neon Rain", "Mira Vale", "Late Drive", 190)
        val near = video("Neon Rain", "", 196)
        val far = video("Neon Rain", "", 900)
        val r = index(a, near, far).relatedTo(a.location)
        assertEquals(listOf(near.location), r.map { it.entry.location })
        assertTrue(r.single().score < 100)
    }

    @Test fun `accents case and punctuation do not matter`() {
        val a = song("L'été indien", "Joe Dassin", "Best of")
        val v = video("JOE DASSIN - L ETE INDIEN (Clip Officiel)", "Joe Dassin", 200)
        assertEquals(Relation.CLIP, index(a, v).relatedTo(a.location).single().relation)
    }

    // ---------------------------------------------------------------- concerts, interviews

    @Test fun `a concert video and its tracks`() {
        val concert = video("Concert Live 2026", "HolyBrune", 5040)
        val tracks = (1..9).map { song("%02d Titre $it".format(it), "HolyBrune", "Concert Live 2026", 240, file = "%02d Titre $it.mp3".format(it)) }
        val other = song("Autre chanson", "HolyBrune", "Studio")
        val idx = index(concert, *tracks.reversed().toTypedArray(), other)
        val r = idx.relatedTo(concert.location).of(Relation.SAME_CONCERT).single()
        assertEquals(9, r.group.size)
        assertEquals(tracks.map { it.location }, r.group.map { it.location })
        assertEquals(tracks.first().location, r.entry.location)
        // From one track: the video of the same concert.
        val back = idx.relatedTo(tracks[3].location).of(Relation.SAME_CONCERT).single()
        assertEquals(concert.location, back.entry.location)
        assertFalse(back.isGroup)
    }

    @Test fun `a studio album or another artist's live album is not the same concert`() {
        val concert = video("Late Drive (Live at Olympia)", "Mira Vale", 3300)
        val studio = (1..4).map { song("Titre $it", "Mira Vale", "Late Drive", 200) }
        val other = (1..3).map { song("Song $it", "Someone Else", "Live at Olympia", 240) }
        val idx = index(concert, *studio.toTypedArray(), *other.toTypedArray())
        assertTrue(idx.relatedTo(concert.location).none { it.relation == Relation.SAME_CONCERT })
        assertTrue(idx.relatedTo(other[0].location).none { it.entry == concert })
    }

    @Test fun `a copy of what plays is not suggested`() {
        val live = video("Hellfest 2025 (Live)", "HolyBrune", 3600)
        val copy = video("Hellfest 2025 (Live)", "HolyBrune", 3601) // the same file, found again on the phone
        val other = video("Olympia 2024 (Live)", "HolyBrune", 4000)
        assertEquals(listOf(other.location), index(live, copy, other).relatedTo(live.location).map { it.entry.location })
    }

    @Test fun `the interviews of a channel are not about each of its videos`() {
        val v = video("Orelsan - Fast & Curious", "Konbini", 300)
        val itw = video("L'interview de Angèle", "Konbini", 900)
        val itw2 = video("Interview Orelsan", "Konbini", 900)
        val r = index(v, itw, itw2).relatedTo(v.location)
        assertTrue(r.none { it.entry == itw })
        assertEquals(Relation.INTERVIEW, r.single { it.entry == itw2 }.relation)
    }

    @Test fun `an interview and a documentary mention the artist`() {
        val a = song("Neon Rain", "HolyBrune", "Late Drive")
        val itw = podcast("L'interview de HolyBrune", "Studio Nord #148")
        val doc = video("HolyBrune - le documentaire", "Arte")
        val unrelated = podcast("L'interview de quelqu'un d'autre", "Studio Nord #149")
        val r = index(a, itw, doc, unrelated).relatedTo(a.location)
        assertEquals(Relation.INTERVIEW, r.single { it.entry == itw }.relation)
        assertEquals(Relation.DOCUMENTARY, r.single { it.entry == doc }.relation)
        assertTrue(r.none { it.entry == unrelated })
    }

    @Test fun `other live videos of the artist`() {
        val a = song("Neon Rain", "HolyBrune", "Late Drive")
        val live = video("Hellfest 2025 (Live)", "HolyBrune", 3600)
        val r = index(a, live).relatedTo(a.location)
        assertEquals(Relation.LIVE, r.single().relation)
    }

    // ---------------------------------------------------------------- books, films, soundtracks

    @Test fun `the film of a book and the book of a film`() {
        val b = book("Dune - Frank Herbert")
        val f = video("Dune (2021) Film complet VF", "Cinéma", 9300)
        val other = video("Dunes du Sahara documentaire", "Voyage", 900)
        val idx = index(b, f, other)
        val fromBook = idx.relatedTo(b.location)
        assertEquals(Relation.MOVIE, fromBook.single { it.entry == f }.relation)
        assertTrue(fromBook.none { it.entry == other })
        assertEquals(Relation.BOOK, idx.relatedTo(f.location).single { it.entry == b }.relation)
    }

    @Test fun `a short or generic title never links a book to a video`() {
        val b = book("Un")
        val v = video("Un jour", "x", 100)
        assertTrue(index(b, v).relatedTo(b.location).isEmpty())
    }

    @Test fun `a one word book title or an author is not found inside other names`() {
        val dune = book("Dune - Frank Herbert")
        val wonder = book("Wonder")
        val surf = video("Sand Dune Surfing in Namibia", "Travel", 600)
        val stevie = video("Stevie Wonder - Superstition", "Stevie Wonder", 250)
        val herbert = video("Frank Herbert, l'interview", "INA", 1200)
        val idx = index(dune, wonder, surf, stevie, herbert)
        assertTrue(idx.relatedTo(dune.location).isEmpty())
        assertTrue(idx.relatedTo(wonder.location).isEmpty())
        assertTrue(idx.relatedTo(stevie.location).none { it.relation == Relation.BOOK })
        // A long title is still found inside the name of its film.
        val lotr = book("Le Seigneur des anneaux")
        val film = video("Le Seigneur des anneaux La Communauté de l'anneau (2001)", "Cinéma", 10000)
        assertEquals(Relation.MOVIE, index(lotr, film).relatedTo(lotr.location).single().relation)
    }

    @Test fun `a trailer or a music video is not the film of a soundtrack`() {
        val trailer = video("Dune: Part Two | Official Trailer", "Warner", 180)
        val clip = video("Mira Vale - Glass Tide (Official Video)", "Mira Vale", 200)
        val ost = song("Main Theme", "Ludwig Göransson", "Oppenheimer (Official Soundtrack)", 200)
        val idx = index(trailer, clip, ost)
        assertTrue(idx.relatedTo(ost.location).isEmpty())
        assertTrue(idx.relatedTo(trailer.location).none { it.relation == Relation.SOUNDTRACK })
    }

    @Test fun `the soundtrack of a film`() {
        val f = video("Dune (2021) Film complet", "Cinéma", 9300)
        val ost = (1..4).map { song("Track $it", "Hans Zimmer", "Dune (Original Motion Picture Soundtrack)", 200, file = "0$it Track.mp3") }
        val idx = index(f, *ost.toTypedArray())
        val r = idx.relatedTo(f.location).single { it.relation == Relation.SOUNDTRACK }
        assertEquals(4, r.group.size)
        assertEquals(Relation.MOVIE, idx.relatedTo(ost[1].location).single().relation)
    }

    // ---------------------------------------------------------------- ranking, caps, sets

    @Test fun `the same song ranks above an interview and the cap holds`() {
        val a = song("Neon Rain", "HolyBrune", "Late Drive", 190)
        val clip = video("Neon Rain (Official Video)", "HolyBrune", 200)
        val itw = podcast("Interview HolyBrune", "Show")
        val lives = (1..20).map { video("Show $it (Live)", "HolyBrune", 3000 + it.toLong()) }
        val itws = (1..10).map { podcast("Interview HolyBrune $it", "Show $it") }
        val r = index(a, clip, itw, *lives.toTypedArray(), *itws.toTypedArray()).relatedTo(a.location)
        assertEquals(Relation.CLIP, r.first().relation)
        assertTrue(r.size <= RelatedIndex.CAP)
        assertTrue("at most three of a kind", Relation.entries.all { rel -> r.count { it.relation == rel } <= 3 })
        assertTrue(r.map { it.score }.zipWithNext().all { (x, y) -> x >= y })
    }

    @Test fun `an album gets what goes with its tracks and not its own tracks`() {
        val t1 = song("Neon Rain", "Mira Vale", "Late Drive")
        val t2 = song("Glass Tide", "Mira Vale", "Late Drive")
        val clip = video("Glass Tide (Official Video)", "Mira Vale", 200)
        val live = video("Neon Rain (Live)", "Mira Vale", 250)
        val idx = index(t1, t2, clip, live)
        val r = idx.relatedToAll(listOf(t1.location, t2.location))
        assertEquals(setOf(clip.location, live.location), r.map { it.entry.location }.toSet())
        assertTrue(r.none { it.entry == t1 || it.entry == t2 })
    }

    @Test fun `other file types are ignored and nothing is suggested for an empty library`() {
        val doc = entry("Neon Rain", LibraryType.DOCUMENTS)
        val a = song("Neon Rain", "Mira Vale")
        assertTrue(index(doc, a).relatedTo(a.location).isEmpty())
        assertTrue(RelatedIndex.EMPTY.relatedTo("x").isEmpty())
        assertEquals(0, RelatedIndex.EMPTY.size)
    }

    @Test fun `a rebuild after a change reuses the unchanged files and sees the new one`() {
        val a = song("Neon Rain", "Mira Vale", "Late Drive")
        val first = RelatedIndex.build(listOf(a))
        assertTrue(first.relatedTo(a.location).isEmpty())
        val v = video("Neon Rain (Official Video)", "Mira Vale")
        val second = RelatedIndex.build(listOf(a, v), first)
        assertEquals(v.location, second.relatedTo(a.location).single().entry.location)
        val third = RelatedIndex.build(listOf(a), second)
        assertTrue(third.relatedTo(a.location).isEmpty())
    }

    // ---------------------------------------------------------------- speed

    @Test fun `ten thousand files build and answer quickly`() {
        val all = ArrayList<LibraryEntry>()
        val artists = (0 until 400).map { "Artist $it" }
        for (i in 0 until 6000) all += song("Song number ${i % 3000} part", artists[i % artists.size], "Album ${i / 12}", 150L + i % 120)
        for (i in 0 until 2000) all += video("${artists[i % artists.size]} - Song number $i part (Official Video)", artists[i % artists.size], 160L + i % 100)
        for (i in 0 until 1000) all += book("Book title number $i")
        for (i in 0 until 500) all += podcast("Interview ${artists[i % artists.size]} #$i", "Show ${i % 20}")
        for (i in 0 until 500) all += video("Concert ${i % 50} (Live)", artists[i % artists.size], 3000)
        assertEquals(10_000, all.size)
        val t0 = System.nanoTime()
        val idx = RelatedIndex.build(all)
        val build = (System.nanoTime() - t0) / 1_000_000
        val t1 = System.nanoTime()
        val again = RelatedIndex.build(all, idx)
        val rebuild = (System.nanoTime() - t1) / 1_000_000
        val t2 = System.nanoTime()
        var found = 0
        for (i in 0 until 200) found += again.relatedTo(all[i * 37].location).size
        val queries = (System.nanoTime() - t2) / 1_000_000
        println("related: build $build ms, rebuild $rebuild ms, 200 queries $queries ms, $found suggestions")
        assertTrue("build $build ms", build < 6000)
        assertTrue("rebuild $rebuild ms", rebuild < build + 500)
        assertTrue("queries $queries ms", queries < 3000)
        assertTrue(found > 0)
        assertNotNull(again.relatedTo(all[0].location))
    }
}

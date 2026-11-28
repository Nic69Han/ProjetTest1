package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.audiobooks.AudioChapter
import app.grappin.audiobooks.AudioHit
import app.grappin.audiobooks.AudioWork
import app.grappin.audiobooks.Audiobook
import app.grappin.audiobooks.AudiobookQueue
import app.grappin.audiobooks.ChapterState
import app.grappin.discover.FreeBookState
import app.grappin.explorer.BookInfo
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ResultType
import app.grappin.library.HomeLogic
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.BookFilter
import app.grappin.library.TypeTiles
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerProgress
import app.grappin.player.PlayerState
import app.grappin.player.SleepTimer
import app.grappin.player.QueueEntry
import app.grappin.reader.KeepPill
import app.grappin.reader.KeepUi
import app.grappin.reader.KeptLine
import app.grappin.reader.ReaderPalette
import app.grappin.reader.ReaderTheme
import app.grappin.tempspace.TempBook
import app.grappin.ui.AudioActions
import app.grappin.ui.AudioExplorerState
import app.grappin.ui.AudioPageActions
import app.grappin.ui.AudioPageState
import app.grappin.ui.AudioUi
import app.grappin.ui.AudiobookPageContent
import app.grappin.ui.BookPageActions
import app.grappin.ui.BookPageContent
import app.grappin.ui.BooksContent
import app.grappin.ui.BooksMode
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerUiState
import app.grappin.ui.FullPlayer
import app.grappin.ui.GridActions
import app.grappin.ui.LibraryGridContent
import app.grappin.ui.MiniPlayer
import app.grappin.ui.PlayerHost
import app.grappin.ui.ShelfActions
import app.grappin.ui.TempAudio
import app.grappin.ui.TempSpaceActions
import app.grappin.ui.TempSpaceContent
import app.grappin.ui.TempSpaceUi
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test

/**
 * The nine screens of the audiobooks and the direct reading, dark, light and in French, with placeholders for the pictures (nothing is downloaded):
 * the audio home, the results, a reading's page, the player, the text book's page, the reader's "Keep" pill, the temporary space, the Books of the
 * library and the offline page.
 */
class AudiobookShots {
    private fun config(dark: Boolean, locale: String = "en") = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun shot(dark: Boolean, locale: String, tab: Int?, miniPlayer: PlayerHost? = null, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot { ShotFrame(dark, tab, 0, miniPlayer) { content() } }
    }

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")
    private fun hit(id: String, title: String, author: String, narrator: String, sec: Long, art: Int, downloads: Long = 0) =
        AudioHit(id, title, listOf(author), listOf("French"), narrator, sec, downloads, arts[art % arts.size])

    private val hits = listOf(
        hit("miserables", "Les Misérables, vol. 1 · Fantine", "Victor Hugo", "Marc Dupont", 17 * 3600L + 42 * 60, 3),
        hit("notredame", "Notre-Dame de Paris", "Victor Hugo", "Claire Beaumont", 14 * 3600L + 5 * 60, 5),
        hit("dernierjour", "Le Dernier Jour d’un condamné", "Victor Hugo", "Paul Meyer", 2 * 3600L + 38 * 60, 1),
        hit("contemplations", "Les Contemplations (extraits)", "Victor Hugo", "Élise Navarre", 3 * 3600L + 12 * 60, 4),
        hit("quatrevingt", "Quatrevingt-treize", "Victor Hugo", "Marc Dupont", 11 * 3600L + 20 * 60, 0),
    )
    private fun works(h: List<AudioHit>) = h.map { AudioWork(it.id, listOf(it, it.copy(id = it.id + "_b", narrator = "Paul Meyer", downloads = 1)).take(if (it.id == "miserables") 3 else 1)) }

    private fun explorer(locale: String, ui: AudioUi, query: String = "") = ExplorerUiState(query = query, filter = ExplorerFilter.BOOKS, bookLanguage = locale.take(2).let { if (it in listOf("fr", "es")) it else "en" })
    private fun content(state: ExplorerUiState, ui: AudioUi, playing: Boolean = false) = @androidx.compose.runtime.Composable { ExplorerContent(state, emptyList(), object : ExplorerActions {}, audio = ui) }

    // ---------------------------------------------------------------- B8xAudHome, B8xAudResults, B8xAudOffline

    private val home = AudioUi(AudioExplorerState(mode = BooksMode.AUDIO, language = "fr", popular = hits.take(3), newest = hits.drop(2)))
    private val results = AudioUi(
        AudioExplorerState(mode = BooksMode.AUDIO, language = "fr", query = "hugo", works = works(hits), started = true), object : AudioActions {}, playingId = "miserables", isPlaying = true, kept = setOf("dernierjour"),
    )
    private val offline = AudioUi(
        AudioExplorerState(mode = BooksMode.AUDIO, language = "fr", offline = true, shelvesFailed = true), keptBooks = listOf(hits[1], hits[4]), kept = setOf("notredame", "quatrevingt"),
    )

    @Test fun audio_home_dark() = shot(true, "en", null) { content(explorer("en", home), home)() }
    @Test fun audio_home_light() = shot(false, "en", null) { content(explorer("en", home), home)() }
    @Test fun audio_home_fr() = shot(false, "fr", null) { content(explorer("fr", home), home)() }
    @Test fun audio_results_dark() = shot(true, "en", null) { content(explorer("en", results, "hugo"), results)() }
    @Test fun audio_results_light() = shot(false, "en", null) { content(explorer("en", results, "hugo"), results)() }
    @Test fun audio_results_fr() = shot(true, "fr", null) { content(explorer("fr", results, "hugo"), results)() }
    @Test fun audio_offline_dark() = shot(true, "en", null) { content(explorer("en", offline), offline)() }
    @Test fun audio_offline_fr() = shot(false, "fr", null) { content(explorer("fr", offline), offline)() }

    // ---------------------------------------------------------------- B8xAudPage

    private val chapters = listOf(
        "Part 1 · Ch. 3 — The bishop’s light" to 760L, "Part 1 · Ch. 4 — At work" to 1335L, "Part 1 · Ch. 5 — Mgr Welcome" to 588L, "Part 1 · Ch. 6 — His house" to 842L,
        "Part 1 · Ch. 7 — Cravatte" to 331L, "Part 1 · Ch. 8 — After drinking" to 669L,
    ).mapIndexed { i, (t, d) -> AudioChapter(i + 3, t, "https://archive.org/download/miserables/c${i + 3}.mp3", "c.mp3", d, d * 8_000) }
    private val book = Audiobook("miserables", "Les Misérables", listOf("Victor Hugo"), "Marc Dupont", "fr", chapters, cover = arts[3])
    private val states = mapOf(3 to ChapterState.Kept("content://m/3", 3), 4 to ChapterState.Cloud, 5 to ChapterState.Cloud, 6 to ChapterState.Downloading(0.4f), 7 to ChapterState.Cloud, 8 to ChapterState.Failed("HTTP 503"))

    private fun page(selected: Set<Int>) = AudioPageState("miserables", hits[0], book, versions = works(hits).first().versions, selected = selected, savedChapter = 1, savedMs = 130_000)

    @Test fun audio_page_dark() = shot(true, "en", null) { AudiobookPageContent(page(setOf(5, 7)), states, 4, true, true, object : AudioPageActions {}) }
    @Test fun audio_page_light() = shot(false, "en", null) { AudiobookPageContent(page(emptySet()), states, null, false, false, object : AudioPageActions {}) }
    @Test fun audio_page_fr() = shot(true, "fr", null) { AudiobookPageContent(page(setOf(5, 7)), states, 4, false, true, object : AudioPageActions {}) }

    // ---------------------------------------------------------------- B8xAudPlayer (the page of the player is dark whatever the theme)

    private fun playerHost(streaming: Boolean = true, speed: Float = 1.25f): PlayerHost {
        val base = ExamplePlayerHost.nowPlaying()
        val tag = AudiobookQueue.tags(book, arts[3])[1]
        val st = PlayerState(
            loaded = true, mediaId = -7, title = tag.chapterTitle, subtitle = "Les Misérables", thumbnailUrl = arts[3], isPlaying = true, hasPrevious = true, hasNext = true, speed = speed, index = 1, count = 6,
            location = "stream:https://archive.org/download/miserables/c4.mp3", source = if (streaming) app.grappin.player.PlaySource.STREAM else app.grappin.player.PlaySource.LOCAL, audiobook = tag,
        )
        return object : PlayerHost by base {
            override val playerState: StateFlow<PlayerState> = MutableStateFlow(st)
            override val playerProgress: StateFlow<PlayerProgress> = MutableStateFlow(PlayerProgress(222_000, tag.chapterMs, 600_000))
            override val playerSleep: StateFlow<SleepTimer> = MutableStateFlow(SleepTimer(deadlineMs = 20 * 60_000L + android.os.SystemClock.elapsedRealtime()))
            override val playerQueue: StateFlow<List<QueueEntry>> = MutableStateFlow(chapters.mapIndexed { i, c -> QueueEntry(i, i.toLong(), c.title, "Les Misérables", false, arts[3], stream = i != 0) })
            override fun audiobookBookmarks(bookId: String) = kotlinx.coroutines.flow.flowOf(
                listOf(
                    app.grappin.data.AudioBookmarkEntity(1, bookId, 1, 61_000, 1), app.grappin.data.AudioBookmarkEntity(2, bookId, 3, 400_000, 2), app.grappin.data.AudioBookmarkEntity(3, bookId, 4, 12_000, 3),
                ),
            )
            override val audiobookResumedId: StateFlow<String?> = MutableStateFlow("miserables")
        }
    }

    private fun player(dark: Boolean, locale: String, landscape: Boolean = false) {
        rule.unsafeUpdateConfig(config(dark, locale).let { if (landscape) it.copy(screenWidth = 2400, screenHeight = 1080) else it })
        val host = playerHost()
        rule.snapshot { ShotFrame(true, null) { FullPlayer(host, onCollapse = {}) } }
    }

    @Test fun audio_player_dark() = player(true, "en")
    @Test fun audio_player_light() = player(false, "en")
    @Test fun audio_player_fr() = player(true, "fr")
    @Test fun audio_mini_player_dark() = shot(true, "en", 1, playerHost(streaming = true)) { Box(Modifier.fillMaxSize()) }
    @Test fun audio_mini_player_fr() = shot(false, "fr", 1, playerHost(streaming = false)) { Box(Modifier.fillMaxSize()) }

    // ---------------------------------------------------------------- B8xBookRead, B8xBookReader, B8xTempSpace

    private val textBook = ExplorerResult(
        ResultType.BOOK, "Les Misérables", "https://archive.org/details/miserables_ebook", ExplorerSource.ARCHIVE, "Victor Hugo", coverUrl = arts[3],
        book = BookInfo("ia:miserables_ebook", "fr", 1462, null, listOf("Victor Hugo")),
    )
    private val tempBooks = listOf(
        TempBook("a", "a.epub", "Madame Bovary", listOf("Gustave Flaubert"), arts[1], "u", "r", 4_000_000, 3), TempBook("b", "b.epub", "Candide", listOf("Voltaire"), arts[2], "u2", "r2", 1_000_000, 2),
    )
    private fun bookPage(state: FreeBookState = FreeBookState.Idle, copy: TempBook? = null, also: AudioWork? = works(hits).first()) =
        @androidx.compose.runtime.Composable { BookPageContent(textBook, state, reading = false, copy = copy, also = also, usedBytes = 1_400_000_000, limitBytes = 2_000_000_000, actions = object : BookPageActions {}) }

    @Test fun book_page_dark() = shot(true, "en", null) { bookPage()() }
    @Test fun book_page_light() = shot(false, "en", null) { bookPage(copy = tempBooks[0])() }
    @Test fun book_page_fr() = shot(true, "fr", null) { bookPage(FreeBookState.Downloading(0.3f, bytes = 1_200_000))() }

    private fun reader(dark: Boolean, locale: String, keep: KeepUi) {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            ShotFrame(dark, null) {
                val pal = ReaderPalette(if (dark) ReaderTheme.NIGHT else ReaderTheme.PAPER)
                Box(Modifier.fillMaxSize().background(pal.bg)) {
                    Column(Modifier.padding(top = 20.dp, start = 28.dp, end = 28.dp)) {
                        Box(Modifier.padding(bottom = 90.dp)) { KeepPill(pal, keep) {} }
                        Text("En 1815, M. Charles-François-Bienvenu Myriel était évêque de Digne. C’était un vieillard d’environ soixante-quinze ans.", color = pal.text, fontSize = 18.sp)
                    }
                    if (keep is KeepUi.Kept) KeptLine(pal, 20.dp, keep.title)
                }
            }
        }
    }

    @Test fun reader_keep_dark() = reader(true, "en", KeepUi.Offer)
    @Test fun reader_keep_light() = reader(false, "en", KeepUi.Busy)
    @Test fun reader_kept_fr() = reader(true, "fr", KeepUi.Kept("Les Misérables"))

    private val temp = TempSpaceUi(
        books = tempBooks, audio = listOf(TempAudio("notredame", "Notre-Dame de Paris", "Victor Hugo", arts[5], 310_000_000)), usedBytes = 2_000_000_000, limitBytes = 2_000_000_000, removedNow = 2, keptTitle = "Les Misérables",
    )

    @Test fun temp_space_dark() = shot(true, "en", null) { TempSpaceContent(temp, object : TempSpaceActions {}) }
    @Test fun temp_space_light() = shot(false, "en", null) { TempSpaceContent(temp.copy(removedNow = 0, keptTitle = null, usedBytes = 1_400_000_000), object : TempSpaceActions {}) }
    @Test fun temp_space_fr() = shot(true, "fr", null) { TempSpaceContent(temp, object : TempSpaceActions {}) }
    @Test fun temp_space_empty_dark() = shot(true, "en", null) { TempSpaceContent(TempSpaceUi(limitBytes = 2_000_000_000), object : TempSpaceActions {}) }

    // ---------------------------------------------------------------- B8xLibBooks

    private fun entry(title: String, art: Int, audio: Boolean, at: Long, progress: Float = 0f, duration: Long = 0, artist: String? = null) = LibraryEntry(
        "loc/$title", if (audio) "01 - $title.mp3" else "$title.epub", title, LibraryType.BOOKS, if (audio) "audio/mpeg" else "application/epub+zip", 1_000_000, at, if (audio) "Audiobooks / Victor Hugo / $title" else "",
        mediaId = if (audio) at else null, durationMs = duration, thumbnailUrl = arts[art], artist = artist, bookProgress = progress, audiobook = audio, parts = if (audio) listOf("loc/$title") else emptyList(), bookKey = if (audio) title else null,
    )
    private val libBooks = listOf(
        entry("Les Misérables", 3, false, 6, 0.38f), entry("Notre-Dame de Paris", 5, true, 5, duration = 14 * 3600_000L + 5 * 60_000L, artist = "Victor Hugo"), entry("Candide", 2, false, 4),
        entry("Quatrevingt-treize", 0, true, 3, duration = 11 * 3600_000L + 20 * 60_000L, artist = "Victor Hugo"), entry("Madame Bovary", 1, false, 2, 1f),
    )

    private fun library(dark: Boolean, locale: String) = shot(dark, locale, 1) {
        val counts = mapOf(LibraryType.MUSIC to 44, LibraryType.VIDEOS to 149, LibraryType.BOOKS to 8, LibraryType.DOCUMENTS to 1)
        LibraryGridContent(counts, HomeLogic.recentlyAdded(libBooks, 6), emptyMap(), object : GridActions {}, latest = TypeTiles.latest(libBooks), audioBooks = 3)
    }

    @Test fun library_tiles_dark() = library(true, "en")
    @Test fun library_tiles_fr() = library(false, "fr")
    @Test fun library_books_dark() = shot(true, "en", 1) { BooksContent(libBooks, BookFilter.ALL, {}, object : ShelfActions {}, audioLeftMs = { if (it.title.startsWith("Notre")) 7_800_000L else null }) }
    @Test fun library_books_audio_light() = shot(false, "en", 1) { BooksContent(libBooks, BookFilter.AUDIO, {}, object : ShelfActions {}, audioLeftMs = { if (it.title.startsWith("Notre")) 7_800_000L else null }) }
    @Test fun library_books_fr() = shot(true, "fr", 1) { BooksContent(libBooks, BookFilter.ALL, {}, object : ShelfActions {}, audioLeftMs = { if (it.title.startsWith("Notre")) 7_800_000L else null }) }
}

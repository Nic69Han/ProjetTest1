package app.grappin.library

import app.grappin.discover.FileBooksStore
import app.grappin.explorer.FileGenreStore
import app.grappin.explorer.FilePodcastCoverStore
import app.grappin.explorer.Genre
import app.grappin.explorer.GenreCatalog
import java.io.File

/**
 * The pictures of the home page's "Discover" cards, taken from what the Explorer already keeps on the phone (the genres' covers, the podcast
 * categories' covers, the free books' covers): nothing is asked of the network for them. A card whose picture is not known stays a colour.
 */
object DiscoverCoversLoader {
    /** Genres whose cover is a good picture of music / of the radio; the first one known wins. */
    private val MUSIC_KEYS = listOf("pop", "rock", "electro", "dance", "rap")
    private val RADIO_KEYS = listOf("dance", "jazz", "reggae", "latin", "rnb", "pop")

    /** Pure: the covers from the genres, the podcast covers (id -> address) and the books' covers. */
    fun pick(genres: List<Genre>, podcastCovers: Map<String, String>, bookCovers: List<String?>): DiscoverCovers {
        val withCover = genres.filter { !it.coverUrl.isNullOrBlank() }
        val music = MUSIC_KEYS.firstNotNullOfOrNull { k -> withCover.firstOrNull { it.key == k } } ?: withCover.firstOrNull()
        val radio = RADIO_KEYS.firstNotNullOfOrNull { k -> withCover.firstOrNull { it.key == k && it.coverUrl != music?.coverUrl } } ?: withCover.firstOrNull { it.coverUrl != music?.coverUrl }
        return DiscoverCovers(
            music = music?.coverUrl,
            podcasts = podcastCovers.toSortedMap().values.firstOrNull { it.isNotBlank() },
            radios = radio?.coverUrl,
            books = bookCovers.firstOrNull { !it.isNullOrBlank() },
        )
    }

    /** Reads the three small files; off the main thread. */
    fun load(filesDir: File, language: String): DiscoverCovers {
        val snapshot = FileGenreStore(File(filesDir, "explorer/genres.json")).load()
        val genres = if (snapshot == null) emptyList() else GenreCatalog.build(snapshot.deezer, snapshot.subCovers)
        val podcasts = FilePodcastCoverStore(File(filesDir, "explorer/podcast_covers.json")).load()?.covers.orEmpty()
        val books = FileBooksStore(File(filesDir, "discover/books"))
        val saved = books.load(language, null) ?: books.load("en", null)
        return pick(genres, podcasts, saved?.books?.map { it.coverUrl }.orEmpty())
    }
}

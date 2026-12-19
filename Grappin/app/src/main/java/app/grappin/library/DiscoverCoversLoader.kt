package app.grappin.library

import app.grappin.discover.FileBooksStore
import app.grappin.explorer.FileGenreStore
import app.grappin.explorer.FilePodcastCoverStore
import app.grappin.explorer.Genre
import app.grappin.explorer.NewsCacheCodec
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
    fun pick(genres: List<Genre>, podcastCovers: Map<String, String>, bookCovers: List<String?>, videoCover: String? = null, newsCover: String? = null): DiscoverCovers {
        val withCover = genres.filter { !it.coverUrl.isNullOrBlank() }
        val music = MUSIC_KEYS.firstNotNullOfOrNull { k -> withCover.firstOrNull { it.key == k } } ?: withCover.firstOrNull()
        val radio = RADIO_KEYS.firstNotNullOfOrNull { k -> withCover.firstOrNull { it.key == k && it.coverUrl != music?.coverUrl } } ?: withCover.firstOrNull { it.coverUrl != music?.coverUrl }
        return DiscoverCovers(
            music = music?.coverUrl,
            podcasts = podcastCovers.toSortedMap().values.firstOrNull { it.isNotBlank() },
            radios = radio?.coverUrl,
            books = bookCovers.firstOrNull { !it.isNullOrBlank() },
            videos = videoCover,
            news = newsCover,
        )
    }

    /**
     * A thumbnail of the cached shelves of an Actus category (the newest file of that category, whatever its locale): a video that is not a live
     * broadcast first. Reads one small file; null when there is none (the card is then a colour).
     */
    fun newsCover(newsDir: File, categoryId: String, localeKey: String? = null): String? {
        // The file of the language and country now in force first (a picture of news in another language is only the last resort).
        val own = localeKey?.let { File(newsDir, "news_${categoryId}_${it.replace(Regex("[^A-Za-z0-9_-]"), "")}.json") }?.takeIf { it.isFile }
        val file = own ?: newsDir.listFiles { f -> f.isFile && f.name.startsWith("news_${categoryId}_") && f.name.endsWith(".json") }?.maxByOrNull { it.lastModified() } ?: return null
        val snapshot = runCatching { NewsCacheCodec.decode(file.readText()) }.getOrNull() ?: return null
        val items = snapshot.shelves.flatMap { it.items }
        return (items.firstOrNull { !it.live && it.coverUrl != null } ?: items.firstOrNull { it.coverUrl != null })?.coverUrl
    }

    /** Reads the small files; off the main thread. */
    fun load(filesDir: File, language: String, newsKey: String? = null): DiscoverCovers {
        val snapshot = FileGenreStore(File(filesDir, "explorer/genres.json")).load()
        val genres = if (snapshot == null) emptyList() else GenreCatalog.build(snapshot.deezer, snapshot.subCovers)
        val podcasts = FilePodcastCoverStore(File(filesDir, "explorer/podcast_covers.json")).load()?.covers.orEmpty()
        val books = FileBooksStore(File(filesDir, "discover/books"))
        val saved = books.load(language, null) ?: books.load("en", null)
        val newsDir = File(filesDir, "explorer/news")
        return pick(genres, podcasts, saved?.books?.map { it.coverUrl }.orEmpty(), newsCover(newsDir, "gaming", newsKey), newsCover(newsDir, "news", newsKey))
    }
}

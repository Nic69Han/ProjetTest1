@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package app.grappin.reader

import android.content.Context
import android.net.Uri
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.search.StringSearchService
import org.readium.r2.shared.publication.services.search.searchServiceFactory
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.format.FormatHints
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.toAbsoluteUrl
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.File

/** Why a book could not be opened: each reason has its own message in the reader. */
enum class BookError {
    /** DRM (Adobe, LCP...) without a licence Grappin can use. Never bypassed. */
    PROTECTED,
    /** The file is missing, unreadable or not an EPUB (damaged, wrong format). */
    UNREADABLE,
}

sealed interface BookOpenResult {
    data class Ready(val publication: Publication) : BookOpenResult
    data class Failed(val error: BookError) : BookOpenResult
}

/**
 * Opens an EPUB with Readium. Only the book's own content is read: a protected publication (Adobe ADEPT, LCP) is recognised and
 * refused with [BookError.PROTECTED]; no attempt is made to unlock it.
 */
class BookOpener(context: Context) {
    private val app = context.applicationContext
    private val httpClient = DefaultHttpClient()
    private val assets = AssetRetriever(app.contentResolver, httpClient)
    private val opener = PublicationOpener(
        publicationParser = DefaultPublicationParser(app, httpClient, assets, pdfFactory = null),
        // Only the built-in fallback protection: it recognises the DRM schemes, it unlocks none.
        contentProtections = emptyList(),
    )

    /** [location] is what the Downloads list stores: a content:// or file:// URI, or an absolute file path. */
    suspend fun open(location: String): BookOpenResult {
        val url = (if (location.contains("://")) Uri.parse(location).toAbsoluteUrl() else File(location).toUrl())
            ?: return BookOpenResult.Failed(BookError.UNREADABLE)
        val asset = assets.retrieve(url, FormatHints(mediaType = MediaType.EPUB)).getOrNull()
            ?: return BookOpenResult.Failed(BookError.UNREADABLE)
        val publication = opener.open(
            asset, allowUserInteraction = false,
            onCreatePublication = { servicesBuilder.searchServiceFactory = StringSearchService.createDefaultFactory() },
        ).getOrNull() ?: run { asset.close(); return BookOpenResult.Failed(BookError.UNREADABLE) }
        if (publication.isRestricted) { publication.close(); return BookOpenResult.Failed(BookError.PROTECTED) }
        return BookOpenResult.Ready(publication)
    }
}

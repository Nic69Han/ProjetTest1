package app.grappin.player

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import app.grappin.data.MediaDateEntity
import app.grappin.data.PlayerDao
import app.grappin.library.DateStore
import app.grappin.library.PublishedDate
import app.grappin.library.ReleaseDates
import app.grappin.library.StoredDate

/**
 * Reads the date a media file tells with [MediaMetadataRetriever]: an audio file's recording date or year tag (ID3 TDRC / TYER, MP4 ©day), a video's creation
 * time. Blocking; never throws; null when the file says nothing usable (a container with no date often says 1904 or 1970: those are refused).
 */
object MediaDateReader {
    fun read(ctx: Context, location: String, video: Boolean): PublishedDate? {
        val r = try { MediaMetadataRetriever() } catch (e: Exception) { return null }
        try {
            if (location.startsWith("content://")) r.setDataSource(ctx, Uri.parse(location)) else r.setDataSource(location.removePrefix("file://"))
            // The date tag and the year tag together (the retriever fills the year for ID3v1, MP4's ©day and files that only carry a year).
            return ReleaseDates.fromTags(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE), r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR), video)
        } catch (e: Exception) { return null }
        finally { try { r.release() } catch (e: Exception) { /* the date is already read */ } }
    }
}

/** The [DateStore] of the app: Room's media_dates table. */
class RoomDateStore(private val dao: PlayerDao) : DateStore {
    override suspend fun load(): Map<String, StoredDate> = dao.mediaDates().associate { it.location to StoredDate(it.publishedAt, it.precision, it.stamp) }
    override suspend fun save(rows: Map<String, StoredDate>) {
        dao.saveMediaDates(rows.map { (l, d) -> MediaDateEntity(l, d.stamp, d.publishedAt, d.precision) })
    }
    override suspend fun forget(locations: List<String>) = dao.deleteMediaDates(locations)
}

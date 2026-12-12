package app.grappin.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * [WAITING_SPACE] (v11): held back by the free-space guard. Not a failure: the partial data is kept and the download goes back to
 * QUEUED by itself once the space is there (or at once when the user forces it).
 */
enum class DownloadStatus { QUEUED, DOWNLOADING, FINISHING, PAUSED, COMPLETED, FAILED, CANCELED, WAITING_SPACE }

/** Why a completed download is no longer on the phone (column [DownloadEntity.removedReason]). */
object RemovedReason {
    /** Put in Android's trash from Grappin (restorable for a while). */
    const val TRASHED = "TRASHED"
    /** Deleted by the user or the system. */
    const val DELETED = "DELETED"
    /** Found missing when the list was checked (deleted or moved by another app). */
    const val MISSING = "MISSING"
}

/** FILE = direct HTTP download (also stored as null for rows created before DB v3); MEDIA = yt-dlp download. */
enum class DownloadKind { FILE, MEDIA }

@Entity(tableName = "downloads", indices = [Index("redownloadOf")])
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val url: String,
    val fileName: String,
    val mimeType: String? = null,
    val totalBytes: Long = -1,
    val downloadedBytes: Long = 0,
    val acceptRanges: Boolean = false,
    /** Number of chunks the current partial file is split in (0 = not started). */
    val chunkCount: Int = 0,
    /** Comma separated bytes already downloaded per chunk. */
    val chunkProgress: String = "",
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val error: String? = null,
    val savedUri: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** Extra request headers required by the source (site module), as "Name: value" lines. */
    val headers: String? = null,
    /** Null for rows created before v3 (= [DownloadKind.FILE]). */
    val kind: DownloadKind? = null,
    /** MEDIA only: persisted yt-dlp options as JSON (see MediaOptionsCodec). */
    val ytdlpOptions: String? = null,
    /** MEDIA only: cover image shown in the download list. */
    val thumbnailUrl: String? = null,
    /** v4: 0 = highest ... 3 = low (see util.Priority). */
    @ColumnInfo(defaultValue = "2") val priority: Int = 2,
    /** v4: manual queue order, lower first. */
    @ColumnInfo(defaultValue = "0") val position: Long = 0,
    /** v4: expected hash as "algo:hex" (user, page or checksum file). */
    val checksum: String? = null,
    /** v4: null = not checked, "VERIFIED" or "MISMATCH". */
    val integrity: String? = null,
    /** v4: when the download finished (epoch millis). */
    val completedAt: Long? = null,
    /** v5: destination sub-folder set by an automatic rule; overrides the package's folder. */
    val folder: String? = null,
    /** v5: archive password set by an automatic rule, tried before the package's. */
    val archivePassword: String? = null,
    /** v5: null = follow the global setting, true / false = forced by an automatic rule. */
    val autoExtract: Boolean? = null,
    /** v8: media downloads only: "<extractor>:<id>" of the media (lower case), to recognise the same media behind another URL. */
    val mediaKey: String? = null,
    /** v8: what to do when this download turns out to be a duplicate: null = nothing special, "KEEP" = keep both files, "REPLACE" = replace [replacesIds]. */
    val dupAction: String? = null,
    /** v8: comma separated ids of the completed downloads this one replaces once it has finished. */
    val replacesIds: String? = null,
    /** v9: strong ETag (else Last-Modified) seen on the first response; sent as If-Range when the transfer is resumed. Null = server sent none. */
    val validator: String? = null,
    /** v11: kept by the user ("Keep"): never suggested for removal, never freed automatically. */
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    /** v11: this download ignores the "keep N GB free" threshold (the physical limit still applies). */
    @ColumnInfo(defaultValue = "0") val forceSpace: Boolean = false,
    /** v11: when the file stopped being on the phone (null = it is there); the row stays in the history. */
    val removedAt: Long? = null,
    /** v11: one of [RemovedReason]; null while [removedAt] is null. */
    val removedReason: String? = null,
    /** v11: last time the user opened or played the file from Grappin (null = never since it was downloaded). */
    val lastOpenedAt: Long? = null,
    /** v11: when the archive was successfully extracted (every part of the set gets it); null = not extracted by Grappin. */
    val extractedAt: Long? = null,
    /**
     * v11: set on a re-download: the id of the "no longer on the phone" row it replaces. That old row is hidden from the lists while this
     * download is queued, running or paused, comes back by itself if this one fails or is cancelled (or deleted), and is deleted when
     * this one completes.
     */
    val redownloadOf: Long? = null,
    /**
     * v12: HTTP / FTP / SFTP downloads write straight into their final MediaStore entry (created with IS_PENDING = 1 when the transfer
     * starts); this is that entry's content:// URI while the download is not finished, so a resume after a process restart reopens the
     * same entry. Null before the transfer starts, for yt-dlp downloads and once the file is published ([savedUri] takes over).
     */
    val pendingUri: String? = null,
    /** v12: the page (or site-module link) this file was found on; used to renew the link when it expires. Null for pasted direct links. */
    val sourceUrl: String? = null,
    /** v12: stable id of the file inside its source (site-module item id, "<module>:<id>"); null when the page offers none. */
    val sourceKey: String? = null,
    /**
     * v19: when the media was published (the engine's release or upload date; a podcast episode's publication date), epoch millis. For a calendar date
     * (year / month / day) it is midnight UTC of its first day, for a moment (a timestamp) the moment itself: see [app.grappin.library.DatePrecision].
     * Null when the source did not say (a file saved before v19, a plain link): the library then reads the file once, in the background (see [MediaDateEntity]).
     */
    val publishedAt: Long? = null,
    /** v19: one of [app.grappin.library.DatePrecision] (0 = [publishedAt] unknown). */
    @ColumnInfo(defaultValue = "0") val publishedPrecision: Int = 0,
) {
    val isMedia: Boolean get() = kind == DownloadKind.MEDIA
    /**
     * A plain download with progress but no pending entry: an earlier version left its partial file in the app folder, and it still ends with
     * a copy into Downloads (so it needs the room of that copy, see SpaceGuard.copyBytes).
     */
    val finishesByCopy: Boolean get() = !isMedia && pendingUri == null && downloadedBytes > 0
    /** A finished download whose file is not on the phone any more. */
    val isRemoved: Boolean get() = status == DownloadStatus.COMPLETED && removedAt != null
}

/** v4: per-package settings and order. A package is identified by its name (as in [DownloadEntity.packageName]). */
@Entity(tableName = "packages")
data class PackageEntity(
    @PrimaryKey val name: String,
    @ColumnInfo(defaultValue = "2") val priority: Int = 2,
    @ColumnInfo(defaultValue = "0") val position: Long = 0,
    /** Destination sub-folder under Downloads/Grappin; null = the package name. */
    val folder: String? = null,
    /** Archive password for this package. */
    val password: String? = null,
    val comment: String? = null,
)

/**
 * v5: daily download statistics, one row per day and host. The row with host "" only carries the seconds in which
 * something was downloading (for the average speed). Counters are only ever incremented.
 */
@Entity(tableName = "daily_stats", primaryKeys = ["day", "host"])
data class DayStatEntity(
    val day: String,
    val host: String,
    @ColumnInfo(defaultValue = "0") val bytes: Long = 0,
    @ColumnInfo(defaultValue = "0") val completed: Int = 0,
    @ColumnInfo(defaultValue = "0") val failed: Int = 0,
    @ColumnInfo(defaultValue = "0") val activeSeconds: Long = 0,
)

@Dao
interface StatsDao {
    @Query("SELECT * FROM daily_stats")
    fun observeAll(): Flow<List<DayStatEntity>>

    /** Retention: rows of days before [day] ("yyyy-MM-dd", sorts like the date). */
    @Query(PruneSql.STATS_BEFORE)
    suspend fun deleteBefore(day: String): Int

    @Query("INSERT OR IGNORE INTO daily_stats (day, host) VALUES (:day, :host)")
    suspend fun ensureRow(day: String, host: String)

    @Query("UPDATE daily_stats SET bytes = bytes + :bytes, completed = completed + :completed, failed = failed + :failed, activeSeconds = activeSeconds + :seconds WHERE day = :day AND host = :host")
    suspend fun addTo(day: String, host: String, bytes: Long, completed: Int, failed: Int, seconds: Long)
}

/**
 * v7: one download session (first download active until 30 s of nothing). [samples] is the downsampled speed curve and
 * [markers] the finished files, pauses and speed limits, both as compact JSON (see SessionCodec). [endedAt] of a
 * session still running is its last save.
 */
@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long,
    val totalBytes: Long,
    val filesCompleted: Int,
    val filesFailed: Int,
    val peakSpeed: Long,
    val avgSpeed: Long,
    val samples: String,
    val markers: String,
)

/** Just what pruning needs. */
data class SessionKey(val id: Long, val startedAt: Long)

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY startedAt DESC, id DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    /** Inserts (id 0) or replaces; returns the row id. */
    @Upsert
    suspend fun save(s: SessionEntity): Long

    @Query("SELECT id, startedAt FROM sessions")
    suspend fun keys(): List<SessionKey>

    /** Average speed (bytes/s) of the most recent session with a measured speed, or null. */
    @Query("SELECT avgSpeed FROM sessions WHERE avgSpeed > 0 ORDER BY startedAt DESC, id DESC LIMIT 1")
    suspend fun lastAvgSpeed(): Long?

    @Query("DELETE FROM sessions WHERE id IN (:ids)")
    suspend fun deleteIds(ids: List<Long>)
}

/** The retention statements, as constants so the JVM tests run exactly what Room runs. */
object PruneSql {
    const val STATS_BEFORE = "DELETE FROM daily_stats WHERE day < :day"
    const val PLAYBACK_IN = "DELETE FROM playback_state WHERE location IN (:locations)"
}

/** What goes when a file is deleted from the library, as constants so the JVM tests run exactly what Room runs. */
object ForgetSql {
    const val FAVORITES_IN = "DELETE FROM favorites WHERE location IN (:locations)"
    const val URLS_OF_FILES = "SELECT url FROM downloads WHERE savedUri IN (:locations)"
    const val PLAYLIST_ITEMS_IN = "DELETE FROM playlist_items WHERE location IN (:locations)"
}

/** The v11 statements, as constants so the JVM tests run exactly what Room runs. */
object DownloadSql {
    /** Ids per statement: under SQLite's 999-variable limit (Android 11) with room for the other parameters. */
    const val CHUNK = 500
    const val SET_PINNED = "UPDATE downloads SET pinned = :pinned WHERE id IN (:ids)"
    const val SET_FORCE_SPACE = "UPDATE downloads SET forceSpace = :force WHERE id IN (:ids)"
    const val MARK_REMOVED = "UPDATE downloads SET removedAt = :at, removedReason = :reason WHERE id IN (:ids) AND status = 'COMPLETED'"
    const val CLEAR_REMOVED = "UPDATE downloads SET removedAt = NULL, removedReason = NULL WHERE id IN (:ids)"
    const val TOUCH_OPENED = "UPDATE downloads SET lastOpenedAt = :now WHERE savedUri = :uri AND status = 'COMPLETED'"
    /** Every row except an old "not on the phone" row whose re-download is in progress (see [DownloadEntity.redownloadOf]). */
    const val OBSERVE_VISIBLE = "SELECT * FROM downloads d WHERE NOT EXISTS (SELECT 1 FROM downloads n WHERE n.redownloadOf = d.id AND n.status NOT IN ('FAILED', 'CANCELED')) ORDER BY d.id ASC"
    const val MARK_EXTRACTED = "UPDATE downloads SET extractedAt = :now WHERE id IN (:ids)"
}

/** The v12 statements, as constants so the JVM tests run exactly what Room runs. */
object DownloadSqlV12 {
    const val SET_PENDING = "UPDATE downloads SET pendingUri = :uri WHERE id = :id"
    /** Finished: the file is published, the pending entry is no longer one. */
    const val MARK_COMPLETED = "UPDATE downloads SET status = 'COMPLETED', error = :note, downloadedBytes = :size, totalBytes = :size, savedUri = :uri, completedAt = :now, fileName = :name, pendingUri = NULL WHERE id = :id"
    const val PENDING_ROWS = "SELECT id, pendingUri, status FROM downloads WHERE pendingUri IS NOT NULL"
    /** The pending entry is gone: the partial data with it. */
    const val CLEAR_PENDING = "UPDATE downloads SET pendingUri = NULL, downloadedBytes = 0, chunkProgress = '', chunkCount = 0 WHERE id = :id"
    /** A renewed link: new URL and headers, the note says so; progress, size and validator stay (the server decides whether they still fit). */
    const val RENEW_SOURCE = "UPDATE downloads SET url = :url, headers = :headers, error = :note WHERE id = :id"
}

/** Id and status of a download row: all the sweep of working files needs. */
data class IdStatus(val id: Long, val status: DownloadStatus)

/** A row that owns an unfinished MediaStore entry (see [DownloadEntity.pendingUri]). */
data class PendingRow(val id: Long, val pendingUri: String, val status: DownloadStatus)

object Integrity {
    const val VERIFIED = "VERIFIED"
    const val MISMATCH = "MISMATCH"
}

class Converters {
    @TypeConverter fun fromStatus(s: DownloadStatus): String = s.name
    @TypeConverter fun toStatus(s: String): DownloadStatus = DownloadStatus.valueOf(s)
    @TypeConverter fun fromKind(k: DownloadKind?): String? = k?.name
    @TypeConverter fun toKind(s: String?): DownloadKind? = s?.let { v -> DownloadKind.entries.firstOrNull { it.name == v } }
}

/** v6: a user playlist. */
@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** v6: one entry of a playlist, identified by the file location so it survives the download row being cleared. */
@Entity(tableName = "playlist_items")
data class PlaylistItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val location: String,
    val position: Int,
)

/**
 * v15: marks a playlist as made from a streaming link (Spotify, Deezer, Shazam, Boomplay): [sourceUrl] is that link, [coverUrl] the cover of
 * its list. Only these playlists hold "stream:<address>" entries (see [PlaylistStreamEntity]).
 */
@Entity(tableName = "streaming_playlists")
data class StreamingPlaylistEntity(
    @PrimaryKey val playlistId: Long,
    val sourceUrl: String,
    val service: String?,
    val coverUrl: String?,
)

/** v15: what a streaming playlist knows about one of its "stream:<address>" entries: title, artist, cover and length. */
@Entity(tableName = "playlist_streams", primaryKeys = ["playlistId", "location"])
data class PlaylistStreamEntity(
    val playlistId: Long,
    val location: String,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val durationMs: Long,
)

/** v6: last known playback position of a media file (playedAt = 0: never played). */
@Entity(tableName = "playback_state")
data class PlaybackStateEntity(
    @PrimaryKey val location: String,
    @ColumnInfo(defaultValue = "0") val positionMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val durationMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val playedAt: Long = 0,
)

/**
 * v13: where the reader stopped in an EPUB, identified by the file location like [PlaybackStateEntity]. [locator] is the Readium
 * Locator as JSON (the exact position, restored as is); [progress] is the position in the whole book, 0..1, shown as "34 %" in the lists.
 * [shelf] / [userOverride] say whether the file is listed with the Books or with the Documents (EPUB = Books unless the user moved it).
 */
@Entity(tableName = "book_state")
data class BookStateEntity(
    @PrimaryKey val location: String,
    /** Null for a file that was only filed on a shelf and never opened. */
    val locator: String?,
    val progress: Double,
    val title: String?,
    val updatedAt: Long,
    /** "BOOK" or "DOCUMENT" (see app.grappin.reader.Shelf). */
    val shelf: String,
    /** True once the user chose the shelf: the default for the file type no longer applies. */
    val userOverride: Boolean,
)

/** v13: a bookmark of an EPUB: the Locator as JSON, a short label (chapter title or text around the spot) and the progress in the book. */
@Entity(tableName = "book_bookmarks")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val location: String,
    val locator: String,
    val label: String,
    val progress: Double,
    val createdAt: Long,
)

/**
 * v10: a favourite, identified by the file location like playlist items (it survives the download row being cleared).
 * v17: it can also be a reference to a streamed title that is not on the phone: [location] is then "stream:<address>" and the columns below
 * keep what the list needs to show it (a file favourite leaves them empty). When the title is kept, the row is re-keyed to the file.
 */
@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val location: String,
    val addedAt: Long = System.currentTimeMillis(),
    val title: String? = null,
    val subtitle: String? = null,
    val thumbnailUrl: String? = null,
    /** "AUDIO" or "VIDEO" for a streamed reference; null for a file. */
    val kind: String? = null,
    @ColumnInfo(defaultValue = "0") val durationMs: Long = 0,
)

/**
 * v10: artist / album tags read from a media file, so the files are not opened again at every launch.
 * [stamp] is "size:modified" of the file when it was read; a different stamp means the file changed and must be read again.
 * Blank columns mean "read, nothing usable in the file".
 */
@Entity(tableName = "media_tags")
data class MediaTagsEntity(
    @PrimaryKey val location: String,
    val stamp: String,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
)

/**
 * v19: the publication date the background pass found for a media file (an audio file's tag year or date, a video's creation date), so the file is
 * not opened again at every launch. [stamp] is "size:modified" of the file when it was read (a different stamp means it changed and is read again);
 * [precision] 0 means "read, nothing usable in the file" (not asked again until the file changes).
 */
@Entity(tableName = "media_dates")
data class MediaDateEntity(
    @PrimaryKey val location: String,
    val stamp: String,
    val publishedAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val precision: Int = 0,
)

/**
 * v21: a liked page of the Explorer: a playlist or an album, an artist or a podcast show. It keeps only the reference: what the page shows while it
 * opens (title, owner, picture, how many titles) and what opens it again ([source] and [address], the ones the Explorer used). Nothing is downloaded.
 * [refKey] is the one key of the page, so liking it twice is one row (see [app.grappin.explorer.LikedPages]).
 */
@Entity(tableName = "liked_pages")
data class LikedPageEntity(
    @PrimaryKey val refKey: String,
    /** "PLAYLIST", "ALBUM", "ARTIST" or "SHOW". */
    val kind: String,
    /** The internal source of the result (never shown); "PODCAST" for a show. */
    val source: String,
    /** The address of the page (a show: the id the directory gave). */
    val address: String,
    val title: String,
    val subtitle: String? = null,
    val coverUrl: String? = null,
    /** How many titles (a playlist or an album) or episodes (a show) the source said; 0 when it did not. */
    @ColumnInfo(defaultValue = "0") val itemCount: Int = 0,
    /** The address of a show's own feed, when the directory gave it; null for the others. */
    val feedUrl: String? = null,
    val addedAt: Long,
)

/** The liked pages statements, as constants so the JVM tests run exactly what Room runs. */
object LikedPagesSql {
    const val OBSERVE = "SELECT * FROM liked_pages ORDER BY addedAt DESC, refKey ASC"
    /** The first like keeps its date: liking a page that is already liked changes nothing. */
    const val ADD = "INSERT OR IGNORE INTO liked_pages (refKey, kind, source, address, title, subtitle, coverUrl, itemCount, feedUrl, addedAt) VALUES (:refKey, :kind, :source, :address, :title, :subtitle, :coverUrl, :itemCount, :feedUrl, :addedAt)"
    const val REMOVE = "DELETE FROM liked_pages WHERE refKey = :refKey"
}

/** The favourites statements, as constants so the JVM tests run exactly what Room runs. */
object FavoritesSql {
    const val OBSERVE = "SELECT * FROM favorites ORDER BY addedAt DESC, location ASC"
    const val ADD = "INSERT OR IGNORE INTO favorites (location, addedAt) VALUES (:location, :addedAt)"
    const val REMOVE = "DELETE FROM favorites WHERE location = :location"
    /** A streamed title: its reference with what the list shows (the first add keeps its date, the details are refreshed). */
    const val ADD_REF = "INSERT OR IGNORE INTO favorites (location, addedAt, title, subtitle, thumbnailUrl, kind, durationMs) VALUES (:location, :addedAt, :title, :subtitle, :thumbnailUrl, :kind, :durationMs)"
    /** The streamed title was kept: its favourite now points at the file (kept as it is when the file is already a favourite). */
    const val REKEY = "UPDATE OR IGNORE favorites SET location = :to, title = NULL, subtitle = NULL, thumbnailUrl = NULL, kind = NULL, durationMs = 0 WHERE location = :from"
}

@Dao
abstract class PlayerDao {
    @Query(LikedPagesSql.OBSERVE)
    abstract fun observeLikedPages(): Flow<List<LikedPageEntity>>

    @Query(LikedPagesSql.ADD)
    abstract suspend fun addLikedPage(refKey: String, kind: String, source: String, address: String, title: String, subtitle: String?, coverUrl: String?, itemCount: Int, feedUrl: String?, addedAt: Long)

    @Query(LikedPagesSql.REMOVE)
    abstract suspend fun removeLikedPage(refKey: String)

    @Query(FavoritesSql.OBSERVE)
    abstract fun observeFavorites(): Flow<List<FavoriteEntity>>

    @Query(FavoritesSql.ADD)
    abstract suspend fun addFavorite(location: String, addedAt: Long)

    @Query(FavoritesSql.REMOVE)
    abstract suspend fun removeFavorite(location: String)

    @Query(FavoritesSql.ADD_REF)
    abstract suspend fun addFavoriteRef(location: String, addedAt: Long, title: String?, subtitle: String?, thumbnailUrl: String?, kind: String?, durationMs: Long)

    @Query(FavoritesSql.REKEY)
    abstract suspend fun rekeyFavoriteRow(from: String, to: String)

    /** [from] (a "stream:" reference) becomes [to] (the file): the file keeps its own date when it was already a favourite, and the reference is dropped. */
    @Transaction
    open suspend fun rekeyFavorite(from: String, to: String) {
        rekeyFavoriteRow(from, to)
        removeFavorite(from)
    }

    @Query("SELECT * FROM media_tags")
    abstract suspend fun mediaTags(): List<MediaTagsEntity>

    @Upsert
    abstract suspend fun saveMediaTags(rows: List<MediaTagsEntity>)

    @Query("DELETE FROM media_tags WHERE location IN (:locations)")
    abstract suspend fun deleteMediaTags(locations: List<String>)

    @Query("SELECT * FROM media_dates")
    abstract suspend fun mediaDates(): List<MediaDateEntity>

    @Upsert
    abstract suspend fun saveMediaDates(rows: List<MediaDateEntity>)

    @Query("DELETE FROM media_dates WHERE location IN (:locations)")
    abstract suspend fun deleteMediaDates(locations: List<String>)

    @Query("SELECT * FROM playlists ORDER BY name COLLATE NOCASE ASC, id ASC")
    abstract fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_items ORDER BY playlistId ASC, position ASC")
    abstract fun observePlaylistItems(): Flow<List<PlaylistItemEntity>>

    @Query("SELECT name FROM playlists")
    abstract suspend fun playlistNames(): List<String>

    @Query("SELECT name FROM playlists WHERE id = :id")
    abstract suspend fun playlistNameOf(id: Long): String?

    @Query("SELECT COUNT(*) FROM playlists WHERE id = :id")
    abstract suspend fun playlistCount(id: Long): Int

    @Query("SELECT location FROM playlist_items WHERE playlistId = :id ORDER BY position ASC")
    abstract suspend fun playlistLocations(id: Long): List<String>

    @Insert
    abstract suspend fun insertPlaylist(p: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    abstract suspend fun renamePlaylist(id: Long, name: String)

    @Query("DELETE FROM playlists WHERE id = :id")
    abstract suspend fun deletePlaylistRow(id: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :id")
    abstract suspend fun clearItems(id: Long)

    @Insert
    abstract suspend fun insertItems(items: List<PlaylistItemEntity>)

    @Transaction
    open suspend fun deletePlaylist(id: Long) { clearItems(id); deletePlaylistRow(id); deleteStreamsOf(id); deleteStreamingMark(id) }

    @Query("SELECT * FROM streaming_playlists")
    abstract fun observeStreamingPlaylists(): Flow<List<StreamingPlaylistEntity>>

    @Query("SELECT * FROM playlist_streams")
    abstract fun observePlaylistStreams(): Flow<List<PlaylistStreamEntity>>

    @Query("SELECT * FROM streaming_playlists WHERE sourceUrl = :sourceUrl LIMIT 1")
    abstract suspend fun streamingPlaylistFor(sourceUrl: String): StreamingPlaylistEntity?

    @Upsert
    abstract suspend fun saveStreamingMark(e: StreamingPlaylistEntity)

    @Upsert
    abstract suspend fun saveStreams(rows: List<PlaylistStreamEntity>)

    @Query("DELETE FROM playlist_streams WHERE playlistId = :id")
    abstract suspend fun deleteStreamsOf(id: Long)

    @Query("DELETE FROM streaming_playlists WHERE playlistId = :id")
    abstract suspend fun deleteStreamingMark(id: Long)

    @Query("DELETE FROM playlist_streams WHERE playlistId = :id AND location = :location")
    abstract suspend fun deleteStream(id: Long, location: String)

    /**
     * Saves a streaming list as a playlist: the one already made from the same [sourceUrl] (the list is updated in place), else a new one named
     * [name]. The entries are the "stream:<address>" locations of [tracks], in order, followed by whatever the playlist already held.
     */
    @Transaction
    open suspend fun saveStreamingPlaylist(sourceUrl: String, name: String, service: String?, coverUrl: String?, tracks: List<PlaylistStreamEntity>): Long {
        val known = streamingPlaylistFor(sourceUrl)?.playlistId?.takeIf { playlistCount(it) > 0 }
        val id = known ?: insertPlaylist(PlaylistEntity(name = app.grappin.player.PlaylistOps.uniqueName(name, playlistNames())))
        saveStreamingMark(StreamingPlaylistEntity(id, sourceUrl, service, coverUrl))
        saveStreams(tracks.map { it.copy(playlistId = id) })
        val existing = if (known != null) playlistLocations(id) else emptyList()
        replaceItems(id, app.grappin.player.StreamingPlaylists.merge(existing, tracks.map { it.location }))
        return id
    }

    /** Rewrites a playlist with [locations] in this order (add, remove and reorder all go through here). */
    @Transaction
    open suspend fun replaceItems(id: Long, locations: List<String>) {
        clearItems(id)
        insertItems(locations.mapIndexed { i, l -> PlaylistItemEntity(playlistId = id, location = l, position = i) })
    }

    @Query("SELECT location FROM playback_state")
    abstract suspend fun playbackLocations(): List<String>

    @Query("SELECT * FROM playback_state")
    abstract suspend fun states(): List<PlaybackStateEntity>

    @Query("SELECT location FROM favorites")
    abstract suspend fun favoriteLocations(): List<String>

    @Query(PruneSql.PLAYBACK_IN)
    abstract suspend fun deletePlaybackStates(locations: List<String>)

    @Query(ForgetSql.FAVORITES_IN)
    abstract suspend fun deleteFavorites(locations: List<String>)

    /** The addresses the downloads of these files came from (a favourite may still point at one of them, see [forgetFiles]). */
    @Query(ForgetSql.URLS_OF_FILES)
    abstract suspend fun urlsOfFiles(locations: List<String>): List<String>

    @Query(ForgetSql.PLAYLIST_ITEMS_IN)
    abstract suspend fun deletePlaylistItemsAt(locations: List<String>)

    /** A file was deleted: its saved position, favourite, playlist entries and cached tags go with it. */
    @Transaction
    open suspend fun forgetFiles(locations: List<String>) {
        // SQLite binds at most 999 parameters per statement on older Android versions.
        for (chunk in locations.distinct().chunked(500)) {
            deletePlaybackStates(chunk)
            deleteFavorites(chunk)
            // A favourite that still points at the streamed address of a deleted file goes too (it would come back as a cloud entry).
            val refs = urlsOfFiles(chunk).map { app.grappin.player.Favorites.streamKey(it) }.distinct()
            for (c in refs.chunked(500)) deleteFavorites(c)
            deletePlaylistItemsAt(chunk)
            deleteMediaTags(chunk)
            deleteMediaDates(chunk)
        }
    }

    @Query("SELECT * FROM playback_state")
    abstract fun observeStates(): Flow<List<PlaybackStateEntity>>

    @Query("INSERT OR REPLACE INTO playback_state (location, positionMs, durationMs, playedAt) VALUES (:location, :positionMs, :durationMs, :playedAt)")
    abstract suspend fun saveState(location: String, positionMs: Long, durationMs: Long, playedAt: Long)

    /** The saved position of one file (the player widget reads it to resume where the listening stopped). */
    @Query("SELECT * FROM playback_state WHERE location = :location")
    abstract suspend fun stateOf(location: String): PlaybackStateEntity?

    /** The file played last (null when nothing was ever played). */
    @Query("SELECT * FROM playback_state WHERE playedAt > 0 ORDER BY playedAt DESC LIMIT 1")
    abstract suspend fun lastPlayedState(): PlaybackStateEntity?
}

/** The statements of the reader tables, plain strings so that a JVM test can run them against SQLite (see MigrationV13SqlTest). */
object BookSql {
    /** Writes the position; the shelf of an existing row is kept (a new row starts on the Books shelf, not overridden). */
    const val SAVE_STATE = "INSERT INTO book_state (location, locator, progress, title, updatedAt, shelf, userOverride) VALUES (:location, :locator, :progress, :title, :updatedAt, 'BOOK', 0) " +
        "ON CONFLICT(location) DO UPDATE SET locator = excluded.locator, progress = excluded.progress, title = excluded.title, updatedAt = excluded.updatedAt"
    /** Files the book on a shelf by the user's choice (creates the row when the file was never opened). */
    const val SET_SHELF = "INSERT INTO book_state (location, locator, progress, title, updatedAt, shelf, userOverride) VALUES (:location, NULL, 0, NULL, :now, :shelf, 1) " +
        "ON CONFLICT(location) DO UPDATE SET shelf = excluded.shelf, userOverride = 1"
    /** Back to the default shelf of the file type. */
    const val CLEAR_SHELF = "UPDATE book_state SET userOverride = 0, shelf = :shelf WHERE location = :location"
    const val STATE_OF = "SELECT * FROM book_state WHERE location = :location"
    const val OBSERVE_STATES = "SELECT * FROM book_state"
    const val DELETE_STATE = "DELETE FROM book_state WHERE location = :location"
    const val OBSERVE_BOOKMARKS = "SELECT * FROM book_bookmarks WHERE location = :location ORDER BY progress ASC, createdAt ASC"
    const val ADD_BOOKMARK = "INSERT INTO book_bookmarks (location, locator, label, progress, createdAt) VALUES (:location, :locator, :label, :progress, :createdAt)"
    const val DELETE_BOOKMARK = "DELETE FROM book_bookmarks WHERE id = :id"
    const val DELETE_BOOKMARKS = "DELETE FROM book_bookmarks WHERE location = :location"
}

@Dao
interface BookDao {
    @Query(BookSql.SAVE_STATE)
    suspend fun saveState(location: String, locator: String, progress: Double, title: String?, updatedAt: Long)

    @Query(BookSql.SET_SHELF)
    suspend fun setShelf(location: String, shelf: String, now: Long)

    @Query(BookSql.CLEAR_SHELF)
    suspend fun clearShelf(location: String, shelf: String)

    @Query(BookSql.STATE_OF)
    suspend fun stateOf(location: String): BookStateEntity?

    @Query(BookSql.OBSERVE_STATES)
    fun observeStates(): Flow<List<BookStateEntity>>

    @Query(BookSql.DELETE_STATE)
    suspend fun deleteState(location: String)

    @Query(BookSql.OBSERVE_BOOKMARKS)
    fun observeBookmarks(location: String): Flow<List<BookmarkEntity>>

    @Query(BookSql.ADD_BOOKMARK)
    suspend fun addBookmark(location: String, locator: String, label: String, progress: Double, createdAt: Long)

    @Query(BookSql.DELETE_BOOKMARK)
    suspend fun deleteBookmark(id: Long)

    @Query(BookSql.DELETE_BOOKMARKS)
    suspend fun deleteBookmarks(location: String)
}

@Dao
abstract class DownloadDao {
    @Query(DownloadSql.OBSERVE_VISIBLE)
    abstract fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    abstract suspend fun get(id: Long): DownloadEntity?

    /** The completed download saved at [uri] (the player widget names the file it resumes). */
    @Query("SELECT * FROM downloads WHERE savedUri = :uri AND status = 'COMPLETED' LIMIT 1")
    abstract suspend fun bySavedUri(uri: String): DownloadEntity?

    @Query("SELECT * FROM downloads")
    abstract suspend fun getAll(): List<DownloadEntity>

    @Query("SELECT id, status FROM downloads")
    abstract suspend fun idStatuses(): List<IdStatus>

    /** Same projection as a live flow (the completion notifications only need to see statuses change). */
    @Query("SELECT id, status FROM downloads")
    abstract fun observeIdStatuses(): Flow<List<IdStatus>>

    @Query("SELECT * FROM downloads WHERE status = :status ORDER BY id ASC")
    abstract suspend fun byStatus(status: DownloadStatus): List<DownloadEntity>

    @Insert
    abstract suspend fun insertAll(items: List<DownloadEntity>): List<Long>

    @Query("DELETE FROM downloads WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("DELETE FROM downloads WHERE id IN (:ids)")
    protected abstract suspend fun deleteIdsChunk(ids: List<Long>)
    open suspend fun deleteIds(ids: List<Long>) { for (c in ids.chunked(DownloadSql.CHUNK)) deleteIdsChunk(c) }

    @Query("DELETE FROM downloads WHERE status = 'COMPLETED'")
    abstract suspend fun deleteCompleted()

    // ---- v4: packages, priority, order, integrity
    @Query("SELECT * FROM packages ORDER BY position ASC, name ASC")
    abstract fun observePackages(): Flow<List<PackageEntity>>

    @Query("SELECT * FROM packages")
    abstract suspend fun getPackages(): List<PackageEntity>

    @Query("SELECT * FROM packages WHERE name = :name")
    abstract suspend fun getPackage(name: String): PackageEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertPackages(list: List<PackageEntity>)

    @Query("SELECT COALESCE(MAX(position), 0) FROM downloads")
    abstract suspend fun maxPosition(): Long

    @Query("SELECT COALESCE(MAX(position), 0) FROM packages")
    abstract suspend fun maxPackagePosition(): Long

    @Query("UPDATE packages SET folder = :folder, password = :password, comment = :comment WHERE name = :name")
    abstract suspend fun setPackageSettings(name: String, folder: String?, password: String?, comment: String?)

    @Query("UPDATE packages SET priority = :priority WHERE name = :name")
    abstract suspend fun setPackagePriority(name: String, priority: Int)

    @Query("UPDATE packages SET position = :position WHERE name = :name")
    abstract suspend fun setPackagePosition(name: String, position: Long)

    @Query("DELETE FROM packages WHERE name NOT IN (SELECT DISTINCT packageName FROM downloads)")
    abstract suspend fun deleteOrphanPackages()

    @Query("UPDATE downloads SET priority = :priority WHERE id = :id")
    abstract suspend fun setPriority(id: Long, priority: Int)

    @Query("UPDATE downloads SET position = :position WHERE id = :id")
    abstract suspend fun setPosition(id: Long, position: Long)

    @Query("UPDATE downloads SET checksum = :checksum, integrity = :integrity WHERE id = :id")
    abstract suspend fun setChecksum(id: Long, checksum: String?, integrity: String?)

    @Query("UPDATE downloads SET integrity = :integrity WHERE id = :id")
    abstract suspend fun setIntegrity(id: Long, integrity: String?)

    @Query("UPDATE downloads SET error = :note WHERE id = :id")
    abstract suspend fun setNote(id: Long, note: String?)

    @Query("UPDATE downloads SET savedUri = NULL, error = :note WHERE id = :id")
    abstract suspend fun clearSaved(id: Long, note: String?)

    @Query("SELECT * FROM downloads WHERE packageName = :pkg")
    abstract suspend fun byPackage(pkg: String): List<DownloadEntity>

    /** Points a media download at another version of the same title (see DrmFallback). */
    @Query("UPDATE downloads SET url = :url, ytdlpOptions = :options WHERE id = :id")
    abstract suspend fun setMediaSource(id: Long, url: String, options: String)

    @Query("UPDATE downloads SET status = :status, error = :error WHERE id = :id")
    abstract suspend fun setStatus(id: Long, status: DownloadStatus, error: String?)

    @Query("UPDATE downloads SET downloadedBytes = :bytes, chunkProgress = :chunks WHERE id = :id")
    abstract suspend fun setProgress(id: Long, bytes: Long, chunks: String)

    @Query("UPDATE downloads SET chunkCount = :count WHERE id = :id")
    abstract suspend fun setChunkCount(id: Long, count: Int)

    @Query("UPDATE downloads SET totalBytes = :total WHERE id = :id")
    abstract suspend fun setTotal(id: Long, total: Long)

    /** Called when the server turned out not to honour Range requests. */
    @Query("UPDATE downloads SET acceptRanges = 0, downloadedBytes = 0, chunkProgress = '', chunkCount = 0 WHERE id = :id")
    abstract suspend fun disableRanges(id: Long)

    @Query("UPDATE downloads SET downloadedBytes = 0, chunkProgress = '', chunkCount = 0 WHERE id = :id")
    abstract suspend fun resetProgress(id: Long)

    @Query("UPDATE downloads SET validator = :validator WHERE id = :id")
    abstract suspend fun setValidator(id: Long, validator: String?)

    /** The remote file changed: forget progress and validator; keep ranges only if the new size is known. */
    @Query("UPDATE downloads SET downloadedBytes = 0, chunkProgress = '', chunkCount = 0, validator = NULL, totalBytes = :total, acceptRanges = CASE WHEN :total > 0 THEN acceptRanges ELSE 0 END WHERE id = :id")
    abstract suspend fun restartFresh(id: Long, total: Long)

    /** The finished yt-dlp downloads of a package (to know where a finished track belongs in a playlist built from a streaming link). */
    @Query("SELECT * FROM downloads WHERE packageName = :pkg AND kind = 'MEDIA' AND status = 'COMPLETED' AND savedUri IS NOT NULL")
    abstract suspend fun completedMedia(pkg: String): List<DownloadEntity>

    @Query(DownloadSqlV12.MARK_COMPLETED)
    abstract suspend fun markCompleted(id: Long, size: Long, uri: String, note: String?, name: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET fileName = :name WHERE id = :id")
    abstract suspend fun setFileName(id: Long, name: String)

    @Query("UPDATE downloads SET downloadedBytes = :bytes, totalBytes = :total WHERE id = :id")
    abstract suspend fun setMediaProgress(id: Long, bytes: Long, total: Long)

    @Query("UPDATE downloads SET status = :to, error = NULL WHERE status IN (:from)")
    abstract suspend fun moveStatuses(from: List<DownloadStatus>, to: DownloadStatus)

    // ---- v11: pin, free-space guard, files no longer on the phone, last opened, extracted
    // The id lists below are cut in chunks (DownloadSql.CHUNK): SQLite on Android 11 accepts 999 variables per statement.
    @Query(DownloadSql.SET_PINNED)
    protected abstract suspend fun setPinnedChunk(ids: List<Long>, pinned: Boolean)
    open suspend fun setPinned(ids: List<Long>, pinned: Boolean) { for (c in ids.chunked(DownloadSql.CHUNK)) setPinnedChunk(c, pinned) }

    @Query(DownloadSql.SET_FORCE_SPACE)
    protected abstract suspend fun setForceSpaceChunk(ids: List<Long>, force: Boolean)
    open suspend fun setForceSpace(ids: List<Long>, force: Boolean) { for (c in ids.chunked(DownloadSql.CHUNK)) setForceSpaceChunk(c, force) }

    @Query(DownloadSql.MARK_REMOVED)
    protected abstract suspend fun markRemovedChunk(ids: List<Long>, at: Long, reason: String)
    open suspend fun markRemoved(ids: List<Long>, at: Long, reason: String) { for (c in ids.chunked(DownloadSql.CHUNK)) markRemovedChunk(c, at, reason) }

    @Query(DownloadSql.CLEAR_REMOVED)
    protected abstract suspend fun clearRemovedChunk(ids: List<Long>)
    open suspend fun clearRemoved(ids: List<Long>) { for (c in ids.chunked(DownloadSql.CHUNK)) clearRemovedChunk(c) }

    @Query(DownloadSql.TOUCH_OPENED)
    abstract suspend fun touchOpened(uri: String, now: Long)

    @Query(DownloadSql.MARK_EXTRACTED)
    protected abstract suspend fun markExtractedChunk(ids: List<Long>, now: Long)
    open suspend fun markExtracted(ids: List<Long>, now: Long) { for (c in ids.chunked(DownloadSql.CHUNK)) markExtractedChunk(c, now) }

    @Query("SELECT * FROM downloads WHERE id IN (:ids)")
    protected abstract suspend fun getManyChunk(ids: List<Long>): List<DownloadEntity>
    open suspend fun getMany(ids: List<Long>): List<DownloadEntity> = ids.chunked(DownloadSql.CHUNK).flatMap { getManyChunk(it) }

    /** Other finished downloads that point at the same stored file: deleting the file would break them. */
    @Query("SELECT COUNT(*) FROM downloads WHERE savedUri = :uri AND status = 'COMPLETED' AND id != :exceptId")
    abstract suspend fun completedUsing(uri: String, exceptId: Long): Int

    // ---- v12: in-place MediaStore writing, link renewal
    @Query(DownloadSqlV12.SET_PENDING)
    abstract suspend fun setPendingUri(id: Long, uri: String?)

    @Query(DownloadSqlV12.PENDING_ROWS)
    abstract suspend fun pendingRows(): List<PendingRow>

    @Query(DownloadSqlV12.CLEAR_PENDING)
    abstract suspend fun clearPending(id: Long)

    @Query(DownloadSqlV12.RENEW_SOURCE)
    abstract suspend fun renewSource(id: Long, url: String, headers: String?, note: String?)
}

@Database(entities = [DownloadEntity::class, PackageEntity::class, DayStatEntity::class, PlaylistEntity::class, PlaylistItemEntity::class, PlaybackStateEntity::class, SessionEntity::class, FavoriteEntity::class, MediaTagsEntity::class, BookStateEntity::class, BookmarkEntity::class, StreamPlayEntity::class, StreamingPlaylistEntity::class, PlaylistStreamEntity::class, AudiobookStateEntity::class, AudioBookmarkEntity::class, MediaDateEntity::class, LikedPageEntity::class], version = 21, exportSchema = false)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun statsDao(): StatsDao
    abstract fun playerDao(): PlayerDao
    abstract fun sessionDao(): SessionDao
    abstract fun bookDao(): BookDao
    abstract fun streamDao(): StreamPlayDao
    abstract fun audiobookDao(): AudiobookDao
}

/** v1 -> v2: per-download extra request headers (nullable, existing rows keep working untouched). */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE downloads ADD COLUMN headers TEXT")
    }
}

/** v2 -> v3: yt-dlp media downloads. Three nullable columns; existing rows are untouched (kind NULL = FILE). */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE downloads ADD COLUMN kind TEXT")
        db.execSQL("ALTER TABLE downloads ADD COLUMN ytdlpOptions TEXT")
        db.execSQL("ALTER TABLE downloads ADD COLUMN thumbnailUrl TEXT")
    }
}

/**
 * v3 -> v4: priorities, manual order, per-package settings, integrity. Only adds columns / a table; no data is touched.
 * Kept as plain SQL so a JVM test can run it against a v3-shaped database.
 */
val MIGRATION_3_4_SQL: List<String> = listOf(
    "ALTER TABLE downloads ADD COLUMN priority INTEGER NOT NULL DEFAULT 2",
    "ALTER TABLE downloads ADD COLUMN position INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE downloads ADD COLUMN checksum TEXT",
    "ALTER TABLE downloads ADD COLUMN integrity TEXT",
    "ALTER TABLE downloads ADD COLUMN completedAt INTEGER",
    "CREATE TABLE IF NOT EXISTS packages (name TEXT NOT NULL, priority INTEGER NOT NULL DEFAULT 2, position INTEGER NOT NULL DEFAULT 0, folder TEXT, password TEXT, comment TEXT, PRIMARY KEY(name))",
    // Keep the existing order: files by id, packages by their first file.
    "UPDATE downloads SET position = id",
    "INSERT OR IGNORE INTO packages (name, position) SELECT packageName, MIN(id) FROM downloads GROUP BY packageName",
)

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_3_4_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v4 -> v5: per-download values set by automatic rules (destination sub-folder, archive password, auto-extract: three
 * nullable columns) and the new daily statistics table; no existing data is touched. Plain SQL so a JVM test can run it against a v4-shaped database.
 */
val MIGRATION_4_5_SQL: List<String> = listOf(
    "ALTER TABLE downloads ADD COLUMN folder TEXT",
    "ALTER TABLE downloads ADD COLUMN archivePassword TEXT",
    "ALTER TABLE downloads ADD COLUMN autoExtract INTEGER",
    // Daily statistics start empty: nothing is derived from existing rows.
    "CREATE TABLE IF NOT EXISTS daily_stats (day TEXT NOT NULL, host TEXT NOT NULL, bytes INTEGER NOT NULL DEFAULT 0, completed INTEGER NOT NULL DEFAULT 0, failed INTEGER NOT NULL DEFAULT 0, activeSeconds INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(day, host))",
)

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_4_5_SQL.forEach { db.execSQL(it) }
    }
}

/** v5 -> v6: playlists, their items and saved playback positions: three new tables, nothing existing is touched. */
val MIGRATION_5_6_SQL: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS playlists (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, createdAt INTEGER NOT NULL)",
    "CREATE TABLE IF NOT EXISTS playlist_items (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, playlistId INTEGER NOT NULL, location TEXT NOT NULL, position INTEGER NOT NULL)",
    "CREATE TABLE IF NOT EXISTS playback_state (location TEXT NOT NULL, positionMs INTEGER NOT NULL DEFAULT 0, durationMs INTEGER NOT NULL DEFAULT 0, playedAt INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(location))",
)

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_5_6_SQL.forEach { db.execSQL(it) }
    }
}

/** v6 -> v7: download sessions for the statistics screen: one new table, nothing existing is touched. */
val MIGRATION_6_7_SQL: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS sessions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, startedAt INTEGER NOT NULL, endedAt INTEGER NOT NULL, totalBytes INTEGER NOT NULL, filesCompleted INTEGER NOT NULL, filesFailed INTEGER NOT NULL, peakSpeed INTEGER NOT NULL, avgSpeed INTEGER NOT NULL, samples TEXT NOT NULL, markers TEXT NOT NULL)",
)

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_6_7_SQL.forEach { db.execSQL(it) }
    }
}

/** v7 -> v8: duplicate handling (media key, what to do with a duplicate, which old downloads it replaces): three nullable columns. */
val MIGRATION_7_8_SQL: List<String> = listOf(
    "ALTER TABLE downloads ADD COLUMN mediaKey TEXT",
    "ALTER TABLE downloads ADD COLUMN dupAction TEXT",
    "ALTER TABLE downloads ADD COLUMN replacesIds TEXT",
)

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_7_8_SQL.forEach { db.execSQL(it) }
    }
}

val MIGRATION_8_9_SQL: List<String> = listOf(
    "ALTER TABLE downloads ADD COLUMN validator TEXT",
)

val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_8_9_SQL.forEach { db.execSQL(it) }
    }
}

/** v9 -> v10: favourites and the artist / album tag cache: two new tables, nothing existing is touched. */
val MIGRATION_9_10_SQL: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS favorites (location TEXT NOT NULL, addedAt INTEGER NOT NULL, PRIMARY KEY(location))",
    "CREATE TABLE IF NOT EXISTS media_tags (location TEXT NOT NULL, stamp TEXT NOT NULL, artist TEXT, album TEXT, albumArtist TEXT, PRIMARY KEY(location))",
)

val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_9_10_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v10 -> v11: space management. Seven columns on downloads (pinned and force-space flags default to 0, the others are nullable, including the link of a re-download to the row it replaces), and
 * the new status WAITING_SPACE needs no schema change (the status is stored as text). Existing rows keep their meaning: nothing
 * is pinned, nothing is marked as removed, no archive is known to be extracted, and "last opened" is empty (the suggestions then
 * count from the completion date).
 */
val MIGRATION_10_11_SQL: List<String> = listOf(
    "ALTER TABLE downloads ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE downloads ADD COLUMN forceSpace INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE downloads ADD COLUMN removedAt INTEGER",
    "ALTER TABLE downloads ADD COLUMN removedReason TEXT",
    "ALTER TABLE downloads ADD COLUMN lastOpenedAt INTEGER",
    "ALTER TABLE downloads ADD COLUMN extractedAt INTEGER",
    "ALTER TABLE downloads ADD COLUMN redownloadOf INTEGER",
)

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_10_11_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v11 -> v12: writing straight into the final file and renewing expired links. Three nullable columns on downloads: the pending
 * MediaStore entry of an unfinished HTTP / FTP / SFTP download, and the page / item id the file came from. Existing rows keep their
 * meaning: an unfinished download that has a legacy partial file in the app folder simply finishes the old way (copy at the end).
 */
val MIGRATION_11_12_SQL: List<String> = listOf(
    "ALTER TABLE downloads ADD COLUMN pendingUri TEXT",
    "ALTER TABLE downloads ADD COLUMN sourceUrl TEXT",
    "ALTER TABLE downloads ADD COLUMN sourceKey TEXT",
)

val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_11_12_SQL.forEach { db.execSQL(it) }
    }
}

/** v12 -> v13: the EPUB reader: last position of each book and its bookmarks. Two new tables, nothing existing is touched. */
val MIGRATION_12_13_SQL: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS book_state (location TEXT NOT NULL, locator TEXT, progress REAL NOT NULL, title TEXT, updatedAt INTEGER NOT NULL, shelf TEXT NOT NULL, userOverride INTEGER NOT NULL, PRIMARY KEY(location))",
    "CREATE TABLE IF NOT EXISTS book_bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, location TEXT NOT NULL, locator TEXT NOT NULL, label TEXT NOT NULL, progress REAL NOT NULL, createdAt INTEGER NOT NULL)",
)

val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_12_13_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v14: what was played from the network ("play now" / streaming) and how often it was played to the end, with what is needed to keep it
 * (the download it would become): [dlKind] "MEDIA" or "FILE", the package, the file name, the engine options, the headers and the cover.
 */
@Entity(tableName = "stream_plays")
data class StreamPlayEntity(
    @PrimaryKey val url: String,
    val title: String,
    val subtitle: String,
    /** "AUDIO" or "VIDEO". */
    val kind: String,
    val thumbnailUrl: String?,
    val completions: Int,
    val lastPlayedAt: Long,
    /** When the item was kept (downloaded) from here; null = not yet. */
    val keptAt: Long?,
    val dlKind: String,
    val packageName: String,
    val fileName: String,
    val ytdlpOptions: String?,
    val headers: String?,
    val mimeType: String?,
    /** v19: when the title was published (see [DownloadEntity.publishedAt]); the file kept from here carries it. */
    val publishedAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val publishedPrecision: Int = 0,
    /** v20: when the first play counted in [completions] ended; the second only counts within a week of it. Null = none counted yet. */
    val firstCompletionAt: Long? = null,
)

object StreamPlaySql {
    /** Records (or refreshes the template of) an item being streamed; the count and the kept stamp of an existing row stay. */
    const val UPSERT = "INSERT INTO stream_plays (url, title, subtitle, kind, thumbnailUrl, completions, lastPlayedAt, keptAt, dlKind, packageName, fileName, ytdlpOptions, headers, mimeType) " +
        "VALUES (:url, :title, :subtitle, :kind, :thumbnailUrl, 0, :now, NULL, :dlKind, :packageName, :fileName, :ytdlpOptions, :headers, :mimeType) " +
        "ON CONFLICT(url) DO UPDATE SET title = excluded.title, subtitle = excluded.subtitle, kind = excluded.kind, thumbnailUrl = excluded.thumbnailUrl, lastPlayedAt = excluded.lastPlayedAt, " +
        "dlKind = excluded.dlKind, packageName = excluded.packageName, fileName = excluded.fileName, ytdlpOptions = excluded.ytdlpOptions, headers = excluded.headers, mimeType = excluded.mimeType"
    /** The publication date of an item being streamed (written after [UPSERT], which leaves it alone). */
    const val SET_PUBLISHED = "UPDATE stream_plays SET publishedAt = :at, publishedPrecision = :precision WHERE url = :url"
    const val RECORD_COMPLETION = "UPDATE stream_plays SET completions = :count, firstCompletionAt = :firstAt, lastPlayedAt = :now WHERE url = :url"
    const val MARK_KEPT = "UPDATE stream_plays SET keptAt = :now WHERE url = :url"
    const val GET = "SELECT * FROM stream_plays WHERE url = :url"
    /** Old rows that were never kept go; a kept row stays (it tells the item is on the phone). */
    const val PURGE = "DELETE FROM stream_plays WHERE keptAt IS NULL AND lastPlayedAt < :cutoff AND 'stream:' || url NOT IN (SELECT location FROM playlist_streams)"
}

@Dao
interface StreamPlayDao {
    @Query(StreamPlaySql.UPSERT)
    suspend fun upsert(url: String, title: String, subtitle: String, kind: String, thumbnailUrl: String?, now: Long, dlKind: String, packageName: String, fileName: String, ytdlpOptions: String?, headers: String?, mimeType: String?)

    @Query(StreamPlaySql.SET_PUBLISHED)
    suspend fun setPublished(url: String, at: Long, precision: Int)

    @Query(StreamPlaySql.RECORD_COMPLETION)
    suspend fun recordCompletion(url: String, count: Int, firstAt: Long, now: Long)

    @Query(StreamPlaySql.MARK_KEPT)
    suspend fun markKept(url: String, now: Long)

    @Query(StreamPlaySql.GET)
    suspend fun get(url: String): StreamPlayEntity?

    @Query(StreamPlaySql.PURGE)
    suspend fun purge(cutoff: Long): Int
}

/** v13 -> v14: the stream plays table. Nothing existing is touched. */
val MIGRATION_13_14_SQL: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS stream_plays (url TEXT NOT NULL, title TEXT NOT NULL, subtitle TEXT NOT NULL, kind TEXT NOT NULL, thumbnailUrl TEXT, completions INTEGER NOT NULL, lastPlayedAt INTEGER NOT NULL, keptAt INTEGER, dlKind TEXT NOT NULL, packageName TEXT NOT NULL, fileName TEXT NOT NULL, ytdlpOptions TEXT, headers TEXT, mimeType TEXT, PRIMARY KEY(url))",
)

val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_13_14_SQL.forEach { db.execSQL(it) }
    }
}

/** v14 -> v15: streaming playlists (the playlist's source and cover, and the title / artist / cover of its streamed entries). Nothing existing is touched. */
val MIGRATION_14_15_SQL: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS streaming_playlists (playlistId INTEGER NOT NULL, sourceUrl TEXT NOT NULL, service TEXT, coverUrl TEXT, PRIMARY KEY(playlistId))",
    "CREATE TABLE IF NOT EXISTS playlist_streams (playlistId INTEGER NOT NULL, location TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, coverUrl TEXT, durationMs INTEGER NOT NULL, PRIMARY KEY(playlistId, location))",
)

val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_14_15_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v15 -> v16: an index on downloads.redownloadOf. The list of downloads (DownloadSql.OBSERVE_VISIBLE) asks, for every row, whether another row
 * is its re-download: without the index that is a scan of the table per row, i.e. quadratic work each time a progress write refreshes the list.
 * The name is the one Room gives the index declared on the entity.
 */
val MIGRATION_15_16_SQL: List<String> = listOf(
    "CREATE INDEX IF NOT EXISTS index_downloads_redownloadOf ON downloads (redownloadOf)",
)

val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_15_16_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v16 -> v17: a favourite can be a reference to a streamed title (location "stream:<address>"): the columns that let the list show it.
 * Existing rows are files and keep working untouched.
 */
val MIGRATION_16_17_SQL: List<String> = listOf(
    "ALTER TABLE favorites ADD COLUMN title TEXT",
    "ALTER TABLE favorites ADD COLUMN subtitle TEXT",
    "ALTER TABLE favorites ADD COLUMN thumbnailUrl TEXT",
    "ALTER TABLE favorites ADD COLUMN kind TEXT",
    "ALTER TABLE favorites ADD COLUMN durationMs INTEGER NOT NULL DEFAULT 0",
)

val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_16_17_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v18: the audiobooks. [AudiobookStateEntity] remembers each book that was started (what it is, and where it was left: the chapter, 0-based, and
 * the position in it); [AudioBookmarkEntity] is a bookmark of a book (a place, with an optional note). Both are keyed by the book's item, or by its
 * folder when only the disk knows the book. Nothing existing is touched.
 */
@Entity(tableName = "audiobook_state")
data class AudiobookStateEntity(
    @PrimaryKey val bookId: String,
    val title: String,
    val author: String?,
    val narrator: String?,
    val coverUrl: String?,
    val language: String?,
    @ColumnInfo(defaultValue = "0") val chapterCount: Int = 0,
    @ColumnInfo(defaultValue = "0") val totalMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val chapterIndex: Int = 0,
    @ColumnInfo(defaultValue = "0") val positionMs: Long = 0,
    /** Where the person is in the whole book (the length of the chapters before + the position in this one): the "2 h 10 left" of the lists. */
    @ColumnInfo(defaultValue = "0") val doneMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = 0,
)

@Entity(tableName = "audio_bookmarks", indices = [Index("bookId")])
data class AudioBookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: String,
    val chapterIndex: Int,
    val positionMs: Long,
    val createdAt: Long,
    val note: String? = null,
)

object AudiobookSql {
    const val BEGIN = "INSERT INTO audiobook_state (bookId, title, author, narrator, coverUrl, language, chapterCount, totalMs, chapterIndex, positionMs, doneMs, updatedAt) " +
        "VALUES (:bookId, :title, :author, :narrator, :coverUrl, :language, :chapterCount, :totalMs, 0, 0, 0, :now) " +
        "ON CONFLICT(bookId) DO UPDATE SET title = :title, author = :author, narrator = :narrator, coverUrl = :coverUrl, language = :language, " +
        "chapterCount = :chapterCount, totalMs = :totalMs, updatedAt = :now"
    const val SAVE_POSITION = "UPDATE audiobook_state SET chapterIndex = :chapterIndex, positionMs = :positionMs, doneMs = :doneMs, updatedAt = :now WHERE bookId = :bookId"
    const val STATE_OF = "SELECT * FROM audiobook_state WHERE bookId = :bookId"
    const val OBSERVE_STATES = "SELECT * FROM audiobook_state ORDER BY updatedAt DESC"
    const val DELETE_STATE = "DELETE FROM audiobook_state WHERE bookId = :bookId"
    const val ADD_BOOKMARK = "INSERT INTO audio_bookmarks (bookId, chapterIndex, positionMs, createdAt, note) VALUES (:bookId, :chapterIndex, :positionMs, :createdAt, :note)"
    const val OBSERVE_BOOKMARKS = "SELECT * FROM audio_bookmarks WHERE bookId = :bookId ORDER BY chapterIndex, positionMs, id"
    const val DELETE_BOOKMARK = "DELETE FROM audio_bookmarks WHERE id = :id"
    const val DELETE_BOOKMARKS = "DELETE FROM audio_bookmarks WHERE bookId = :bookId"
    const val SET_NOTE = "UPDATE audio_bookmarks SET note = :note WHERE id = :id"
}

@Dao
abstract class AudiobookDao {
    @Query(AudiobookSql.BEGIN)
    abstract suspend fun begin(bookId: String, title: String, author: String?, narrator: String?, coverUrl: String?, language: String?, chapterCount: Int, totalMs: Long, now: Long)

    @Query(AudiobookSql.SAVE_POSITION)
    abstract suspend fun savePosition(bookId: String, chapterIndex: Int, positionMs: Long, doneMs: Long, now: Long)

    @Query(AudiobookSql.STATE_OF)
    abstract suspend fun stateOf(bookId: String): AudiobookStateEntity?

    @Query(AudiobookSql.OBSERVE_STATES)
    abstract fun observeStates(): Flow<List<AudiobookStateEntity>>

    @Query(AudiobookSql.DELETE_STATE)
    abstract suspend fun deleteState(bookId: String)

    @Query(AudiobookSql.ADD_BOOKMARK)
    abstract suspend fun addBookmark(bookId: String, chapterIndex: Int, positionMs: Long, createdAt: Long, note: String?)

    @Query(AudiobookSql.OBSERVE_BOOKMARKS)
    abstract fun observeBookmarks(bookId: String): Flow<List<AudioBookmarkEntity>>

    @Query(AudiobookSql.DELETE_BOOKMARK)
    abstract suspend fun deleteBookmark(id: Long)

    @Query(AudiobookSql.DELETE_BOOKMARKS)
    abstract suspend fun deleteBookmarks(bookId: String)

    @Query(AudiobookSql.SET_NOTE)
    abstract suspend fun setNote(id: Long, note: String?)

    /** A book that is forgotten (its files were deleted): its place and its bookmarks go together. */
    @androidx.room.Transaction
    open suspend fun forget(bookId: String) { deleteState(bookId); deleteBookmarks(bookId) }
}

/** v17 -> v18: the audiobooks' resume place and bookmarks. Nothing existing is touched. */
val MIGRATION_17_18_SQL: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS audiobook_state (bookId TEXT NOT NULL, title TEXT NOT NULL, author TEXT, narrator TEXT, coverUrl TEXT, language TEXT, chapterCount INTEGER NOT NULL DEFAULT 0, totalMs INTEGER NOT NULL DEFAULT 0, chapterIndex INTEGER NOT NULL DEFAULT 0, positionMs INTEGER NOT NULL DEFAULT 0, doneMs INTEGER NOT NULL DEFAULT 0, updatedAt INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(bookId))",
    "CREATE TABLE IF NOT EXISTS audio_bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, bookId TEXT NOT NULL, chapterIndex INTEGER NOT NULL, positionMs INTEGER NOT NULL, createdAt INTEGER NOT NULL, note TEXT)",
    "CREATE INDEX IF NOT EXISTS index_audio_bookmarks_bookId ON audio_bookmarks (bookId)",
)

val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_17_18_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v18 -> v19: publication dates. Two nullable / defaulted columns on downloads (the date the engine gave, with its precision), the same two on the streamed titles (kept as they are played) and the cache table of the
 * dates read from the files. Nothing existing is touched: every older row keeps "unknown" (0) and is dated by the background pass, else by when it was added.
 */
val MIGRATION_18_19_SQL: List<String> = listOf(
    "ALTER TABLE downloads ADD COLUMN publishedAt INTEGER",
    "ALTER TABLE downloads ADD COLUMN publishedPrecision INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE stream_plays ADD COLUMN publishedAt INTEGER",
    "ALTER TABLE stream_plays ADD COLUMN publishedPrecision INTEGER NOT NULL DEFAULT 0",
    "CREATE TABLE IF NOT EXISTS media_dates (location TEXT NOT NULL, stamp TEXT NOT NULL, publishedAt INTEGER NOT NULL, precision INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(location))",
)

val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_18_19_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v19 -> v20: the date of the first counted complete play of a streamed title ("keep what I replay" needs the second one within a week).
 * One nullable column; older rows keep their count but no date, so their count starts again at the next complete play.
 */
val MIGRATION_19_20_SQL: List<String> = listOf(
    "ALTER TABLE stream_plays ADD COLUMN firstCompletionAt INTEGER",
)

val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_19_20_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v20 -> v21: the liked pages of the Explorer (playlists, albums, artists, podcast shows). One new table; nothing existing is touched. The favourites
 * of titles and radios stay in their own table.
 */
val MIGRATION_20_21_SQL: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS liked_pages (refKey TEXT NOT NULL, kind TEXT NOT NULL, source TEXT NOT NULL, address TEXT NOT NULL, title TEXT NOT NULL, subtitle TEXT, coverUrl TEXT, itemCount INTEGER NOT NULL DEFAULT 0, feedUrl TEXT, addedAt INTEGER NOT NULL, PRIMARY KEY(refKey))",
)

val MIGRATION_20_21 = object : Migration(20, 21) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_20_21_SQL.forEach { db.execSQL(it) }
    }
}

/** Every migration, oldest first: the one list the app registers with Room (see GrappinApp) and the on-device migration test replays. */
val ALL_MIGRATIONS: Array<Migration> = arrayOf(
    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21,
)

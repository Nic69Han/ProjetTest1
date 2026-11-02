package com.linkgrabber.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

enum class DownloadStatus { QUEUED, DOWNLOADING, FINISHING, PAUSED, COMPLETED, FAILED, CANCELED }

@Entity(tableName = "downloads")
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
)

class Converters {
    @TypeConverter fun fromStatus(s: DownloadStatus): String = s.name
    @TypeConverter fun toStatus(s: String): DownloadStatus = DownloadStatus.valueOf(s)
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY id ASC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun get(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads")
    suspend fun getAll(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE status = :status ORDER BY id ASC")
    suspend fun byStatus(status: DownloadStatus): List<DownloadEntity>

    @Insert
    suspend fun insertAll(items: List<DownloadEntity>): List<Long>

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM downloads WHERE status = 'COMPLETED'")
    suspend fun deleteCompleted()

    @Query("UPDATE downloads SET status = :status, error = :error WHERE id = :id")
    suspend fun setStatus(id: Long, status: DownloadStatus, error: String?)

    @Query("UPDATE downloads SET downloadedBytes = :bytes, chunkProgress = :chunks WHERE id = :id")
    suspend fun setProgress(id: Long, bytes: Long, chunks: String)

    @Query("UPDATE downloads SET chunkCount = :count WHERE id = :id")
    suspend fun setChunkCount(id: Long, count: Int)

    @Query("UPDATE downloads SET totalBytes = :total WHERE id = :id")
    suspend fun setTotal(id: Long, total: Long)

    /** Called when the server turned out not to honour Range requests. */
    @Query("UPDATE downloads SET acceptRanges = 0, downloadedBytes = 0, chunkProgress = '', chunkCount = 0 WHERE id = :id")
    suspend fun disableRanges(id: Long)

    @Query("UPDATE downloads SET downloadedBytes = 0, chunkProgress = '', chunkCount = 0 WHERE id = :id")
    suspend fun resetProgress(id: Long)

    @Query("UPDATE downloads SET status = 'COMPLETED', error = :note, downloadedBytes = :size, totalBytes = :size, savedUri = :uri WHERE id = :id")
    suspend fun markCompleted(id: Long, size: Long, uri: String, note: String?)

    @Query("UPDATE downloads SET status = :to, error = NULL WHERE status IN (:from)")
    suspend fun moveStatuses(from: List<DownloadStatus>, to: DownloadStatus)
}

@Database(entities = [DownloadEntity::class], version = 2, exportSchema = false)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
}

/** v1 -> v2: per-download extra request headers (nullable, existing rows keep working untouched). */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE downloads ADD COLUMN headers TEXT")
    }
}

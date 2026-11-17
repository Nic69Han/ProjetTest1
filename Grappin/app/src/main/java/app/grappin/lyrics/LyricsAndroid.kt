package app.grappin.lyrics

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import app.grappin.data.SettingsRepository
import app.grappin.engine.FileStore
import app.grappin.engine.FileMatch
import app.grappin.player.MediaTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile

/** Title, artist, album and duration of an audio file, as its own tags say. */
data class AudioInfo(val title: String?, val artist: String?, val album: String?, val durationMs: Long)

object AudioInfoReader {
    fun read(ctx: Context, location: String): AudioInfo {
        val r = try { MediaMetadataRetriever() } catch (e: Exception) { return AudioInfo(null, null, null, 0) }
        return try {
            if (location.startsWith("content://")) r.setDataSource(ctx, Uri.parse(location)) else r.setDataSource(location.removePrefix("file://"))
            AudioInfo(
                title = MediaTags.clean(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)),
                artist = MediaTags.clean(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)),
                album = MediaTags.clean(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)),
                durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
            )
        } catch (e: Exception) {
            AudioInfo(null, null, null, 0)
        } finally {
            try { r.release() } catch (e: Exception) { /* already read */ }
        }
    }
}

/** The lyrics that are inside the file or in a .lrc next to it (same folder, same name). Blocking reads, run on the IO dispatcher. */
class AndroidLocalLyrics(private val ctx: Context) : LocalLyricsSource {
    override suspend fun read(req: LyricsRequest): Lyrics? = withContext(Dispatchers.IO) {
        if (req.location.isBlank()) return@withContext null
        val fromFile = sibling(req.location)?.let { LrcParser.lyricsOf(it, LyricsSource.FILE) }
        // A time-stamped .lrc is the best there is: no need to open the audio file.
        if (fromFile?.isSynced == true) return@withContext fromFile
        val embedded = embedded(req.location)?.let { LrcParser.lyricsOf(it, LyricsSource.EMBEDDED) }
        LyricsChoice.better(fromFile, embedded)
    }

    private fun embedded(location: String): String? = try {
        if (location.startsWith("content://")) {
            ctx.contentResolver.openFileDescriptor(Uri.parse(location), "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { EmbeddedLyrics.read(ChannelSource(it.channel)) }
            }
        } else {
            RandomAccessFile(File(location.removePrefix("file://")), "r").use { EmbeddedLyrics.read(ChannelSource(it.channel)) }
        }
    } catch (e: Exception) { null }

    /** The text of the .lrc next to the file, or null. */
    private fun sibling(location: String): String? = try {
        if (location.startsWith("content://")) siblingOfContent(Uri.parse(location)) else siblingOfFile(File(location.removePrefix("file://")))
    } catch (e: Exception) { null }

    private fun siblingOfFile(media: File): String? {
        val dir = media.parentFile ?: return null
        val names = dir.list() ?: return null
        val name = names.filter { LrcNames.isSidecarOf(media.name, it) }.minByOrNull { it.length } ?: return null
        val f = File(dir, name)
        return if (f.length() in 1..MAX_LRC) f.readText() else null
    }

    private fun siblingOfContent(uri: Uri): String? {
        val resolver = ctx.contentResolver
        var name: String? = null
        var path: String? = null
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
            if (c.moveToFirst()) { name = c.getString(0); path = c.getString(1) }
        }
        val media = name ?: return null
        val folder = path ?: return null
        val stem = media.substringBeforeLast('.', media)
        val sel = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        val files = MediaStore.Files.getContentUri("external")
        resolver.query(files, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE), sel, arrayOf(folder, FileMatch.likeLiteral(stem) + "%.lrc"), null)?.use { c ->
            var best: Pair<Long, String>? = null
            while (c.moveToNext()) {
                val n = c.getString(1) ?: continue
                if (c.getLong(2) !in 1..MAX_LRC || !LrcNames.isSidecarOf(media, n)) continue
                if (best == null || n.length < best.second.length) best = c.getLong(0) to n
            }
            val id = best?.first ?: return null
            return resolver.openInputStream(android.content.ContentUris.withAppendedId(files, id))?.use { readAtMost(it, MAX_LRC.toInt()) }
        }
        return null
    }

    private fun readAtMost(input: java.io.InputStream, max: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private companion object { const val MAX_LRC = 1L shl 20 }
}

/**
 * What the screens and the download engine use: builds the request for a track (adding the album and duration its file tells), looks the
 * lyrics up, and writes the .lrc next to a downloaded track.
 */
class LyricsService(private val ctx: Context, private val repo: LyricsRepository) {
    /**
     * Lyrics of the track playing now. [durationMs] is the player's. A file is looked up under its own tags: the line under its title
     * ([artist] here) falls back to its folder or package name, which is no artist and is never sent; a file without an artist tag gets
     * only what travels with it. A streamed track is looked up under what its source says (never its file: it has none).
     */
    suspend fun load(location: String, title: String, artist: String, isStream: Boolean, durationMs: Long): LyricsResult {
        val info = if (isStream || location.isBlank()) null else withContext(Dispatchers.IO) { AudioInfoReader.read(ctx, location) }
        val req = if (info == null) LyricsRequest(location, title, artist, null, durationMs, isStream)
        else LyricsRequest(location, info.title ?: title, info.artist.orEmpty(), info.album, durationMs.takeIf { it > 0 } ?: info.durationMs, isStream = false)
        // Matching and parsing are computation: off the main thread like the reads.
        return withContext(Dispatchers.Default) { repo.load(req) }
    }

    /**
     * Fetches the lyrics of a track just downloaded and writes them next to it as "<name>.lrc" (the audio file itself is not touched: no
     * tag writer re-encodes or rewrites it). Does nothing when there are none, when the file has no artist, or when a .lrc is already there.
     * [relDir] is the folder under Download/Grappin. Returns true when a file was written.
     */
    suspend fun writeSidecar(files: FileStore, relDir: String, mediaName: String, location: String, titleHint: String?, artistHint: String?, albumHint: String?): Boolean {
        val name = LrcNames.sidecarName(mediaName)
        if (withContext(Dispatchers.IO) { files.find(relDir, name) } != null) return false
        val info = withContext(Dispatchers.IO) { AudioInfoReader.read(ctx, location) }
        val artist = artistHint ?: info.artist ?: return false
        val title = titleHint ?: info.title ?: mediaName.substringBeforeLast('.', mediaName)
        val found = repo.online(LyricsRequest(location, title, artist, albumHint ?: info.album, info.durationMs, isStream = true))
        val text = ((found as? LyricsResult.Found)?.lyrics)?.let(LyricsSidecar::textOf) ?: return false
        return withContext(Dispatchers.IO) {
            val out = files.openOutput(relDir, name, files.guessMime(name))
            try {
                out.stream.write(text.toByteArray(Charsets.UTF_8))
                out.finish()
                true
            } catch (e: Exception) {
                out.abort()
                false
            }
        }
    }

    companion object {
        fun create(ctx: Context, plainClient: OkHttpClient): LyricsService = LyricsService(
            ctx,
            LyricsRepository(
                AndroidLocalLyrics(ctx), LyricsCache(File(ctx.filesDir, "lyrics")),
                LrclibClient(plainClient, LrclibClient.userAgent(app.grappin.BuildConfig.VERSION_NAME)),
            ),
        )
    }
}

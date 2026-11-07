package app.grappin.engine

import app.grappin.util.ArchiveFormat
import app.grappin.util.ZipPaths
import com.github.junrar.Archive
import com.github.junrar.exception.RarException
import com.github.junrar.exception.UnsupportedRarV5Exception
import net.lingala.zip4j.exception.ZipException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.utils.MultiReadOnlySeekableByteChannel
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/** Where extracted entries go. Entries arrive with an already sanitised relative path ("dir/sub/name"). */
interface EntrySink {
    fun open(safePath: String): EntryOut
}

interface EntryOut {
    val stream: OutputStream
    fun finish()
    fun abort()
}

sealed interface ExtractResult {
    data class Success(val count: Int) : ExtractResult
    /** The archive is encrypted and no password is known. */
    data object PasswordRequired : ExtractResult
    /** The archive is encrypted and none of the known passwords opened it. */
    data object WrongPassword : ExtractResult
    data object Rar5Unsupported : ExtractResult
    data class Failed(val message: String) : ExtractResult
}

/**
 * ZIP (zip4j, incl. passwords), 7z (Apache Commons Compress + xz) and RAR 1.x-4.x (junrar).
 * Every format goes through [ZipPaths.safeEntryPath], so entries cannot escape the destination ("zip slip").
 * [files] are the volumes in order (a single element for a normal archive).
 */
object ArchiveExtractor {
    private sealed interface Attempt {
        data class Ok(val count: Int) : Attempt
        /** Encrypted content and the password (if any) did not work. */
        data object Locked : Attempt
        data class Err(val message: String) : Attempt
    }

    fun extract(format: ArchiveFormat, files: List<File>, passwords: List<String>, sink: EntrySink): ExtractResult {
        if (files.isEmpty()) return ExtractResult.Failed("no archive file")
        return try {
            when (format) {
                ArchiveFormat.ZIP -> withMergedVolumes(files) { f -> run(passwords) { pw -> zip(f, pw, sink) } }
                ArchiveFormat.SEVEN_Z -> run(passwords) { pw -> sevenZ(files, pw, sink) }
                ArchiveFormat.RAR -> {
                    if (isRar5(files.first())) ExtractResult.Rar5Unsupported
                    else run(passwords) { pw -> rar(files.first(), pw, sink) }
                }
            }
        } catch (e: OutOfMemoryError) {
            ExtractResult.Failed("out of memory")
        } catch (e: Exception) {
            ExtractResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Tries without a password, then with each candidate in order, as long as the archive reports it is locked. */
    private fun run(passwords: List<String>, attempt: (String?) -> Attempt): ExtractResult {
        var res = attempt(null)
        if (res is Attempt.Locked) {
            if (passwords.isEmpty()) return ExtractResult.PasswordRequired
            for (pw in passwords) {
                res = attempt(pw)
                if (res !is Attempt.Locked) break
            }
        }
        return when (res) {
            is Attempt.Ok -> if (res.count == 0) ExtractResult.Failed("no files found in the archive") else ExtractResult.Success(res.count)
            Attempt.Locked -> ExtractResult.WrongPassword
            is Attempt.Err -> if (res.message == "RAR5") ExtractResult.Rar5Unsupported else ExtractResult.Failed(res.message)
        }
    }

    fun isRar5(file: File): Boolean = runCatching {
        file.inputStream().use { i ->
            val h = ByteArray(8)
            val n = i.read(h)
            n >= 8 && h[0] == 0x52.toByte() && h[1] == 0x61.toByte() && h[2] == 0x72.toByte() && h[3] == 0x21.toByte() &&
                h[4] == 0x1A.toByte() && h[5] == 0x07.toByte() && h[6] == 0x01.toByte()
        }
    }.getOrDefault(false)

    // ------------------------------------------------------------------ helpers

    /** Writes one entry; on failure the partial output is discarded. */
    private inline fun writeEntry(sink: EntrySink, name: String, body: (OutputStream) -> Unit): Boolean {
        val safe = ZipPaths.safeEntryPath(name) ?: return false
        val out = sink.open(safe)
        try {
            body(out.stream)
        } catch (e: Throwable) {
            out.abort()
            throw e
        }
        out.finish()
        return true
    }

    // ------------------------------------------------------------------ ZIP

    /** `.zip.001`-style volumes are plain splits of one zip: concatenate them to a temp file first. */
    private fun <T> withMergedVolumes(files: List<File>, block: (File) -> T): T {
        if (files.size == 1) return block(files.first())
        val merged = File.createTempFile("merged", ".zip", files.first().parentFile)
        try {
            merged.outputStream().use { out -> files.forEach { f -> f.inputStream().use { it.copyTo(out, 64 * 1024) } } }
            return block(merged)
        } finally {
            merged.delete()
        }
    }

    private fun zip(file: File, password: String?, sink: EntrySink): Attempt {
        val zf = net.lingala.zip4j.ZipFile(file, password?.toCharArray())
        val headers = try { zf.fileHeaders } catch (e: ZipException) { return Attempt.Err(e.message ?: "invalid ZIP file") }
        val encrypted = headers.any { it.isEncrypted }
        if (encrypted && password == null) return Attempt.Locked
        var count = 0
        for (h in headers) {
            if (h.isDirectory) continue
            try {
                val ok = writeEntry(sink, h.fileName) { out -> zf.getInputStream(h).use { it.copyTo(out, 64 * 1024) } }
                if (ok) count++
            } catch (e: ZipException) {
                if (h.isEncrypted && count == 0 &&
                    (e.type == ZipException.Type.WRONG_PASSWORD || e.type == ZipException.Type.CHECKSUM_MISMATCH)
                ) return Attempt.Locked
                return Attempt.Err(e.message ?: "ZIP error")
            } catch (e: IOException) {
                if (h.isEncrypted && count == 0) return Attempt.Locked
                return Attempt.Err(e.message ?: "I/O error")
            }
        }
        return Attempt.Ok(count)
    }

    // ------------------------------------------------------------------ 7z

    private fun sevenZ(files: List<File>, password: String?, sink: EntrySink): Attempt {
        val channels = files.map { FileChannel.open(it.toPath(), StandardOpenOption.READ) }
        try {
            val builder = SevenZFile.builder()
            if (channels.size == 1) builder.setSeekableByteChannel(channels[0])
            else builder.setSeekableByteChannel(MultiReadOnlySeekableByteChannel(channels))
            if (password != null) builder.setPassword(password.toCharArray())
            val sz: SevenZFile = try {
                builder.get()
            } catch (e: PasswordRequiredException) {
                return Attempt.Locked
            } catch (e: IOException) {
                // An encrypted header with a wrong password fails while it is decoded.
                return if (password != null) Attempt.Locked else Attempt.Err(e.message ?: "invalid 7z file")
            }
            sz.use {
                var count = 0
                var entry: SevenZArchiveEntry? = sz.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && !entry.isAntiItem) {
                        try {
                            val ok = writeEntry(sink, entry.name) { out -> sz.getInputStream(entry).use { it.copyTo(out, 64 * 1024) } }
                            if (ok) count++
                        } catch (e: PasswordRequiredException) {
                            return Attempt.Locked
                        } catch (e: IOException) {
                            return if (password != null && count == 0) Attempt.Locked else Attempt.Err(e.message ?: "I/O error")
                        }
                    }
                    entry = sz.nextEntry
                }
                return Attempt.Ok(count)
            }
        } finally {
            channels.forEach { runCatching { it.close() } }
        }
    }

    // ------------------------------------------------------------------ RAR

    private fun rar(first: File, password: String?, sink: EntrySink): Attempt {
        val archive = try {
            if (password == null) Archive(first) else Archive(first, password)
        } catch (e: UnsupportedRarV5Exception) {
            return Attempt.Err("RAR5")
        } catch (e: RarException) {
            return Attempt.Err(e.message ?: "invalid RAR file")
        }
        archive.use { a ->
            val headers = a.fileHeaders
            val encrypted = headers.any { it.isEncrypted }
            if (encrypted && password == null) return Attempt.Locked
            var count = 0
            for (h in headers) {
                if (h.isDirectory) continue
                try {
                    val ok = writeEntry(sink, h.fileName) { out -> a.extractFile(h, out) }
                    if (ok) count++
                } catch (e: RarException) {
                    if (h.isEncrypted && count == 0) return Attempt.Locked
                    return Attempt.Err(e.message ?: "RAR error")
                } catch (e: IOException) {
                    if (h.isEncrypted && count == 0) return Attempt.Locked
                    return Attempt.Err(e.message ?: "I/O error")
                }
            }
            return Attempt.Ok(count)
        }
    }
}

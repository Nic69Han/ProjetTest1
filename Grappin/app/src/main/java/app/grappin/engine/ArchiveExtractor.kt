package app.grappin.engine

import app.grappin.util.ArchiveFormat
import app.grappin.util.ZipPaths
import com.github.junrar.Archive
import com.github.junrar.exception.RarException
import com.github.junrar.exception.UnsupportedRarV5Exception
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.inputstream.ZipInputStream as Zip4jInputStream
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.utils.MultiReadOnlySeekableByteChannel
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel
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

/**
 * One archive part, read where it is stored: no copy into the app's cache. Channels are independent (each one has its own position)
 * and closed by the caller. Only RAR needs a real file ([toFile]); everything else reads the channel.
 */
interface ArchiveSource {
    val name: String
    fun length(): Long
    fun openChannel(): SeekableByteChannel
    fun openStream(): InputStream = Channels.newInputStream(openChannel())
    /** True when [toFile] returns the stored file itself (nothing is copied, nothing to delete). */
    val isFile: Boolean get() = false
    /** A real file with the content, for the formats whose library cannot read a channel (RAR): a copy in [dir] unless [isFile]. */
    fun toFile(dir: File): File {
        val f = File(dir, name)
        openStream().use { i -> f.outputStream().use { o -> i.copyTo(o, 64 * 1024) } }
        return f
    }
}

class FileSource(val file: File, override val name: String = file.name) : ArchiveSource {
    override fun length(): Long = file.length()
    override fun openChannel(): SeekableByteChannel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
    override val isFile: Boolean get() = true
    override fun toFile(dir: File): File = file
}

/**
 * The free-space rule of an extraction: [fits] is true when [needed] bytes can be written and [margin] stays free. The same check is
 * made for the whole archive (when the uncompressed size is known) and for each entry (when it is not).
 */
class ExtractSpace(private val freeBytes: () -> Long, val margin: Long = MARGIN) {
    fun free(): Long = freeBytes()
    fun fits(needed: Long): Boolean = needed <= 0 || freeBytes() - needed >= margin

    companion object {
        /** Kept free on top of the extracted data. */
        const val MARGIN = 128L * 1024 * 1024
        /** While writing, extraction stops when the free space falls under this (the full margin was checked before the first byte). */
        const val FLOOR = 32L * 1024 * 1024
        /** What an entry may exceed its declared size by before it counts as lying (a zip bomb declares little and inflates a lot). */
        const val SLACK = 1L * 1024 * 1024
    }

    /** True while writing may go on: the free space is above the floor. */
    fun stillFits(): Boolean = freeBytes() >= minOf(FLOOR, margin)
}

sealed interface ExtractResult {
    data class Success(val count: Int) : ExtractResult
    /** The archive is encrypted and no password is known. */
    data object PasswordRequired : ExtractResult
    /** The archive is encrypted and none of the known passwords opened it. */
    data object WrongPassword : ExtractResult
    data object Rar5Unsupported : ExtractResult
    /** Refused: [needed] bytes (plus the safety margin) do not fit in the [free] bytes left. Nothing (or only what was written before the check) is on the phone. */
    data class NoSpace(val needed: Long, val free: Long) : ExtractResult
    data class Failed(val message: String) : ExtractResult
    /** An entry produced more bytes than its header declared (or the archive more than its total): stopped, what was written is removed. */
    data object Oversized : ExtractResult
}

/** Thrown from inside an entry's output stream to stop an extraction; [result] is what the caller gets. Not an IOException on purpose. */
internal class ExtractAbort(val result: ExtractResult) : RuntimeException(null, null, false, false)

/**
 * Counts the bytes really written (not the sizes the headers claim): an entry may not exceed its declared size by more than
 * [ExtractSpace.SLACK], all entries together may not exceed the declared total, and the free space is looked at every few MB.
 * A negative declared size means unknown: only the free-space rule applies then.
 */
internal class WriteGuard(private val space: ExtractSpace?, private val declaredTotal: Long, private val checkEvery: Long = 8L * 1024 * 1024) {
    private var total = 0L
    private var sinceCheck = 0L

    fun wrap(out: OutputStream, declaredEntry: Long): OutputStream = object : OutputStream() {
        private var entry = 0L
        private fun add(n: Int) {
            entry += n; total += n; sinceCheck += n
            if (declaredEntry >= 0 && entry > declaredEntry + ExtractSpace.SLACK) throw ExtractAbort(ExtractResult.Oversized)
            if (declaredTotal >= 0 && total > declaredTotal + ExtractSpace.SLACK) throw ExtractAbort(ExtractResult.Oversized)
            if (space != null && sinceCheck >= checkEvery) {
                sinceCheck = 0
                if (!space.stillFits()) throw ExtractAbort(ExtractResult.NoSpace(entry, space.free()))
            }
        }
        override fun write(b: Int) { add(1); out.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { add(len); out.write(b, off, len) }
        override fun flush() = out.flush()
        override fun close() = out.close()
    }
}

/**
 * ZIP (Commons Compress over the stored file's channel; zip4j streaming for passwords), 7z (Commons Compress + xz) and RAR 1.x-4.x (junrar).
 * Every format goes through [ZipPaths.safeEntryPath], so entries cannot escape the destination ("zip slip").
 * [sources] are the volumes in order (a single element for a normal archive).
 */
object ArchiveExtractor {
    private sealed interface Attempt {
        data class Ok(val count: Int) : Attempt
        /** Encrypted content and the password (if any) did not work. */
        data object Locked : Attempt
        data class NoSpace(val needed: Long, val free: Long) : Attempt
        data class Err(val message: String) : Attempt
    }

    /** Files on disk (tests; locations saved by very old versions). */
    fun extract(format: ArchiveFormat, files: List<File>, passwords: List<String>, sink: EntrySink, space: ExtractSpace? = null): ExtractResult =
        extract(format, files.map { FileSource(it) }, passwords, sink, space)

    /** [workDir] is only used by RAR, which needs real files: the parts are copied there (and deleted again). */
    fun extract(
        format: ArchiveFormat, sources: List<ArchiveSource>, passwords: List<String>, sink: EntrySink,
        space: ExtractSpace? = null, workDir: File? = null,
    ): ExtractResult {
        if (sources.isEmpty()) return ExtractResult.Failed("no archive file")
        return try {
            when (format) {
                ArchiveFormat.ZIP -> run(passwords) { pw -> zip(sources, pw, sink, space) }
                ArchiveFormat.SEVEN_Z -> run(passwords) { pw -> sevenZ(sources, pw, sink, space) }
                ArchiveFormat.RAR -> rarSet(sources, passwords, sink, space, workDir)
            }
        } catch (e: ExtractAbort) {
            e.result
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
            is Attempt.NoSpace -> ExtractResult.NoSpace(res.needed, res.free)
            is Attempt.Err -> if (res.message == "RAR5") ExtractResult.Rar5Unsupported else ExtractResult.Failed(res.message)
        }
    }

    private fun isRar5(source: ArchiveSource): Boolean = runCatching {
        source.openStream().use { i ->
            val h = ByteArray(8)
            var n = 0
            while (n < 8) { val r = i.read(h, n, 8 - n); if (r < 0) break; n += r }
            n >= 8 && h[0] == 0x52.toByte() && h[1] == 0x61.toByte() && h[2] == 0x72.toByte() && h[3] == 0x21.toByte() &&
                h[4] == 0x1A.toByte() && h[5] == 0x07.toByte() && h[6] == 0x01.toByte()
        }
    }.getOrDefault(false)

    fun isRar5(file: File): Boolean = isRar5(FileSource(file))

    // ------------------------------------------------------------------ helpers

    /** Writes one entry; on failure the partial output is discarded. */
    private inline fun writeEntry(sink: EntrySink, name: String, guard: WriteGuard, declared: Long, body: (OutputStream) -> Unit): Boolean {
        val safe = ZipPaths.safeEntryPath(name) ?: return false
        val out = sink.open(safe)
        try {
            body(guard.wrap(out.stream, declared))
        } catch (e: Throwable) {
            out.abort()
            throw e
        }
        out.finish()
        return true
    }

    /** Null when [needed] fits (or nothing is known), else the refusal. */
    private fun spaceFor(space: ExtractSpace?, needed: Long): Attempt.NoSpace? =
        if (space == null || space.fits(needed)) null else Attempt.NoSpace(needed, space.free())

    /** The volumes one after the other as one stream (a plain split `.zip.001` is a zip cut in pieces). */
    private class ConcatStream(private val sources: List<ArchiveSource>) : InputStream() {
        private var index = 0
        private var cur: InputStream? = null
        private fun current(): InputStream? {
            while (cur == null) {
                if (index >= sources.size) return null
                cur = sources[index++].openStream()
            }
            return cur
        }
        override fun read(): Int {
            while (true) {
                val c = current() ?: return -1
                val b = c.read()
                if (b >= 0) return b
                c.close(); cur = null
            }
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (true) {
                val c = current() ?: return -1
                val n = c.read(b, off, len)
                if (n >= 0) return n
                c.close(); cur = null
            }
        }
        override fun close() { cur?.close(); cur = null; index = sources.size }
    }

    /** One channel over all the volumes (they are plain pieces of one file: the offsets of the whole run through them). */
    private fun joined(channels: List<SeekableByteChannel>): SeekableByteChannel =
        if (channels.size == 1) channels[0] else MultiReadOnlySeekableByteChannel(channels)

    // ------------------------------------------------------------------ ZIP

    private fun zip(sources: List<ArchiveSource>, password: String?, sink: EntrySink, space: ExtractSpace?): Attempt {
        val channels = ArrayList<SeekableByteChannel>()
        try {
            // The central directory gives the entries and their sizes without reading the data; a file that has none (damaged, or a
            // self-extractor with a prefix) is read from its local headers instead.
            val zf: ZipFile? = try {
                sources.forEach { channels += it.openChannel() }
                ZipFile.builder().setSeekableByteChannel(joined(channels)).get()
            } catch (e: IOException) { null }
            if (zf == null) return zipEncrypted(sources, password, sink, space, knownTotal = -1)
            zf.use {
                val entries = zf.entries.toList().filter { !it.isDirectory }
                val encrypted = entries.any { it.generalPurposeBit.usesEncryption() }
                val total = if (entries.all { it.size >= 0 }) entries.sumOf { it.size } else -1L
                if (encrypted) {
                    if (password == null) return Attempt.Locked
                    return zipEncrypted(sources, password, sink, space, total)
                }
                spaceFor(space, total)?.let { return it }
                val guard = WriteGuard(space, total)
                var count = 0
                for (e in entries) {
                    if (!zf.canReadEntryData(e)) return Attempt.Err("unsupported compression in ${e.name}")
                    spaceFor(space, e.size)?.let { return it }
                    try {
                        if (writeEntry(sink, e.name, guard, e.size) { out -> zf.getInputStream(e).use { it.copyTo(out, 64 * 1024) } }) count++
                    } catch (ex: IOException) {
                        return Attempt.Err(ex.message ?: "I/O error")
                    }
                }
                return Attempt.Ok(count)
            }
        } finally {
            channels.forEach { runCatching { it.close() } }
        }
    }

    /** Password-protected zip (AES or the old scheme): zip4j reads it as a stream, so it needs no file either. */
    private fun zipEncrypted(sources: List<ArchiveSource>, password: String?, sink: EntrySink, space: ExtractSpace?, knownTotal: Long): Attempt {
        spaceFor(space, knownTotal)?.let { return it }
        val guard = WriteGuard(space, knownTotal)
        var count = 0
        val zin = Zip4jInputStream(ConcatStream(sources), password?.toCharArray())
        zin.use {
            while (true) {
                val h = try {
                    zin.nextEntry ?: break
                } catch (e: ZipException) {
                    return if (count == 0 && (e.type == ZipException.Type.WRONG_PASSWORD || e.type == ZipException.Type.CHECKSUM_MISMATCH)) Attempt.Locked
                    else Attempt.Err(e.message ?: "ZIP error")
                } catch (e: IOException) {
                    return Attempt.Err(e.message ?: "I/O error")
                }
                if (h.isDirectory) continue
                if (h.isEncrypted && password == null) return Attempt.Locked
                if (knownTotal < 0 && h.uncompressedSize > 0) spaceFor(space, h.uncompressedSize)?.let { return it }
                try {
                    if (writeEntry(sink, h.fileName, guard, h.uncompressedSize.takeIf { it > 0 } ?: -1L) { out -> zin.copyTo(out, 64 * 1024) }) count++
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
        }
        return Attempt.Ok(count)
    }

    // ------------------------------------------------------------------ 7z

    private fun sevenZ(sources: List<ArchiveSource>, password: String?, sink: EntrySink, space: ExtractSpace?): Attempt {
        val channels = ArrayList<SeekableByteChannel>()
        try {
            sources.forEach { channels += it.openChannel() }
            val builder = SevenZFile.builder()
            builder.setSeekableByteChannel(joined(channels))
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
                val files = sz.entries.filter { !it.isDirectory && !it.isAntiItem }
                val total7 = files.sumOf { it.size.coerceAtLeast(0) }
                spaceFor(space, total7)?.let { return it }
                val guard = WriteGuard(space, total7)
                var count = 0
                var entry: SevenZArchiveEntry? = sz.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && !entry.isAntiItem) {
                        try {
                            val ok = writeEntry(sink, entry.name, guard, entry.size) { out -> sz.getInputStream(entry).use { it.copyTo(out, 64 * 1024) } }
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

    /**
     * junrar needs real files (and, for volumes, the whole set side by side), so this is the one format whose parts are still copied:
     * from the stored file into [workDir], deleted again afterwards. The copy is refused when it would not fit.
     */
    private fun rarSet(sources: List<ArchiveSource>, passwords: List<String>, sink: EntrySink, space: ExtractSpace?, workDir: File?): ExtractResult {
        if (isRar5(sources.first())) return ExtractResult.Rar5Unsupported
        val copyBytes = sources.filter { !it.isFile }.sumOf { it.length().coerceAtLeast(0) }
        spaceFor(space, copyBytes)?.let { return ExtractResult.NoSpace(it.needed, it.free) }
        val dir = workDir?.apply { mkdirs() } ?: java.nio.file.Files.createTempDirectory("rar").toFile()
        val temporary = ArrayList<File>()
        try {
            val files = sources.map { s -> s.toFile(dir).also { f -> if (!s.isFile) temporary += f } }
            return run(passwords) { pw -> rar(files.first(), pw, sink, space) }
        } finally {
            temporary.forEach { it.delete() }
            if (workDir == null) dir.delete()
        }
    }

    private fun rar(first: File, password: String?, sink: EntrySink, space: ExtractSpace?): Attempt {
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
            val totalRar = headers.filter { !it.isDirectory }.sumOf { it.fullUnpackSize.coerceAtLeast(0) }
            // An entry of unknown size: no limit on the whole (the per-entry and free-space rules still apply).
            val guard = WriteGuard(space, if (headers.any { !it.isDirectory && it.fullUnpackSize < 0 }) -1L else totalRar)
            spaceFor(space, totalRar)?.let { return it }
            var count = 0
            for (h in headers) {
                if (h.isDirectory) continue
                try {
                    val ok = writeEntry(sink, h.fileName, guard, h.fullUnpackSize) { out -> a.extractFile(h, out) }
                    if (ok) count++
                } catch (e: RarException) {
                    // junrar wraps whatever the output stream throws: a stop asked by the write guard is not a RAR error.
                    (e.cause as? ExtractAbort)?.let { throw it }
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

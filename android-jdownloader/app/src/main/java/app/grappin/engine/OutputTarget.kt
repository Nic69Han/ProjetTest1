package app.grappin.engine

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/*
 * Where the bytes of a transfer land. FileTransfer only knows these two small interfaces, so the whole transfer logic runs on the JVM
 * (file-based implementation below, used by the tests and for downloads started before the app wrote in place) while the app uses
 * the MediaStore implementation (see PendingOutput and FileStore.openTarget).
 */

/** The open destination of one transfer attempt: positional writes (several chunks at once) and reads for verification. */
interface OutputTarget : Closeable {
    /** Positional writes (`write(buf, position)`), safe from several coroutines at the same time. */
    val channel: FileChannel

    fun size(): Long

    /** True when the destination was created just now: nothing of an earlier run is in it, whatever progress the row remembers. */
    val isFresh: Boolean get() = false

    /** Sets the length exactly: cuts, or extends with zeros (pre-sizing a file whose total is known). */
    fun resize(length: Long)

    /** The content from byte 0, read through the same open descriptor (checksum verification before the file is published). */
    fun readAll(): InputStream
}

/** The destination of one download: knows whether the data of an earlier run is still there, so progress saved on the row can be trusted. */
interface TransferOutput {
    /** True when the data written by an earlier run is still there. */
    suspend fun exists(): Boolean

    /** Opens the destination for writing, creating it when it does not exist yet. */
    suspend fun open(): OutputTarget

    /** Throws the data away for a restart from zero. The entry itself may stay (MediaStore: truncated to 0 bytes); a file is deleted. */
    suspend fun discard()
}

/** Reads a channel from byte 0 with positional reads, so it never disturbs a descriptor shared with the writers. */
fun FileChannel.positionalInput(): InputStream = object : InputStream() {
    private var pos = 0L
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        val n = this@positionalInput.read(ByteBuffer.wrap(b, off, len), pos)
        if (n > 0) pos += n
        return n
    }
}

/** A plain file: the tests, and a download whose partial data was written by an earlier version (finished with a copy). */
class FileOutput(private val file: File) : TransferOutput {
    override suspend fun exists(): Boolean = file.exists()
    override suspend fun open(): OutputTarget = FileOutputTarget(file)
    override suspend fun discard() { file.delete() }
}

class FileOutputTarget(file: File) : OutputTarget {
    private val raf = RandomAccessFile(file, "rw")
    override val channel: FileChannel get() = raf.channel
    override fun size(): Long = raf.length()
    override fun resize(length: Long) { raf.setLength(length) }
    override fun readAll(): InputStream = raf.channel.positionalInput()
    override fun close() { raf.close() }
}

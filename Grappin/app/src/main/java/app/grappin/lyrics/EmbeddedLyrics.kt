package app.grappin.lyrics

import java.io.ByteArrayOutputStream
import java.nio.channels.FileChannel
import java.nio.ByteBuffer
import java.nio.charset.Charset

/** Random access to the bytes of a file (only the tag regions are ever read, never a whole song). */
interface ByteSource {
    val size: Long
    /** Up to [len] bytes at [pos] (fewer at the end of the file; empty past it). */
    fun read(pos: Long, len: Int): ByteArray
}

class BytesSource(private val data: ByteArray) : ByteSource {
    override val size: Long get() = data.size.toLong()
    override fun read(pos: Long, len: Int): ByteArray {
        if (pos < 0 || pos >= data.size || len <= 0) return ByteArray(0)
        return data.copyOfRange(pos.toInt(), minOf(data.size.toLong(), pos + len).toInt())
    }
}

class ChannelSource(private val ch: FileChannel) : ByteSource {
    override val size: Long get() = ch.size()
    override fun read(pos: Long, len: Int): ByteArray {
        if (pos < 0 || len <= 0) return ByteArray(0)
        val buf = ByteBuffer.allocate(len)
        var at = pos
        while (buf.hasRemaining()) {
            val n = ch.read(buf, at)
            if (n <= 0) break
            at += n
        }
        return buf.array().copyOf(buf.position())
    }
}

/**
 * Lyrics written inside an audio file: ID3v2 (SYLT, USLT) in MP3, Vorbis comments (LYRICS, UNSYNCEDLYRICS) in FLAC, Ogg Vorbis and
 * Opus, and the "©lyr" atom of MP4 / M4A. The result is text: LRC for time-stamped ones (SYLT is converted), plain otherwise.
 * Only the tag areas are read, and every size read from the file is checked against what is really there.
 */
object EmbeddedLyrics {
    private const val MAX_TEXT = 1 shl 20
    private const val MAX_ID3 = 16L shl 20
    private const val MAX_OGG = 12L shl 20
    /** More time-stamped entries than any song has (the LRC parser keeps 5 000 lines). */
    private const val MAX_SYLT_LINES = 10_000

    /** The lyrics text of the file, or null when it has none (or is not a format read here). Never throws. */
    fun read(src: ByteSource): String? = try {
        val head = src.read(0, 12)
        when {
            head.size >= 10 && head.startsWith("ID3") -> Id3.read(src)
            head.size >= 4 && head.startsWith("fLaC") -> Flac.read(src)
            head.size >= 4 && head.startsWith("OggS") -> OggTags.read(src)
            head.size >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> Mp4.read(src)
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_TEXT)
    } catch (e: Exception) {
        null
    }

    private fun ByteArray.startsWith(s: String) = size >= s.length && s.indices.all { this[it] == s[it].code.toByte() }

    // ------------------------------------------------------------------ ID3v2

    internal object Id3 {
        fun read(src: ByteSource): String? {
            val h = src.read(0, 10)
            if (h.size < 10) return null
            val major = h[3].toInt()
            if (major !in 2..4) return null
            val flags = h[5].toInt() and 0xFF
            val size = synchsafe(h, 6)
            if (size <= 0 || size > MAX_ID3 || 10 + size > src.size) return null
            if (major == 2 && flags and 0x40 != 0) return null // ID3v2.2 "compressed": no scheme was ever defined
            val unsyncAll = flags and 0x80 != 0
            // Up to v2.3 the whole tag is unsynchronised (frame sizes count the bytes once undone); in v2.4 it is done frame by frame.
            val body: ByteSource = if (unsyncAll && major < 4) BytesSource(deUnsync(src.read(10, size.toInt()))) else Slice(src, 10, size)
            var pos = 0L
            if (flags and 0x40 != 0 && major >= 3) { // extended header
                val e = body.read(0, 4)
                if (e.size < 4) return null
                pos = if (major == 4) synchsafe(e, 0) else be32(e, 0) + 4
            }
            var unsynced: String? = null
            var sylt: String? = null
            val idLen = if (major == 2) 3 else 4
            val headLen = if (major == 2) 6 else 10
            while (pos + headLen <= body.size) {
                val fh = body.read(pos, headLen)
                if (fh.size < headLen || fh[0].toInt() == 0) break
                val id = String(fh, 0, idLen, Charsets.ISO_8859_1)
                val fsize = when (major) {
                    2 -> ((fh[3].toInt() and 0xFF) shl 16 or ((fh[4].toInt() and 0xFF) shl 8) or (fh[5].toInt() and 0xFF)).toLong()
                    3 -> be32(fh, 4)
                    else -> synchsafe(fh, 4)
                }
                val fflags = if (major == 2) 0 else ((fh[8].toInt() and 0xFF) shl 8) or (fh[9].toInt() and 0xFF)
                val start = pos + headLen
                if (fsize < 0 || start + fsize > body.size) break
                val wanted = id == "USLT" || id == "ULT" || id == "SYLT" || id == "SLT"
                if (wanted && fsize in 1..MAX_TEXT.toLong() * 4) {
                    var data = body.read(start, fsize.toInt())
                    // Compressed / encrypted: v2.4 %0h00kmnp (k = 0x08, m = 0x04), v2.3 %ijk00000 (i = 0x80, j = 0x40).
                    val skipFrame = if (major == 4) fflags and 0x000C != 0 else fflags and 0x00C0 != 0
                    if (!skipFrame) {
                        if (major == 4) {
                            if (fflags and 0x0002 != 0 || unsyncAll) data = deUnsync(data)
                            if (fflags and 0x0040 != 0 && data.isNotEmpty()) data = data.copyOfRange(1, data.size) // grouping byte
                            if (fflags and 0x0001 != 0 && data.size >= 4) data = data.copyOfRange(4, data.size) // data length indicator
                        } else if (major == 3 && fflags and 0x0020 != 0 && data.isNotEmpty()) data = data.copyOfRange(1, data.size) // grouping byte
                        if (id == "USLT" || id == "ULT") { if (unsynced == null) unsynced = usltText(data) }
                        else if (sylt == null) sylt = syltText(data)
                    }
                }
                pos = start + fsize
            }
            return sylt ?: unsynced
        }

        private fun usltText(d: ByteArray): String? {
            if (d.size < 5) return null
            val enc = d[0].toInt()
            val at = skipTerminated(d, 4, enc)
            return decode(d, at, d.size, enc).takeIf { it.isNotBlank() }
        }

        /** SYLT in milliseconds (format 2) as LRC; frames counted in MPEG frames cannot be placed in time and are not read. */
        private fun syltText(d: ByteArray): String? {
            if (d.size < 7) return null
            val enc = d[0].toInt()
            val format = d[4].toInt()
            val type = d[5].toInt()
            if (format != 2 || (type != 1 && type != 0)) return null
            var at = skipTerminated(d, 6, enc)
            val lines = ArrayList<LyricLine>()
            while (at < d.size && lines.size < MAX_SYLT_LINES) {
                val end = terminatorAt(d, at, enc)
                if (end < 0 || end + width(enc) + 4 > d.size) break
                val text = decode(d, at, end, enc).removePrefix("\n").trimEnd('\n', '\r')
                val t = end + width(enc)
                val ms = be32(d, t)
                lines += LyricLine(ms, text)
                at = t + 4
            }
            if (lines.none { it.text.isNotBlank() }) return null
            return LrcParser.toLrc(lines.sortedBy { it.timeMs })
        }

        private fun width(enc: Int) = if (enc == 1 || enc == 2) 2 else 1

        /** Index of the terminator of the string that starts at [from]; -1 when there is none. */
        private fun terminatorAt(d: ByteArray, from: Int, enc: Int): Int {
            if (width(enc) == 1) { for (i in from until d.size) if (d[i].toInt() == 0) return i; return -1 }
            var i = from
            while (i + 1 < d.size) { if (d[i].toInt() == 0 && d[i + 1].toInt() == 0) return i; i += 2 }
            return -1
        }

        private fun skipTerminated(d: ByteArray, from: Int, enc: Int): Int {
            val e = terminatorAt(d, from, enc)
            return if (e < 0) d.size else e + width(enc)
        }

        private fun decode(d: ByteArray, from: Int, to: Int, enc: Int): String {
            if (from >= to) return ""
            val cs: Charset = when (enc) {
                0 -> Charsets.ISO_8859_1
                1 -> {
                    // The byte-order mark decides; without one, big endian.
                    if (to - from >= 2 && d[from] == 0xFF.toByte() && d[from + 1] == 0xFE.toByte()) { return String(d, from + 2, to - from - 2, Charsets.UTF_16LE).trimEnd('\u0000') }
                    if (to - from >= 2 && d[from] == 0xFE.toByte() && d[from + 1] == 0xFF.toByte()) { return String(d, from + 2, to - from - 2, Charsets.UTF_16BE).trimEnd('\u0000') }
                    Charsets.UTF_16BE
                }
                2 -> Charsets.UTF_16BE
                else -> Charsets.UTF_8
            }
            // A closing terminator some taggers add is not text.
            return String(d, from, to - from, cs).removePrefix("﻿").trimEnd('\u0000')
        }

        private fun synchsafe(b: ByteArray, o: Int): Long =
            ((b[o].toLong() and 0x7F) shl 21) or ((b[o + 1].toLong() and 0x7F) shl 14) or ((b[o + 2].toLong() and 0x7F) shl 7) or (b[o + 3].toLong() and 0x7F)

        private fun be32(b: ByteArray, o: Int): Long =
            ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)

        /** Undoes the unsynchronisation: "FF 00" was written for every "FF" that could look like a frame sync. */
        fun deUnsync(d: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(d.size)
            var i = 0
            while (i < d.size) {
                out.write(d[i].toInt())
                if (d[i] == 0xFF.toByte() && i + 1 < d.size && d[i + 1].toInt() == 0) i++
                i++
            }
            return out.toByteArray()
        }

        private class Slice(val src: ByteSource, val offset: Long, override val size: Long) : ByteSource {
            override fun read(pos: Long, len: Int): ByteArray {
                if (pos >= size) return ByteArray(0)
                return src.read(offset + pos, minOf(len.toLong(), size - pos).toInt())
            }
        }
    }

    // ------------------------------------------------------------------ Vorbis comments (FLAC, Ogg Vorbis, Opus)

    /** The lyrics of a list of Vorbis comments: a time-stamped text first, else the first one. */
    internal fun fromVorbisComments(d: ByteArray, start: Int): String? {
        var at = start
        fun le32(): Int? {
            if (at + 4 > d.size) return null
            val v = (d[at].toInt() and 0xFF) or ((d[at + 1].toInt() and 0xFF) shl 8) or ((d[at + 2].toInt() and 0xFF) shl 16) or ((d[at + 3].toInt() and 0xFF) shl 24)
            at += 4
            return v
        }
        val vendor = le32() ?: return null
        if (vendor < 0 || vendor > d.size - at) return null
        at += vendor
        val count = le32() ?: return null
        val found = ArrayList<String>()
        var n = 0
        while (n++ < count && n < 100_000) {
            val len = le32() ?: break
            if (len < 0 || len > d.size - at) break
            val entry = String(d, at, len, Charsets.UTF_8)
            at += len
            val eq = entry.indexOf('=')
            if (eq <= 0) continue
            val key = entry.substring(0, eq).uppercase()
            if (key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "SYNCEDLYRICS" || key == "UNSYNCED LYRICS" || key == "LYRICS-ENG") {
                val v = entry.substring(eq + 1)
                if (v.isNotBlank()) found += v
            }
        }
        return found.firstOrNull { LrcParser.parse(it).isNotEmpty() } ?: found.firstOrNull()
    }

    internal object Flac {
        fun read(src: ByteSource): String? {
            var pos = 4L
            repeat(512) {
                val h = src.read(pos, 4)
                if (h.size < 4) return null
                val last = h[0].toInt() and 0x80 != 0
                val type = h[0].toInt() and 0x7F
                val len = ((h[1].toInt() and 0xFF) shl 16) or ((h[2].toInt() and 0xFF) shl 8) or (h[3].toInt() and 0xFF)
                if (type == 4 && len in 8..(4 shl 20) && pos + 4 + len <= src.size) {
                    val body = src.read(pos + 4, len)
                    fromVorbisComments(body, 0)?.let { return it }
                }
                if (last) return null
                pos += 4L + len
                if (pos >= src.size) return null
            }
            return null
        }
    }

    // ------------------------------------------------------------------ Ogg (Vorbis, Opus)

    internal object OggTags {
        fun read(src: ByteSource): String? {
            var pos = 0L
            var packet = 0
            val cur = ByteArrayOutputStream()
            while (pos + 27 <= src.size && pos < MAX_OGG) {
                val h = src.read(pos, 27)
                if (h.size < 27 || String(h, 0, 4, Charsets.ISO_8859_1) != "OggS") return null
                val nseg = h[26].toInt() and 0xFF
                val table = src.read(pos + 27, nseg)
                if (table.size < nseg) return null
                var payload = 0
                for (b in table) payload += b.toInt() and 0xFF
                val data = src.read(pos + 27 + nseg, payload)
                if (data.size < payload) return null
                var off = 0
                for (b in table) {
                    val l = b.toInt() and 0xFF
                    cur.write(data, off, l)
                    off += l
                    if (l < 255) { // the packet is complete
                        if (packet == 1) return fromPacket(cur.toByteArray())
                        packet++
                        cur.reset()
                    }
                }
                pos += 27L + nseg + payload
            }
            return null
        }

        private fun fromPacket(p: ByteArray): String? = when {
            p.size > 8 && String(p, 0, 8, Charsets.ISO_8859_1) == "OpusTags" -> fromVorbisComments(p, 8)
            p.size > 7 && p[0].toInt() == 3 && String(p, 1, 6, Charsets.ISO_8859_1) == "vorbis" -> fromVorbisComments(p, 7)
            else -> null
        }
    }

    // ------------------------------------------------------------------ MP4 / M4A

    internal object Mp4 {
        fun read(src: ByteSource): String? = scan(src, 0, src.size, 0)

        private fun scan(src: ByteSource, from: Long, to: Long, depth: Int): String? {
            if (depth > 5) return null
            var pos = from
            var guard = 0
            while (pos + 8 <= to && guard++ < 10_000) {
                val h = src.read(pos, 16)
                if (h.size < 8) return null
                var size = ((h[0].toLong() and 0xFF) shl 24) or ((h[1].toLong() and 0xFF) shl 16) or ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)
                val type = String(h, 4, 4, Charsets.ISO_8859_1)
                var header = 8L
                if (size == 1L && h.size >= 16) {
                    size = 0
                    for (i in 8 until 16) size = (size shl 8) or (h[i].toLong() and 0xFF)
                    header = 16
                } else if (size == 0L) size = to - pos
                if (size < header || size > to - pos) return null
                val inner = pos + header
                when (type) {
                    "moov", "udta", "ilst" -> scan(src, inner, pos + size, depth + 1)?.let { return it }
                    "meta" -> scan(src, inner + 4, pos + size, depth + 1)?.let { return it } // a version / flags word first
                    "©lyr" -> return lyr(src, inner, pos + size)
                }
                pos += size
            }
            return null
        }

        private fun lyr(src: ByteSource, from: Long, to: Long): String? {
            var pos = from
            while (pos + 16 <= to) {
                val h = src.read(pos, 16)
                if (h.size < 16) return null
                val size = ((h[0].toLong() and 0xFF) shl 24) or ((h[1].toLong() and 0xFF) shl 16) or ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)
                if (size < 16 || size > to - pos) return null
                if (String(h, 4, 4, Charsets.ISO_8859_1) == "data") {
                    val n = (size - 16).coerceAtMost(MAX_TEXT.toLong() * 4).toInt()
                    return String(src.read(pos + 16, n), Charsets.UTF_8).takeIf { it.isNotBlank() }
                }
                pos += size
            }
            return null
        }
    }
}

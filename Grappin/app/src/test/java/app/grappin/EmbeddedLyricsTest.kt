package app.grappin

import app.grappin.lyrics.BytesSource
import app.grappin.lyrics.EmbeddedLyrics
import app.grappin.lyrics.LrcParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Embedded lyrics read from hand-built tag bytes (no audio data is needed: only the tag areas are looked at). */
class EmbeddedLyricsTest {
    private fun read(b: ByteArray) = EmbeddedLyrics.read(BytesSource(b))

    private fun u32(n: Int) = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
    private fun synchsafe(n: Int) = byteArrayOf(((n shr 21) and 0x7F).toByte(), ((n shr 14) and 0x7F).toByte(), ((n shr 7) and 0x7F).toByte(), (n and 0x7F).toByte())
    private fun le32(n: Int) = byteArrayOf(n.toByte(), (n shr 8).toByte(), (n shr 16).toByte(), (n shr 24).toByte())

    // ------------------------------------------------------------ ID3v2

    private fun frame(id: String, body: ByteArray, v4: Boolean, flags: Int = 0): ByteArray =
        id.toByteArray(Charsets.ISO_8859_1) + (if (v4) synchsafe(body.size) else u32(body.size)) + byteArrayOf((flags shr 8).toByte(), flags.toByte()) + body

    private fun id3(frames: List<ByteArray>, v4: Boolean = true, flags: Int = 0, padding: Int = 0): ByteArray {
        val body = frames.fold(ByteArray(0)) { a, f -> a + f } + ByteArray(padding)
        return "ID3".toByteArray() + byteArrayOf(if (v4) 4 else 3, 0, flags.toByte()) + synchsafe(body.size) + body + ByteArray(64) { 0x55 }
    }

    private fun uslt(text: String, enc: Int = 3, desc: String = ""): ByteArray {
        val cs = when (enc) { 0 -> Charsets.ISO_8859_1; 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; else -> Charsets.UTF_8 }
        val term = if (enc == 1 || enc == 2) byteArrayOf(0, 0) else byteArrayOf(0)
        return byteArrayOf(enc.toByte()) + "eng".toByteArray() + desc.toByteArray(cs).let { if (enc == 1 && desc.isNotEmpty()) it else it } + term + text.toByteArray(cs)
    }

    private fun sylt(lines: List<Pair<String, Int>>, format: Int = 2, type: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(format.toByte(), type.toByte(), 0))
        for ((t, ms) in lines) { out.write(t.toByteArray()); out.write(0); out.write(u32(ms)) }
        return out.toByteArray()
    }

    @Test fun `USLT in UTF-8 of an ID3v2_4 tag`() {
        val f = frame("USLT", uslt("Under the blue light\nI count the waves"), true)
        assertEquals("Under the blue light\nI count the waves", read(id3(listOf(f))))
    }

    @Test fun `USLT in ID3v2_3 with a big cover before it`() {
        val cover = frame("APIC", ByteArray(300_000) { 7 }, false)
        val f = frame("USLT", uslt("Texte accentué é", enc = 0), false)
        assertEquals("Texte accentué é", read(id3(listOf(frame("TIT2", byteArrayOf(0) + "T".toByteArray(), false), cover, f), v4 = false)))
    }

    @Test fun `USLT in UTF-16 with a byte order mark and a description`() {
        val body = byteArrayOf(1) + "eng".toByteArray() + byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 'd'.code.toByte(), 0, 0, 0) +
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "Hé là".toByteArray(Charsets.UTF_16LE)
        assertEquals("Hé là", read(id3(listOf(frame("USLT", body, true)))))
    }

    @Test fun `SYLT becomes LRC and wins over USLT`() {
        val s = frame("SYLT", sylt(listOf("Under the blue light" to 1500, "\nI count the waves" to 4200)), true)
        val u = frame("USLT", uslt("plain version"), true)
        val text = read(id3(listOf(u, s)))!!
        val lines = LrcParser.parse(text)
        assertEquals(listOf(1500L to "Under the blue light", 4200L to "I count the waves"), lines.map { it.timeMs to it.text })
    }

    @Test fun `SYLT counted in MPEG frames is not used`() {
        val s = frame("SYLT", sylt(listOf("a" to 10), format = 1), true)
        assertEquals("plain", read(id3(listOf(s, frame("USLT", uslt("plain"), true)))))
    }

    @Test fun `unsynchronised tags and frames are read`() {
        // 0xFF 0x00 stands for 0xFF: the text holds the character ÿ (0xFF in Latin-1).
        val raw = uslt("aÿb", enc = 0)
        val escaped = ByteArrayOutputStream().also { o -> raw.forEach { b -> o.write(b.toInt()); if (b == 0xFF.toByte()) o.write(0) } }.toByteArray()
        assertEquals("aÿb", read(id3(listOf(frame("USLT", escaped, true, flags = 0x0002)))))
        // v2.4 with the tag's flag: every frame is unsynchronised on its own, and its size counts the bytes as stored.
        assertEquals("aÿb", read(id3(listOf(frame("USLT", escaped, true)), flags = 0x80)))
        // v2.3: the whole tag is unsynchronised, and the frame size is the size once undone.
        val fixed = id3(listOf(frame("USLT", raw, false)), v4 = false, flags = 0x80)
        assertEquals("aÿb", read(unsyncTag(fixed)))
    }

    @Test fun `ID3v2_3 frame flags`() {
        // Tag / file alter preservation and read-only are status bits: the frame is read as it is.
        assertEquals("kept", read(id3(listOf(frame("USLT", uslt("kept"), false, flags = 0xE000)), v4 = false)))
        // A grouping byte comes before the data.
        assertEquals("grouped", read(id3(listOf(frame("USLT", byteArrayOf(7) + uslt("grouped"), false, flags = 0x0020)), v4 = false)))
        // A compressed frame is not read as text.
        val compressed = frame("USLT", u32(100) + ByteArray(20) { 0x78 }, false, flags = 0x0080)
        assertEquals("plain", read(id3(listOf(compressed, frame("USLT", uslt("plain"), false)), v4 = false)))
    }

    @Test fun `ID3v2_2 ULT, and a v2_2 tag marked compressed is skipped`() {
        fun v22(flags: Int): ByteArray {
            val body = uslt("hello")
            val frame = "ULT".toByteArray() + byteArrayOf(0, 0, body.size.toByte()) + body
            return "ID3".toByteArray() + byteArrayOf(2, 0, flags.toByte()) + synchsafe(frame.size) + frame + ByteArray(64) { 0x55 }
        }
        assertEquals("hello", read(v22(0)))
        assertNull(read(v22(0x40)))
    }

    @Test fun `a closing terminator is not part of the text`() {
        assertEquals("words", read(id3(listOf(frame("USLT", uslt("words") + byteArrayOf(0), true)))))
        val utf16 = byteArrayOf(1) + "eng".toByteArray() + byteArrayOf(0, 0, 0xFF.toByte(), 0xFE.toByte()) + "words".toByteArray(Charsets.UTF_16LE) + byteArrayOf(0, 0)
        assertEquals("words", read(id3(listOf(frame("USLT", utf16, true)))))
    }

    private fun unsyncTag(tag: ByteArray): ByteArray {
        val body = tag.copyOfRange(10, tag.size - 64)
        val out = ByteArrayOutputStream()
        body.forEach { b -> out.write(b.toInt()); if (b == 0xFF.toByte()) out.write(0) }
        val e = out.toByteArray()
        return tag.copyOfRange(0, 6) + synchsafe(e.size) + e + ByteArray(64) { 0x55 }
    }

    @Test fun `a tag with no lyrics, padding, or damage gives nothing`() {
        assertNull(read(id3(listOf(frame("TIT2", byteArrayOf(0, 65), true)), padding = 100)))
        assertNull(read(id3(emptyList())))
        val broken = id3(listOf(frame("USLT", uslt("x"), true)))
        assertNull(read(broken.copyOf(20))) // truncated: the tag claims more than the file has
        assertNull(read(byteArrayOf()))
        assertNull(read("not audio at all, just text".toByteArray()))
        // A frame that claims to be larger than the tag stops the walk instead of reading past it.
        val lying = "ID3".toByteArray() + byteArrayOf(4, 0, 0) + synchsafe(20) + "USLT".toByteArray() + synchsafe(9_000_000) + byteArrayOf(0, 0) + ByteArray(40)
        assertNull(read(lying))
    }

    // ------------------------------------------------------------ Vorbis comments

    private fun vorbis(vararg comments: String, vendor: String = "test"): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(le32(vendor.length)); out.write(vendor.toByteArray()); out.write(le32(comments.size))
        for (c in comments) { val b = c.toByteArray(); out.write(le32(b.size)); out.write(b) }
        return out.toByteArray()
    }

    private fun flac(vararg comments: String): ByteArray {
        val streamInfo = ByteArray(34)
        val vc = vorbis(*comments)
        val pic = ByteArray(5000)
        fun block(type: Int, last: Boolean, body: ByteArray) = byteArrayOf((type or (if (last) 0x80 else 0)).toByte(), (body.size shr 16).toByte(), (body.size shr 8).toByte(), body.size.toByte()) + body
        return "fLaC".toByteArray() + block(0, false, streamInfo) + block(6, false, pic) + block(4, true, vc) + ByteArray(100)
    }

    @Test fun `FLAC LYRICS comment`() {
        assertEquals("one\ntwo", read(flac("TITLE=T", "LYRICS=one\ntwo", "ARTIST=A")))
        assertEquals("x", read(flac("unsyncedlyrics=x")))
    }

    @Test fun `a time-stamped comment is preferred to a plain one`() {
        assertEquals("[00:01.00]hello", read(flac("UNSYNCEDLYRICS=hello", "LYRICS=[00:01.00]hello")))
    }

    @Test fun `FLAC without lyrics`() {
        assertNull(read(flac("TITLE=T")))
        assertNull(read("fLaC".toByteArray()))
    }

    private fun oggPage(seq: Int, packet: ByteArray, bos: Boolean = false): ByteArray {
        val segs = ArrayList<Int>()
        var left = packet.size
        while (left >= 255) { segs += 255; left -= 255 }
        segs += left
        return "OggS".toByteArray() + byteArrayOf(0, (if (bos) 2 else 0).toByte()) + ByteArray(8) + ByteArray(4) + le32(seq) + ByteArray(4) +
            byteArrayOf(segs.size.toByte()) + segs.map { it.toByte() }.toByteArray() + packet
    }

    @Test fun `Opus tags`() {
        val tags = "OpusTags".toByteArray() + vorbis("TITLE=T", "LYRICS=sung words", vendor = "libopus")
        val file = oggPage(0, "OpusHead".toByteArray() + ByteArray(11), bos = true) + oggPage(1, tags)
        assertEquals("sung words", read(file))
    }

    @Test fun `Ogg Vorbis comment header spanning several segments`() {
        val long = "l".repeat(1200)
        val tags = byteArrayOf(3) + "vorbis".toByteArray() + vorbis("LYRICS=$long") + byteArrayOf(1)
        val file = oggPage(0, byteArrayOf(1) + "vorbis".toByteArray() + ByteArray(23), bos = true) + oggPage(1, tags)
        assertEquals(long, read(file))
    }

    @Test fun `Ogg without a comment header or truncated`() {
        assertNull(read(oggPage(0, "OpusHead".toByteArray() + ByteArray(11), bos = true)))
        assertNull(read("OggS".toByteArray() + ByteArray(30)))
    }

    // ------------------------------------------------------------ MP4

    private fun atom(type: String, body: ByteArray): ByteArray = u32(8 + body.size) + type.toByteArray(Charsets.ISO_8859_1) + body

    private fun m4a(lyrics: String?, mdatFirst: Boolean = false): ByteArray {
        val data = atom("data", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0) + (lyrics ?: "").toByteArray())
        val lyr = atom("©lyr", data)
        val name = atom("©nam", atom("data", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0) + "T".toByteArray()))
        val ilst = atom("ilst", name + (if (lyrics != null) lyr else ByteArray(0)))
        val meta = atom("meta", byteArrayOf(0, 0, 0, 0) + atom("hdlr", ByteArray(20)) + ilst)
        val moov = atom("moov", atom("mvhd", ByteArray(100)) + atom("udta", meta))
        val ftyp = atom("ftyp", "M4A ".toByteArray() + ByteArray(8))
        val mdat = atom("mdat", ByteArray(5000))
        return if (mdatFirst) ftyp + mdat + moov else ftyp + moov + mdat
    }

    @Test fun `the lyr atom of an M4A`() {
        assertEquals("Lyrics é\nline two", read(m4a("Lyrics é\nline two")))
        assertEquals("tail", read(m4a("tail", mdatFirst = true))) // moov after the audio
    }

    @Test fun `an M4A without lyrics, or with a lying atom`() {
        assertNull(read(m4a(null)))
        val lying = atom("ftyp", "M4A ".toByteArray() + ByteArray(8)) + u32(9_000_000) + "moov".toByteArray() + ByteArray(20)
        assertNull(read(lying))
    }

    @Test fun `the result is bounded`() {
        val huge = "x".repeat(3_000_000)
        val text = read(flac("LYRICS=$huge")) // the block is over the limit: nothing is read
        assertTrue(text == null || text.length <= 1 shl 20)
    }
}

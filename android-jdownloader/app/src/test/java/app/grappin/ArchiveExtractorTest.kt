package app.grappin

import app.grappin.engine.ArchiveExtractor
import app.grappin.engine.EntryOut
import app.grappin.engine.EntrySink
import app.grappin.engine.ExtractResult
import app.grappin.util.ArchiveFormat
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.file.Files

class ArchiveExtractorTest {
    private lateinit var dir: File
    private lateinit var out: File

    @Before fun setUp() {
        dir = Files.createTempDirectory("arch-test").toFile()
        out = File(dir, "out").apply { mkdirs() }
    }

    @After fun tearDown() { dir.deleteRecursively() }

    /** Sink that records finished entries in memory (and what was aborted). */
    private class MemSink : EntrySink {
        val files = LinkedHashMap<String, ByteArray>()
        val aborted = ArrayList<String>()
        override fun open(safePath: String): EntryOut {
            val buf = ByteArrayOutputStream()
            return object : EntryOut {
                override val stream: OutputStream = buf
                override fun finish() { files[safePath] = buf.toByteArray() }
                override fun abort() { aborted += safePath }
            }
        }
    }

    private fun make7z(file: File, entries: List<Pair<String, ByteArray>>) {
        SevenZOutputFile(file).use { sz ->
            for ((name, data) in entries) {
                val e = SevenZArchiveEntry().apply { this.name = name; size = data.size.toLong(); isDirectory = false }
                sz.putArchiveEntry(e)
                sz.write(data)
                sz.closeArchiveEntry()
            }
        }
    }

    @Test fun extracts7zFixture() {
        val f = File(dir, "fixture.7z")
        val big = ByteArray(5000) { (it % 251).toByte() }
        make7z(f, listOf("hello.txt" to "hello 7z".toByteArray(), "sub/dir/data.bin" to big))
        val sink = MemSink()
        val r = ArchiveExtractor.extract(ArchiveFormat.SEVEN_Z, listOf(f), emptyList(), sink)
        assertEquals(ExtractResult.Success(2), r)
        assertEquals("hello 7z", String(sink.files.getValue("hello.txt")))
        assertArrayEquals(big, sink.files.getValue("sub/dir/data.bin"))
    }

    @Test fun extractsMultiVolume7zFromTheFirstPart() {
        val whole = File(dir, "whole.7z")
        val payload = ByteArray(20000) { ((it * 7) % 256).toByte() }
        make7z(whole, listOf("big.bin" to payload))
        val bytes = whole.readBytes()
        val cut = bytes.size / 2
        val p1 = File(dir, "split.7z.001").apply { writeBytes(bytes.copyOfRange(0, cut)) }
        val p2 = File(dir, "split.7z.002").apply { writeBytes(bytes.copyOfRange(cut, bytes.size)) }
        val sink = MemSink()
        val r = ArchiveExtractor.extract(ArchiveFormat.SEVEN_Z, listOf(p1, p2), emptyList(), sink)
        assertEquals(ExtractResult.Success(1), r)
        assertArrayEquals(payload, sink.files.getValue("big.bin"))
    }

    @Test fun sevenZipSlipEntriesAreSkipped() {
        val f = File(dir, "evil.7z")
        make7z(f, listOf("../evil.txt" to "x".toByteArray(), "ok/a.txt" to "a".toByteArray(), "/abs/b.txt" to "b".toByteArray(), "c:/win.txt" to "w".toByteArray()))
        val sink = MemSink()
        val r = ArchiveExtractor.extract(ArchiveFormat.SEVEN_Z, listOf(f), emptyList(), sink)
        assertEquals(ExtractResult.Success(2), r)
        assertEquals(setOf("ok/a.txt", "abs/b.txt"), sink.files.keys)
        assertTrue(sink.files.keys.none { it.contains("..") || it.contains(":") || it.startsWith("/") })
    }

    @Test fun extractsPlainAndEncryptedZip() {
        val src = File(dir, "doc.txt").apply { writeText("secret contents") }
        val plain = File(dir, "plain.zip")
        net.lingala.zip4j.ZipFile(plain).addFile(src)
        val s1 = MemSink()
        assertEquals(ExtractResult.Success(1), ArchiveExtractor.extract(ArchiveFormat.ZIP, listOf(plain), emptyList(), s1))
        assertEquals("secret contents", String(s1.files.getValue("doc.txt")))

        val enc = File(dir, "enc.zip")
        val params = ZipParameters().apply { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 }
        net.lingala.zip4j.ZipFile(enc, "s3cret".toCharArray()).addFile(src, params)

        // no password known
        assertEquals(ExtractResult.PasswordRequired, ArchiveExtractor.extract(ArchiveFormat.ZIP, listOf(enc), emptyList(), MemSink()))
        // only wrong passwords
        val bad = MemSink()
        assertEquals(ExtractResult.WrongPassword, ArchiveExtractor.extract(ArchiveFormat.ZIP, listOf(enc), listOf("nope", "still-no"), bad))
        assertTrue(bad.files.isEmpty())
        // the right one is found after wrong ones, in order
        val good = MemSink()
        assertEquals(ExtractResult.Success(1), ArchiveExtractor.extract(ArchiveFormat.ZIP, listOf(enc), listOf("nope", "s3cret"), good))
        assertEquals("secret contents", String(good.files.getValue("doc.txt")))
    }

    @Test fun multiVolumeZipIsMergedFromTheFirstPart() {
        val src = File(dir, "payload.bin").apply { writeBytes(java.util.Random(42).let { r -> ByteArray(30000).also { r.nextBytes(it) } }) }
        val z = File(dir, "one.zip")
        net.lingala.zip4j.ZipFile(z).addFile(src)
        val bytes = z.readBytes()
        val a = File(dir, "split.zip.001").apply { writeBytes(bytes.copyOfRange(0, bytes.size / 2)) }
        val b = File(dir, "split.zip.002").apply { writeBytes(bytes.copyOfRange(bytes.size / 2, bytes.size)) }
        val sink = MemSink()
        assertEquals(ExtractResult.Success(1), ArchiveExtractor.extract(ArchiveFormat.ZIP, listOf(a, b), emptyList(), sink))
        assertArrayEquals(src.readBytes(), sink.files.getValue("payload.bin"))
        assertFalse(dir.listFiles()!!.any { it.name.startsWith("merged") }) // temp file removed
    }

    @Test fun rar5IsReportedClearly() {
        val f = File(dir, "v5.rar")
        f.writeBytes(byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00, 0x33, 0x92.toByte(), 0xB5.toByte(), 0xE5.toByte()))
        assertTrue(ArchiveExtractor.isRar5(f))
        assertEquals(ExtractResult.Rar5Unsupported, ArchiveExtractor.extract(ArchiveFormat.RAR, listOf(f), emptyList(), MemSink()))
    }

    @Test fun rar4SignatureIsNotRar5() {
        val f = File(dir, "v4.rar")
        f.writeBytes(byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        assertFalse(ArchiveExtractor.isRar5(f))
        // not a valid archive body: must fail with a message, not crash
        assertTrue(ArchiveExtractor.extract(ArchiveFormat.RAR, listOf(f), emptyList(), MemSink()) is ExtractResult.Failed)
    }

    @Test fun corruptArchivesFailCleanly() {
        val f = File(dir, "junk.7z").apply { writeText("this is not a 7z file at all, just text") }
        assertTrue(ArchiveExtractor.extract(ArchiveFormat.SEVEN_Z, listOf(f), emptyList(), MemSink()) is ExtractResult.Failed)
        val z = File(dir, "junk.zip").apply { writeText("not a zip") }
        assertTrue(ArchiveExtractor.extract(ArchiveFormat.ZIP, listOf(z), emptyList(), MemSink()) is ExtractResult.Failed)
    }
}

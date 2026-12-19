package app.grappin

import app.grappin.engine.ArchiveExtractor
import app.grappin.engine.ArchiveSource
import app.grappin.engine.ExtractSpace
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

    // ------------------------------------------------------------------ read in place: sources without a file

    /** An archive part that exists only as a channel (like a MediaStore entry): asking for a real file is a test failure unless [allowCopy]. */
    private class ChannelSource(override val name: String, private val data: ByteArray, private val allowCopy: Boolean = false) : ArchiveSource {
        var copies = 0
        var channels = 0
        override fun length() = data.size.toLong()
        override fun openChannel(): java.nio.channels.SeekableByteChannel { channels++; return org.apache.commons.compress.utils.SeekableInMemoryByteChannel(data) }
        override fun toFile(dir: File): File {
            if (!allowCopy) throw AssertionError("$name was copied to a file")
            copies++
            return super.toFile(dir)
        }
    }

    private fun extractIn(format: ArchiveFormat, sources: List<ArchiveSource>, passwords: List<String> = emptyList(), sink: EntrySink, space: ExtractSpace? = null, work: File? = null) =
        ArchiveExtractor.extract(format, sources, passwords, sink, space, work)

    @Test fun zipIsReadFromAChannelWithoutAnyCopy() {
        val src = File(dir, "doc.txt").apply { writeBytes(ByteArray(40000) { (it % 97).toByte() }) }
        val z = File(dir, "p.zip")
        net.lingala.zip4j.ZipFile(z).addFile(src)
        val sink = MemSink()
        val source = ChannelSource("p.zip", z.readBytes())
        assertEquals(ExtractResult.Success(1), extractIn(ArchiveFormat.ZIP, listOf(source), sink = sink))
        assertArrayEquals(src.readBytes(), sink.files.getValue("doc.txt"))
        assertEquals(0, source.copies)
    }

    @Test fun encryptedZipIsReadFromAChannelToo() {
        val src = File(dir, "doc.txt").apply { writeText("secret contents") }
        val params = ZipParameters().apply { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 }
        val enc = File(dir, "enc.zip")
        net.lingala.zip4j.ZipFile(enc, "s3cret".toCharArray()).addFile(src, params)
        val bytes = enc.readBytes()
        assertEquals(ExtractResult.PasswordRequired, extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("enc.zip", bytes)), sink = MemSink()))
        val bad = MemSink()
        assertEquals(ExtractResult.WrongPassword, extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("enc.zip", bytes)), listOf("nope"), bad))
        assertTrue(bad.files.isEmpty())
        val good = MemSink()
        assertEquals(ExtractResult.Success(1), extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("enc.zip", bytes)), listOf("nope", "s3cret"), good))
        assertEquals("secret contents", String(good.files.getValue("doc.txt")))
    }

    @Test fun legacyZipCryptoPasswordsWorkInTheStreamToo() {
        val src = File(dir, "old.txt").apply { writeText("old scheme") }
        val params = ZipParameters().apply { isEncryptFiles = true; encryptionMethod = EncryptionMethod.ZIP_STANDARD }
        val enc = File(dir, "zc.zip")
        net.lingala.zip4j.ZipFile(enc, "pw".toCharArray()).addFile(src, params)
        val ok = MemSink()
        assertEquals(ExtractResult.Success(1), extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("zc.zip", enc.readBytes())), listOf("zzz", "pw"), ok))
        assertEquals("old scheme", String(ok.files.getValue("old.txt")))
        assertEquals(ExtractResult.WrongPassword, extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("zc.zip", enc.readBytes())), listOf("zzz"), MemSink()))
    }

    @Test fun multiVolumeZipAndEncryptedMultiVolumeZipNeedNoMergedFile() {
        val payload = ByteArray(30000).also { java.util.Random(7).nextBytes(it) }
        val src = File(dir, "payload.bin").apply { writeBytes(payload) }
        for (password in listOf<String?>(null, "pw")) {
            val z = File(dir, "mv-${password ?: "plain"}.zip")
            val params = ZipParameters().apply { if (password != null) { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 } }
            net.lingala.zip4j.ZipFile(z, password?.toCharArray()).addFile(src, params)
            val bytes = z.readBytes()
            val a = ChannelSource("a.zip.001", bytes.copyOfRange(0, bytes.size / 3))
            val b = ChannelSource("a.zip.002", bytes.copyOfRange(bytes.size / 3, bytes.size))
            val sink = MemSink()
            assertEquals(password.toString(), ExtractResult.Success(1), extractIn(ArchiveFormat.ZIP, listOf(a, b), listOfNotNull(password), sink))
            assertArrayEquals(payload, sink.files.getValue("payload.bin"))
            assertEquals(0, a.copies + b.copies)
        }
    }

    @Test fun zipSlipStaysBlockedInPlace() {
        // Entry names with .. or an absolute path, written with a library that does not sanitise them: build the zip by hand.
        val bos = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bos).use { zo ->
            for (n in listOf("../evil.txt", "/abs/b.txt", "ok/a.txt")) { zo.putNextEntry(java.util.zip.ZipEntry(n)); zo.write(n.toByteArray()); zo.closeEntry() }
        }
        val sink = MemSink()
        assertEquals(ExtractResult.Success(2), extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("evil.zip", bos.toByteArray())), sink = sink))
        assertEquals(setOf("abs/b.txt", "ok/a.txt"), sink.files.keys)
    }

    @Test fun sevenZipAndItsVolumesAreReadFromChannels() {
        val whole = File(dir, "whole.7z")
        val payload = ByteArray(20000) { ((it * 7) % 256).toByte() }
        make7z(whole, listOf("big.bin" to payload, "x/y.txt" to "hello".toByteArray()))
        val bytes = whole.readBytes()
        val one = ChannelSource("whole.7z", bytes)
        val s1 = MemSink()
        assertEquals(ExtractResult.Success(2), extractIn(ArchiveFormat.SEVEN_Z, listOf(one), sink = s1))
        assertArrayEquals(payload, s1.files.getValue("big.bin"))
        val a = ChannelSource("s.7z.001", bytes.copyOfRange(0, bytes.size / 2)); val b = ChannelSource("s.7z.002", bytes.copyOfRange(bytes.size / 2, bytes.size))
        val s2 = MemSink()
        assertEquals(ExtractResult.Success(2), extractIn(ArchiveFormat.SEVEN_Z, listOf(a, b), sink = s2))
        assertArrayEquals(payload, s2.files.getValue("big.bin"))
        assertEquals(0, one.copies + a.copies + b.copies)
    }

    @Test fun onlyRarIsCopiedAndTheCopyIsDeletedAgain() {
        val work = File(dir, "work")
        val rar4 = ChannelSource("v4.rar", byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00), allowCopy = true)
        assertTrue(extractIn(ArchiveFormat.RAR, listOf(rar4), sink = MemSink(), work = work) is ExtractResult.Failed)
        assertEquals("junrar needs a real file: one copy", 1, rar4.copies)
        assertEquals("and it is gone afterwards", 0, work.listFiles().orEmpty().size)
        // A RAR5 is recognised from the stored data: not even that copy is made.
        val rar5 = ChannelSource("v5.rar", byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00, 0x33, 0x92.toByte(), 0xB5.toByte(), 0xE5.toByte()))
        assertEquals(ExtractResult.Rar5Unsupported, extractIn(ArchiveFormat.RAR, listOf(rar5), sink = MemSink(), work = work))
    }

    // ------------------------------------------------------------------ free space

    private fun space(free: Long, margin: Long = 0) = ExtractSpace({ free }, margin)

    @Test fun anArchiveThatDoesNotFitIsRefusedBeforeAnythingIsWritten() {
        val big = ByteArray(50_000) { (it % 13).toByte() }
        val z = File(dir, "big.zip"); net.lingala.zip4j.ZipFile(z).addFile(File(dir, "big.bin").apply { writeBytes(big) })
        val sink = MemSink()
        val r = extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("big.zip", z.readBytes())), sink = sink, space = space(free = 40_000))
        assertEquals(ExtractResult.NoSpace(needed = 50_000, free = 40_000), r)
        assertTrue("nothing was extracted", sink.files.isEmpty() && sink.aborted.isEmpty())
        // The margin counts: exactly the size is not enough, size plus margin is.
        assertTrue(extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("big.zip", z.readBytes())), sink = MemSink(), space = space(free = 50_000, margin = 1)) is ExtractResult.NoSpace)
        assertEquals(ExtractResult.Success(1), extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("big.zip", z.readBytes())), sink = MemSink(), space = space(free = 50_001, margin = 1)))
    }

    @Test fun anEncryptedZipAndA7zAreChecked() {
        val src = File(dir, "doc.bin").apply { writeBytes(ByteArray(30_000) { (it % 11).toByte() }) }
        val params = ZipParameters().apply { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 }
        val enc = File(dir, "e.zip"); net.lingala.zip4j.ZipFile(enc, "pw".toCharArray()).addFile(src, params)
        val s1 = MemSink()
        assertEquals(ExtractResult.NoSpace(30_000, 1_000), extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("e.zip", enc.readBytes())), listOf("pw"), s1, space(1_000)))
        assertTrue(s1.files.isEmpty())
        val sz = File(dir, "a.7z"); make7z(sz, listOf("a" to ByteArray(30_000), "b" to ByteArray(20_000)))
        val s2 = MemSink()
        assertEquals(ExtractResult.NoSpace(50_000, 10_000), extractIn(ArchiveFormat.SEVEN_Z, listOf(ChannelSource("a.7z", sz.readBytes())), sink = s2, space = space(10_000)))
        assertTrue(s2.files.isEmpty())
    }

    @Test fun theRarCopyIsRefusedWhenItDoesNotFitAndNothingIsCopied() {
        val rar = ChannelSource("v4.rar", ByteArray(5000).also { it[0] = 0x52; it[1] = 0x61; it[2] = 0x72; it[3] = 0x21; it[4] = 0x1A; it[5] = 0x07; it[6] = 0x00 }, allowCopy = true)
        val r = extractIn(ArchiveFormat.RAR, listOf(rar), sink = MemSink(), space = space(free = 1000), work = File(dir, "w2"))
        assertEquals(ExtractResult.NoSpace(5000, 1000), r)
        assertEquals(0, rar.copies)
    }

    @Test fun withoutASpaceRuleNothingIsChecked() {
        val z = File(dir, "n.zip"); net.lingala.zip4j.ZipFile(z).addFile(File(dir, "n.bin").apply { writeBytes(ByteArray(1000)) })
        assertEquals(ExtractResult.Success(1), extractIn(ArchiveFormat.ZIP, listOf(ChannelSource("n.zip", z.readBytes())), sink = MemSink(), space = null))
    }
}

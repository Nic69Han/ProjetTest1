package app.grappin.util

import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.CRC32

enum class HashAlgo(val id: String, val hexLength: Int) {
    CRC32("crc32", 8), MD5("md5", 32), SHA1("sha1", 40), SHA256("sha256", 64);

    companion object {
        fun parse(s: String): HashAlgo? = when (s.trim().lowercase().replace("-", "").replace("_", "")) {
            "crc32", "crc" -> CRC32
            "md5" -> MD5
            "sha1" -> SHA1
            "sha256" -> SHA256
            else -> null
        }
        fun fromHexLength(n: Int): HashAlgo? = entries.firstOrNull { it.hexLength == n }
    }
}

/** An expected hash, serialised in the database as "algo:hex" (lower case). */
data class Checksum(val algo: HashAlgo, val hex: String) {
    fun encode() = "${algo.id}:$hex"

    companion object {
        private val HEX = Regex("^[0-9a-fA-F]+$")

        fun decode(s: String?): Checksum? {
            if (s.isNullOrBlank()) return null
            val algo = HashAlgo.parse(s.substringBefore(':', "")) ?: return null
            val hex = s.substringAfter(':').trim().lowercase()
            return if (hex.length == algo.hexLength && HEX.matches(hex)) Checksum(algo, hex) else null
        }

        /** User input: "md5:abc..." / "SHA-256 abc..." or a bare hex string (algorithm guessed from its length). */
        fun parseUserInput(input: String): Checksum? {
            val t = input.trim()
            if (t.isEmpty()) return null
            val m = Regex("^([A-Za-z0-9_-]+)\\s*[:=\\s]\\s*([0-9a-fA-F]+)$").find(t)
            if (m != null) {
                val algo = HashAlgo.parse(m.groupValues[1])
                if (algo != null) {
                    val hex = m.groupValues[2].lowercase()
                    return if (hex.length == algo.hexLength) Checksum(algo, hex) else null
                }
            }
            if (!HEX.matches(t)) return null
            val algo = HashAlgo.fromHexLength(t.length) ?: return null
            return Checksum(algo, t.lowercase())
        }
    }
}

/** One line of a .md5 / .sha1 / .sha256 / .sfv file. [fileName] is null when the file only holds a bare hash. */
data class ChecksumEntry(val fileName: String?, val checksum: Checksum)

object Checksums {
    fun isSidecarName(name: String): Boolean = sidecarAlgo(name) != null || FileNames.extension(name) == "sfv"

    private fun sidecarAlgo(name: String): HashAlgo? = when (FileNames.extension(name)) {
        "md5" -> HashAlgo.MD5
        "sha1" -> HashAlgo.SHA1
        "sha256" -> HashAlgo.SHA256
        else -> null
    }

    /**
     * Parses a checksum file. Formats understood:
     *  - GNU style  `<hex>  <name>` / `<hex> *<name>` (md5/sha1/sha256; the algorithm comes from the extension,
     *    or from the hex length when the extension does not say)
     *  - BSD style  `MD5 (<name>) = <hex>`
     *  - SFV        `<name> <crc32hex>` (lines starting with ';' are comments)
     *  - a bare hash: the entry then applies to the file the sidecar is named after (`app.iso.sha256` -> `app.iso`).
     */
    fun parseSidecar(sidecarName: String, text: String): List<ChecksumEntry> {
        val isSfv = FileNames.extension(sidecarName) == "sfv"
        val extAlgo = sidecarAlgo(sidecarName)
        val out = ArrayList<ChecksumEntry>()
        for (raw in text.lineSequence()) {
            val line = raw.trim().trimStart('﻿')
            if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue
            if (isSfv) {
                val i = line.lastIndexOf(' ')
                if (i <= 0) continue
                val hex = line.substring(i + 1).trim().lowercase()
                if (hex.length == 8 && hex.all { it in "0123456789abcdef" }) {
                    out += ChecksumEntry(baseName(line.substring(0, i).trim().trim('"')), Checksum(HashAlgo.CRC32, hex))
                }
                continue
            }
            val bsd = Regex("^([A-Za-z0-9-]+)\\s*\\((.+)\\)\\s*=\\s*([0-9a-fA-F]+)$").find(line)
            if (bsd != null) {
                val algo = HashAlgo.parse(bsd.groupValues[1]) ?: continue
                val hex = bsd.groupValues[3].lowercase()
                if (hex.length == algo.hexLength) out += ChecksumEntry(baseName(bsd.groupValues[2]), Checksum(algo, hex))
                continue
            }
            val token = line.substringBefore(' ').substringBefore('\t')
            val hex = token.lowercase()
            if (hex.isEmpty() || !hex.all { it in "0123456789abcdef" }) continue
            val algo = extAlgo?.takeIf { it.hexLength == hex.length } ?: HashAlgo.fromHexLength(hex.length) ?: continue
            if (algo == HashAlgo.CRC32) continue // a bare 8-digit token is too ambiguous outside .sfv
            val rest = line.substring(token.length).trim().removePrefix("*").trim()
            if (rest.isEmpty()) {
                val target = sidecarName.substringBeforeLast('.', "")
                out += ChecksumEntry(target.ifEmpty { null }, Checksum(algo, hex))
            } else out += ChecksumEntry(baseName(rest), Checksum(algo, hex))
        }
        return out
    }

    /** The expected checksum for [fileName] among parsed entries (case-insensitive name match). */
    fun find(entries: List<ChecksumEntry>, fileName: String): Checksum? =
        entries.firstOrNull { it.fileName != null && it.fileName.equals(fileName, ignoreCase = true) }?.checksum

    private fun baseName(s: String) = s.replace('\\', '/').substringAfterLast('/')

    fun compute(algo: HashAlgo, input: InputStream): String {
        val buf = ByteArray(64 * 1024)
        if (algo == HashAlgo.CRC32) {
            val crc = CRC32()
            while (true) { val n = input.read(buf); if (n < 0) break; crc.update(buf, 0, n) }
            return String.format("%08x", crc.value)
        }
        val md = MessageDigest.getInstance(when (algo) { HashAlgo.MD5 -> "MD5"; HashAlgo.SHA1 -> "SHA-1"; else -> "SHA-256" })
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun matches(expected: Checksum, input: InputStream): Boolean =
        compute(expected.algo, input).equals(expected.hex, ignoreCase = true)

    /**
     * A hash announced by the server in response headers (Content-MD5, Digest, X-Checksum-*), or null.
     * [header] returns the value of a header or null.
     */
    fun fromHeaders(header: (String) -> String?): Checksum? {
        header("X-Checksum-Sha256")?.let { h -> Checksum.parseUserInput("sha256:" + h.trim())?.let { return it } }
        header("X-Checksum-Sha1")?.let { h -> Checksum.parseUserInput("sha1:" + h.trim())?.let { return it } }
        header("X-Checksum-Md5")?.let { h -> Checksum.parseUserInput("md5:" + h.trim())?.let { return it } }
        header("Content-MD5")?.let { b64 -> base64ToHex(b64)?.takeIf { it.length == 32 }?.let { return Checksum(HashAlgo.MD5, it) } }
        header("Digest")?.let { d ->
            for (part in d.split(',')) {
                val algo = HashAlgo.parse(part.substringBefore('=')) ?: continue
                if (algo == HashAlgo.CRC32) continue
                val v = part.substringAfter('=').trim().trim(':')
                base64ToHex(v)?.takeIf { it.length == algo.hexLength }?.let { return Checksum(algo, it) }
            }
        }
        return null
    }

    private fun base64ToHex(b64: String): String? = runCatching {
        Base64.getDecoder().decode(b64.trim()).joinToString("") { "%02x".format(it) }
    }.getOrNull()
}

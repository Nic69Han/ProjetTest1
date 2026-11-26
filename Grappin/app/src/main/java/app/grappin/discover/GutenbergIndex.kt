package app.grappin.discover

import app.grappin.explorer.BookCategories
import app.grappin.explorer.BookNames
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.io.Reader
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.BitSet
import java.util.zip.CRC32

/** How the index writes and reads the words of a text: lower case, no accents, every run of non-letters is one space. Pure. */
object IndexText {
    fun normalize(s: String): String {
        val d = Normalizer.normalize(s, Normalizer.Form.NFD)
        val sb = StringBuilder(d.length)
        var space = true
        var i = 0
        while (i < d.length) {
            val cp = d.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.getType(cp) == Character.NON_SPACING_MARK.toInt()) continue
            when (cp) {
                'œ'.code, 'Œ'.code -> { sb.append("oe"); space = false; continue }
                'æ'.code, 'Æ'.code -> { sb.append("ae"); space = false; continue }
                'ß'.code -> { sb.append("ss"); space = false; continue }
                'ø'.code, 'Ø'.code -> { sb.append('o'); space = false; continue }
                'ł'.code, 'Ł'.code -> { sb.append('l'); space = false; continue }
                'đ'.code, 'Đ'.code -> { sb.append('d'); space = false; continue }
            }
            if (Character.isLetterOrDigit(cp)) { sb.appendCodePoint(Character.toLowerCase(cp)); space = false }
            else if (!space) { sb.append(' '); space = true }
        }
        if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') sb.setLength(sb.length - 1)
        return sb.toString()
    }

    fun words(s: String): List<String> = normalize(s).split(' ').filter { it.isNotEmpty() }

    /** True when [kw] starts a word of [norm] (both normalised): "detective" is in "detective and mystery stories" and "detectives", not in "undetectable". */
    fun hasWordStart(norm: String, kw: String): Boolean {
        var i = norm.indexOf(kw)
        while (i >= 0) {
            if (i == 0 || norm[i - 1] == ' ') return true
            i = norm.indexOf(kw, i + 1)
        }
        return false
    }
}

// ---------------------------------------------------------------------------------------------------------------------- categories

/**
 * What a subject tile of the "Books" page means in the catalogue's own words. The catalogue file gives each book subjects ("Detective and mystery
 * stories"), bookshelves ("Category: Crime, Thrillers and Mystery", "FR Poésie") and Library of Congress classes ("PQ"); a book is in a subject when
 * one of its terms matches a keyword. A keyword starting with "=" must be the whole term; the others match from the start of a word. The weight
 * says how sure the match is (3: the subject itself, 1: a hint); a book's weights add up, so a book that matches several keywords comes first.
 */
class CategoryRule(
    val id: String,
    private val shelves: List<Pair<String, Int>>,
    private val subjects: List<Pair<String, Int>>,
    private val locc: List<Pair<String, Int>> = emptyList(),
    private val exclude: List<String> = emptyList(),
    /** The subject word asked of Open Library and the Internet Archive when the catalogue is down (English, as their subjects are). */
    val otherSubject: String = id,
    /** The weights a book has to add up to: a single hint (1) is not enough for most subjects (a book that merely mentions "police" is not a crime story). */
    val minScore: Int = 2,
) {
    private val normShelves = shelves.map { norm(it.first) to it.second }
    private val normSubjects = subjects.map { norm(it.first) to it.second }
    private val normExclude = exclude.map(IndexText::normalize)

    private fun norm(k: String): String = if (k.startsWith("=")) "=" + IndexText.normalize(k.substring(1)) else IndexText.normalize(k)

    private fun weigh(list: List<Pair<String, Int>>, text: String): Int {
        var best = 0
        for ((k, w) in list) {
            if (w <= best) continue
            val hit = if (k.startsWith("=")) text == k.substring(1) else IndexText.hasWordStart(text, k)
            if (hit) best = w
        }
        return best
    }

    /** The weight of a bookshelf or subject term (normalised); [EXCLUDED] when a book with this term is not in the subject at all. */
    fun weighTerm(isShelf: Boolean, text: String): Int {
        if (normExclude.any { IndexText.hasWordStart(text, it) }) return EXCLUDED
        return weigh(if (isShelf) normShelves else normSubjects, text)
    }

    /** The best weight of the classes of a book (its Library of Congress codes). */
    fun weighLocc(codes: String): Int {
        if (locc.isEmpty() || codes.isEmpty()) return 0
        var best = 0
        for (code in codes.split(',')) for ((p, w) in locc) {
            val hit = if (p.startsWith("=")) code == p.substring(1) else code.startsWith(p)
            if (hit && w > best) best = w
        }
        return best
    }

    companion object {
        const val EXCLUDED = -1000
    }
}

/** One rule per subject tile of [BookCategories] (the ids are the tiles'). */
object CategoryRules {
    private fun r(
        id: String, shelves: List<Pair<String, Int>>, subjects: List<Pair<String, Int>>, locc: List<Pair<String, Int>> = emptyList(), exclude: List<String> = emptyList(),
        other: String = id, min: Int = 2,
    ) = CategoryRule(id, shelves, subjects, locc, exclude, other, min)

    val ALL: List<CategoryRule> = listOf(
        r("novels", listOf("=Category: Novels" to 3, "=Category: Historical Novels" to 1), listOf("fiction" to 1), other = "fiction", min = 1),
        r(
            "crime",
            listOf("=Category: Crime, Thrillers and Mystery" to 3, "=Detective Fiction" to 3, "=Crime Fiction" to 3, "=Mystery Fiction" to 3, "=Crime Nonfiction" to 1),
            listOf("detective and mystery stories" to 3, "mystery and detective stories" to 3, "mystery fiction" to 3, "detective" to 2, "crime" to 2, "thrillers" to 2, "murder" to 1, "spy stories" to 1, "police" to 1),
            other = "detective and mystery stories",
        ),
        r(
            "scifi",
            listOf("=Science Fiction" to 3, "=FR Science fiction" to 3, "=Science Fiction by Women" to 2, "=Precursors of Science Fiction" to 2, "=Category: Science-Fiction & Fantasy" to 1),
            listOf("science fiction" to 3, "human alien encounters" to 1, "space ships" to 1, "interplanetary voyages" to 1, "life on other planets" to 1, "time travel" to 1, "dystopias" to 1),
            other = "science fiction",
        ),
        r(
            "fantasy",
            listOf("=Fantasy" to 3, "=Category: Science-Fiction & Fantasy" to 1, "=FR Contes" to 1),
            listOf("fantasy" to 3, "fairy tales" to 1, "magic" to 1, "dragons" to 1, "witches" to 1),
        ),
        r(
            "poetry",
            listOf("=Category: Poetry" to 3, "=Poetry" to 3, "=FR Poésie" to 3, "=Children's Verse" to 1),
            listOf("poetry" to 3, "poems" to 2, "poesie" to 2, "sonnets" to 2, "verse" to 1, "ballads" to 1),
        ),
        r(
            "theatre",
            listOf("=Category: Plays/Films/Dramas" to 3, "=FR Théâtre" to 3, "=DE Drama" to 2, "=One Act Plays" to 2, "=Plays" to 2),
            listOf("drama" to 2, "plays" to 2, "tragedies" to 2, "comedy plays" to 2, "comedies" to 2, "theater" to 1, "theatre" to 1),
            other = "drama",
        ),
        r(
            "philosophy",
            listOf("=Category: Philosophy & Ethics" to 3, "=Philosophy" to 3, "=FR Philosophie, Religion et Morale" to 2),
            listOf("philosophy" to 2, "ethics" to 1, "metaphysics" to 1),
            locc = listOf("=B" to 1, "=BC" to 1, "=BD" to 1, "=BH" to 1, "=BJ" to 1),
        ),
        r(
            "history",
            listOf("Category: History" to 3, "=FR Histoire" to 3, "=Historical Fiction" to 1),
            listOf("history" to 1),
            locc = listOf("D" to 1, "E" to 1, "F" to 1), min = 1,
        ),
        r(
            "kids",
            listOf("=Category: Children & Young Adult Reading" to 3, "Children's" to 2, "=FR Jeunesse" to 3, "=PT Infantil e Juvenil" to 3),
            listOf("juvenile" to 2, "children's stories" to 2, "children's poetry" to 1, "fairy tales" to 1, "children" to 1),
            other = "juvenile literature", min = 1,
        ),
        r(
            "adventure",
            listOf("=Category: Adventure" to 3, "=Adventure" to 3),
            listOf("adventure" to 2, "sea stories" to 1, "western stories" to 1, "pirates" to 1),
        ),
        r(
            "romance",
            listOf("=Category: Romance" to 3, "=PT Romance" to 3, "=Romantic Fiction" to 3, "=IT Romanzi" to 2),
            listOf("love stories" to 3, "romances" to 2, "man-woman relationships" to 1, "courtship" to 1, "love" to 1),
            other = "love stories",
        ),
        r(
            "science",
            listOf("Category: Science" to 3, "=FR Sciences et Techniques" to 3, "=Scientific American" to 2),
            listOf("science" to 1, "physics" to 2, "chemistry" to 2, "biology" to 2, "astronomy" to 2, "mathematics" to 2, "natural history" to 1, "botany" to 1, "zoology" to 1, "geology" to 1),
            locc = listOf("Q" to 2),
            // The magazines (hundreds of issues of Scientific American and the like) are not the books of the tile.
            exclude = listOf("science fiction", "periodicals"),
        ),
        r(
            "religion",
            listOf("=Category: Religion/Spirituality" to 3, "=FR Philosophie, Religion et Morale" to 2, "=Children's Religion" to 2, "=Category: History - Religious" to 1),
            listOf("religion" to 2, "bible" to 2, "christianity" to 2, "theology" to 2, "sermons" to 2, "islam" to 2, "buddhism" to 2, "judaism" to 2, "church" to 1, "god" to 1),
            locc = listOf("BL" to 2, "BM" to 2, "BP" to 2, "BQ" to 2, "BR" to 2, "BS" to 2, "BT" to 2, "BV" to 2, "BX" to 2),
        ),
    )

    private val byId = ALL.associateBy { it.id }

    fun byId(id: String): CategoryRule? = byId[id]

    /** The rule of a subject tile whose catalogue query is [subjectQuery] ("s.detective"), null for any other query. */
    fun forQuery(subjectQuery: String): CategoryRule? =
        BookCategories.ALL.firstOrNull { "s.${it.subject}".equals(subjectQuery.trim(), ignoreCase = true) }?.let { byId[it.id] }
}

// ---------------------------------------------------------------------------------------------------------------------- query

/**
 * What a catalogue address asks, read from the address itself (so that the same address works on the site and on the local copy): a subject tile
 * ("s.detective"), subject words ("s.poetry", "!s.fiction" to leave out), a language ("l.fr"), words of the title or author, and the page
 * ("start_index", 1-based, 25 books a page).
 */
class CatalogueQuery(
    val language: String?,
    val rule: CategoryRule? = null,
    val words: List<String> = emptyList(),
    val subjectWords: List<String> = emptyList(),
    val excludedSubjectWords: List<String> = emptyList(),
    val start: Int = 0,
    /** The text the address carried (kept so that the next page's address is the same search). */
    val raw: String = "",
) {
    /** True when nothing narrows the list: the whole language (the home's "most downloaded"). */
    val isEverything: Boolean get() = rule == null && words.isEmpty() && subjectWords.isEmpty()

    fun withStart(s: Int) = CatalogueQuery(language, rule, words, subjectWords, excludedSubjectWords, s, raw)

    /** The address of the page starting at [s] (0-based) of this same search, on the catalogue's own host. */
    fun pageUrl(s: Int): String = "${GutenbergCatalog.BASE}/ebooks/search.opds/".toHttpUrl().newBuilder()
        .addQueryParameter("sort_order", "downloads")
        .apply { if (raw.isNotEmpty()) addQueryParameter("query", raw) }
        .apply { if (s > 0) addQueryParameter("start_index", (s + 1).toString()) }.build().toString()

    companion object {
        private val LANG = Regex("[a-z]{2,3}")

        /** Reads [pageUrl] (null: the first page of [language], or of the address [text] when given). A page that is not the catalogue's gives null. */
        fun of(language: String?, pageUrl: String?): CatalogueQuery? {
            val lang = language?.takeIf { it.matches(LANG) }
            val url = (pageUrl ?: GutenbergCatalog.firstPage(lang)).toHttpUrlOrNull()?.takeIf { GutenbergCatalog.isOwnUrl(it.toString()) } ?: return null
            val tokens = (url.queryParameter("query") ?: "").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(12)
            var l = lang
            val rest = ArrayList<String>()
            for (t in tokens) {
                if (t.length in 4..5 && t.startsWith("l.") && t.substring(2).matches(LANG)) l = t.substring(2) else rest += t
            }
            val start = ((url.queryParameter("start_index")?.toIntOrNull() ?: 1) - 1).coerceIn(0, 100_000)
            val subject = rest.joinToString(" ")
            // The raw text keeps the language token out: the same search is paged with the language it was asked in.
            val raw = rest.joinToString(" ").let { if (l != null) (if (it.isEmpty()) "l.$l" else "$it l.$l") else it }
            CategoryRules.forQuery(subject)?.let { return CatalogueQuery(l, it, start = start, raw = raw) }
            val words = ArrayList<String>(); val subj = ArrayList<String>(); val excl = ArrayList<String>()
            for (t in rest) {
                when {
                    t.startsWith("!s.") -> IndexText.normalize(t.substring(3)).takeIf { it.isNotEmpty() }?.let { excl += it }
                    t.startsWith("s.") -> IndexText.normalize(t.substring(2)).takeIf { it.isNotEmpty() }?.let { subj += it }
                    else -> words += IndexText.words(if (t.length > 2 && t[1] == '.' && t[0] in "atk") t.substring(2) else t)
                }
            }
            return CatalogueQuery(l, null, words.take(8), subj.take(4), excl.take(4), start, raw)
        }
    }
}

/** A page of the index: the books, how many match in all, and where the page starts. */
class IndexPage(val books: List<FreeBook>, val total: Int, val start: Int)

// ---------------------------------------------------------------------------------------------------------------------- file format

/**
 * The compact file of the catalogue, built from Project Gutenberg's own list of all its books (`pg_catalog.csv.gz`).
 *
 * ```
 * header (40 bytes): "GBX1" | version int | builtAt long | count int | termCount int | termsOffset int | bodyLength int | crc32 of the body int | 0 int
 * records, one per book, in id order:  recordLength varint | id varint | weight byte | languages "en,fr" | LoCC "PS,PZ" | title and authors (lower case,
 *     no accents, for the search) | subject ids | bookshelf ids | title | authors (as written)         (a string is  length varint | UTF-8)
 * terms (subjects and bookshelves, each once, lower case, no accents; the first character tells which): length varint | UTF-8
 * ```
 * The subjects and bookshelves are written once and the books refer to them by number: the real catalogue (78,500 books) is some 15 MB instead of 35.
 */
internal object IndexFormat {
    // 2: the weight of a book without an author is lowered (a catalogued author comes first) and a book on a list of classics comes first. A copy of an
    // older version is built again from the packed list.
    const val VERSION = 2
    const val HEADER = 40
    val MAGIC = byteArrayOf('G'.code.toByte(), 'B'.code.toByte(), 'X'.code.toByte(), '1'.code.toByte())
    const val MAX_STRING = 60_000
}

private class Bytes(cap: Int = 1024) {
    var a = ByteArray(cap)
    var n = 0
    private fun ensure(k: Int) { if (n + k > a.size) a = a.copyOf(maxOf(a.size * 2, n + k)) }
    fun byte(b: Int) { ensure(1); a[n++] = b.toByte() }
    fun varint(v: Int) {
        var x = v
        while (x and 0x7F.inv() != 0) { byte((x and 0x7F) or 0x80); x = x ushr 7 }
        byte(x)
    }
    fun str(s: String) {
        var b = s.toByteArray(StandardCharsets.UTF_8)
        if (b.size > IndexFormat.MAX_STRING) b = b.copyOf(IndexFormat.MAX_STRING)
        varint(b.size); ensure(b.size); System.arraycopy(b, 0, a, n, b.size); n += b.size
    }
    fun clear() { n = 0 }
}

private class Cur(val a: ByteArray, var p: Int, val end: Int) {
    fun byte(): Int { if (p >= end) throw IOException("corrupt index"); return a[p++].toInt() and 0xFF }
    fun varint(): Int {
        var r = 0; var shift = 0
        while (true) {
            val b = byte()
            r = r or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return r
            shift += 7
            if (shift > 28) throw IOException("corrupt index")
        }
    }
    fun str(): String { val n = varint(); if (n < 0 || p + n > end) throw IOException("corrupt index"); val s = String(a, p, n, StandardCharsets.UTF_8); p += n; return s }
    fun skipStr() { val n = varint(); if (n < 0 || p + n > end) throw IOException("corrupt index"); p += n }
}

/** A sequential reader of a file part, with its own buffer (no per-byte locking). */
private class Seq(private val input: java.io.InputStream, private var remaining: Long) {
    private val buf = ByteArray(64 * 1024)
    private var pos = 0
    private var lim = 0
    var consumed = 0L; private set

    private fun fill(): Boolean {
        if (remaining <= 0) return false
        val r = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
        if (r <= 0) return false
        remaining -= r; pos = 0; lim = r
        return true
    }
    fun byte(): Int { if (pos >= lim && !fill()) throw IOException("corrupt index"); consumed++; return buf[pos++].toInt() and 0xFF }
    fun varint(): Int {
        var r = 0; var shift = 0
        while (true) {
            val b = byte()
            r = r or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return r
            shift += 7
            if (shift > 28) throw IOException("corrupt index")
        }
    }
    fun read(dst: ByteArray, n: Int) {
        var off = 0
        while (off < n) {
            if (pos >= lim && !fill()) throw IOException("corrupt index")
            val k = minOf(n - off, lim - pos)
            System.arraycopy(buf, pos, dst, off, k); pos += k; off += k
        }
        consumed += n
    }
}

/** Reads a [RandomAccessFile] from where it stands (not closed with it: the file is the caller's). */
private class RafInput(private val raf: RandomAccessFile) : java.io.InputStream() {
    override fun read(): Int = raf.read()
    override fun read(b: ByteArray, off: Int, len: Int): Int = raf.read(b, off, len)
}

/** The result of building the index. */
class IndexBuild(val books: Int, val terms: Int, val bytes: Long)

private class CrcOut(private val out: OutputStream) : OutputStream() {
    val crc = CRC32()
    var count = 0L
    override fun write(b: Int) { out.write(b); crc.update(b); count++ }
    override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); crc.update(b, off, len); count += len }
    override fun flush() = out.flush()
    override fun close() = out.close()
}

object GutenbergIndexWriter {
    private val LANG = Regex("[a-z]{2,3}")
    private const val MIN_BOOKS = 1_000
    private const val MAX_TERMS = 150_000
    private const val MAX_TERM = 240
    /** The bookshelves (normalised, from their start) that list the catalogue's best known books. */
    private val CLASSICS = listOf("category classics of literature", "best books ever", "harvard classics", "movie books", "banned books", "6 best loved spanish")

    /**
     * Reads the catalogue (a CSV text of Project Gutenberg's `pg_catalog`) and writes the index to [dest] (the caller moves it into place:
     * a half-written file is never the index). Only rows of Type "Text" are kept. Streaming: one row in memory, plus the table of terms.
     * Throws [IOException] for text that is not that catalogue or has far fewer books than it should.
     */
    fun build(csv: Reader, dest: File, builtAt: Long): IndexBuild {
        val terms = HashMap<String, Int>(64 * 1024)
        val termList = ArrayList<String>(64 * 1024)
        // Bounded: the real list has some 43,000 terms of at most 216 characters; a file with far more is not the catalogue (and must not fill the memory).
        fun term(kind: Char, text: String): Int {
            val key = kind + text.take(MAX_TERM)
            return terms.getOrPut(key) {
                if (termList.size >= MAX_TERMS) throw IOException("too many terms")
                termList += key; termList.size - 1
            }
        }
        var cols: Map<String, Int>? = null
        var count = 0
        val rec = Bytes(4096)
        var header: ByteArray? = null
        java.io.BufferedOutputStream(java.io.FileOutputStream(dest), 64 * 1024).use { raw ->
            raw.write(ByteArray(IndexFormat.HEADER))
            val body = CrcOut(raw)
            CsvReader(csv).forEachRow { row ->
                val c = cols
                if (c == null) {
                    val m = row.withIndex().associate { (i, n) -> n.trim() to i }
                    if (listOf("Text#", "Title", "Language").any { it !in m }) throw IOException("not the catalogue")
                    cols = m
                    return@forEachRow
                }
                fun f(name: String): String = c[name]?.let { row.getOrNull(it) }.orEmpty().trim()
                if (c["Type"] != null && f("Type") != "Text") return@forEachRow
                val id = f("Text#").toIntOrNull()?.takeIf { it > 0 } ?: return@forEachRow
                val title = f("Title").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(": ").take(200).ifEmpty { return@forEachRow }
                val langs = f("Language").split(';').map { it.trim().lowercase() }.filter { it.matches(LANG) }.distinct().take(4).ifEmpty { return@forEachRow }
                val authors = f("Authors").split(';').map { it.trim() }.filter { it.isNotEmpty() }.take(6)
                val subjects = f("Subjects").split(';').map { IndexText.normalize(it) }.filter { it.isNotEmpty() }.distinct().take(40)
                val shelves = f("Bookshelves").split(';').map { IndexText.normalize(it) }.filter { it.isNotEmpty() }.distinct().take(20)
                val locc = f("LoCC").split(';').map { it.trim().uppercase() }.filter { it.isNotEmpty() && it.length <= 12 }.distinct().take(6)
                // Well catalogued (many bookshelves and subjects) means well known; a magazine's issue, catalogued as much, is not.
                val base = (shelves.size.coerceAtMost(12) * 16 + subjects.size.coerceAtMost(16) * 4).coerceAtMost(255)
                // A magazine's issue, or a book with no author at all, is the last of its subject; one with no bookshelf and no class is only a fragment.
                val rich = if (subjects.any { it.contains("periodicals") } || authors.isEmpty()) base / 4 else if (shelves.isEmpty() && locc.isEmpty()) base / 2 else base
                // A book on one of the catalogue's own lists of classics (some 2,000: "Classics of Literature", "Best Books Ever", "Harvard Classics")
                // is a known book: it comes before the others of its subject, whatever its number of subjects.
                val weight = (if (shelves.any { s -> CLASSICS.any { s.startsWith(it) } }) 128 else 0) or (rich / 2)
                rec.clear()
                rec.varint(id); rec.byte(weight)
                rec.str(langs.joinToString(",")); rec.str(locc.joinToString(","))
                rec.str(IndexText.normalize(title)); rec.str(IndexText.normalize(authors.joinToString(" ")))
                rec.varint(subjects.size); subjects.forEach { rec.varint(term('S', it)) }
                rec.varint(shelves.size); shelves.forEach { rec.varint(term('B', it)) }
                rec.str(title); rec.str(authors.joinToString("; "))
                // The record is written with its length in front.
                val head = Bytes(8).also { it.varint(rec.n) }
                body.write(head.a, 0, head.n)
                body.write(rec.a, 0, rec.n)
                count++
            }
            if (count < MIN_BOOKS) throw IOException("catalogue too small ($count)")
            val termsOffset = IndexFormat.HEADER + body.count
            val t = Bytes(1024)
            termList.forEach { s ->
                t.clear(); t.str(s)
                body.write(t.a, 0, t.n)
            }
            body.flush()
            // The header is written last, when the sizes and the checksum are known.
            header = java.nio.ByteBuffer.allocate(IndexFormat.HEADER)
                .put(IndexFormat.MAGIC).putInt(IndexFormat.VERSION).putLong(builtAt).putInt(count).putInt(termList.size)
                .putInt(termsOffset.toInt()).putInt(body.count.toInt()).putInt(body.crc.value.toInt()).putInt(0).array()
        }
        // On the disk before it is moved into place: a crash right after the move never leaves an empty or half-written index under the real name.
        RandomAccessFile(dest, "rw").use { f -> f.seek(0); f.write(header!!); f.fd.sync() }
        return IndexBuild(count, termList.size, dest.length())
    }
}

// ---------------------------------------------------------------------------------------------------------------------- reading

/**
 * The index file opened for questions. A question reads the file once from start to end (no object per book is kept), so the memory used is a
 * few buffers and the list of matches (8 bytes each): well under 5 MB for the whole catalogue. Everything is done on the caller's thread: call it off the main thread.
 */
class GutenbergIndex private constructor(
    val file: File,
    val builtAt: Long,
    val count: Int,
    private val termCount: Int,
    private val termsOffset: Long,
    private val bodyLength: Long,
    private val modified: Long,
    private val crc: Int,
) {
    /** True while the file on disk is the one that was verified when it was opened. */
    fun isCurrent(): Boolean = file.isFile && file.length() == IndexFormat.HEADER + bodyLength && file.lastModified() == modified

    /**
     * The page of [q]: books of its language that match, the most deserving first. Order: for a subject tile, how well the book is in the subject (up
     * to [RULE_CAP]), then a book of [seed] (the bundled selection, in its own order), then the books with the most subjects and bookshelves (a
     * well-catalogued book is a known one), then the lowest number (the oldest, best known books). With words typed, the better a word matches (title,
     * author, subject) the earlier the book. The same title by the same authors (another edition) is given once, and counted once in the total.
     */
    fun page(q: CatalogueQuery, seed: Map<Int, Int> = emptyMap(), size: Int = PAGE): IndexPage = RandomAccessFile(file, "r").use { raf ->
        // One handle for the whole question: a copy moved into place meanwhile is never read with the offsets of the one that was verified.
        if (!sameFile(raf)) throw Replaced()
        val terms = TermScan.read(raf, termsOffset, IndexFormat.HEADER + bodyLength, termCount, q)
        var keys = LongArray(1024)
        var offsets = IntArray(1024)
        var same = LongArray(1024)
        var n = 0
        val lang = q.language
        val words = q.words
        // A list to browse (a subject tile, the whole language) gives each book once; a typed search gives every edition.
        val browse = q.rule != null || q.isEverything
        run {
            raf.seek(IndexFormat.HEADER.toLong())
            val bodyEnd = termsOffset - IndexFormat.HEADER
            val s = Seq(RafInput(raf), bodyEnd)
            var buf = ByteArray(8 * 1024)
            var subIds = IntArray(64); var shelfIds = IntArray(32)
            while (s.consumed < bodyEnd) {
                val offset = IndexFormat.HEADER + s.consumed
                val len = s.varint()
                if (len <= 0 || len > MAX_RECORD) throw IOException("corrupt index")
                if (len > buf.size) buf = ByteArray(len)
                s.read(buf, len)
                val c = Cur(buf, 0, len)
                val id = c.varint(); val weight = c.byte()
                if (lang != null && !hasLanguage(c.str(), lang)) continue else if (lang == null) c.skipStr()
                val locc = c.str()
                val sameFrom = c.p
                val title = if (words.isNotEmpty()) c.str() else { c.skipStr(); "" }
                val authors = if (words.isNotEmpty()) c.str() else { c.skipStr(); "" }
                val sameTo = c.p
                val ns = c.varint(); if (ns > subIds.size) subIds = IntArray(ns); for (i in 0 until ns) subIds[i] = c.varint()
                val nb = c.varint(); if (nb > shelfIds.size) shelfIds = IntArray(nb); for (i in 0 until nb) shelfIds[i] = c.varint()
                var rel = 0
                if (words.isNotEmpty()) {
                    rel = relevance(words, title, authors, terms, subIds, ns, shelfIds, nb)
                    if (rel < 0) continue
                }
                var ruleSum = 0
                val weights = terms.ruleWeights
                if (weights != null) {
                    var sum = 0
                    for (i in 0 until ns) { val w = weights[subIds[i]]; if (w == CategoryRule.EXCLUDED) { sum = Int.MIN_VALUE; break }; sum += w }
                    if (sum != Int.MIN_VALUE) for (i in 0 until nb) { val w = weights[shelfIds[i]]; if (w == CategoryRule.EXCLUDED) { sum = Int.MIN_VALUE; break }; sum += w }
                    if (sum == Int.MIN_VALUE) continue
                    sum += q.rule!!.weighLocc(locc)
                    if (sum < q.rule!!.minScore) continue
                    ruleSum = sum
                }
                if (terms.subjectBits.isNotEmpty() || terms.excludeBits.isNotEmpty()) {
                    if (terms.excludeBits.any { bits -> (0 until ns).any { bits.get(subIds[it]) } }) continue
                    var missing = false
                    for (bits in terms.subjectBits) if ((0 until ns).none { bits.get(subIds[it]) }) { missing = true; break }
                    if (missing) continue
                    rel += 3 * terms.subjectBits.size
                }
                val rank = seed[id]
                val seedPart = if (rank != null) (1 shl 11) or (2047 - rank.coerceIn(0, 2047)) else 0
                // How well a book is in the subject counts up to RULE_CAP only, before the selection and how well it is catalogued: a book with ten
                // subjects of the tile ("... -- Juvenile poetry" ten times, a magazine's issue) is not more of the subject than a classic with three.
                val key = (rel.coerceIn(0, 63) shl 25) or (ruleSum.coerceIn(0, RULE_CAP) shl 22) or (seedPart shl 10) or weight
                if (n == keys.size) { keys = keys.copyOf(n * 2); offsets = offsets.copyOf(n * 2); same = same.copyOf(n * 2) }
                // The same title by the same authors (another edition of "Hamlet") is shown once, the best placed one.
                same[n] = if (browse) fingerprint(buf, sameFrom, sameTo) else n.toLong()
                offsets[n] = offset.toInt()
                // The records are read in file order: the lower the match number, the older the book (the last tie-break, as before).
                keys[n] = (key.toLong() shl 32) or (Int.MAX_VALUE - n).toLong()
                n++
            }
        }
        val sorted = keys.copyOf(n).also { java.util.Arrays.sort(it) }
        val seen = HashSet<Long>(n * 2)
        val from = q.start.coerceAtLeast(0)
        val books = ArrayList<FreeBook>(size)
        var kept = 0
        for (i in n - 1 downTo 0) {
            val k = Int.MAX_VALUE - (sorted[i] and 0xFFFFFFFFL).toInt()
            if (!seen.add(same[k])) continue
            if (kept >= from && books.size < size) books += readBook(raf, offsets[k].toLong())
            kept++
        }
        IndexPage(books, kept, from)
    }

    /**
     * A 64-bit fingerprint (FNV-1a) of a book from its record bytes [from]..[to] of [a]: the normalised title, then the first two words of the
     * normalised authors (the first author's name, "verne jules"): two editions or translations of one book share it, whoever translated them.
     */
    private fun fingerprint(a: ByteArray, from: Int, to: Int): Long {
        var h = -0x340d631b7bdddcdbL
        val c = Cur(a, from, to)
        val titleLen = c.varint()
        for (i in c.p until c.p + titleLen) h = (h xor (a[i].toLong() and 0xFF)) * 0x100000001b3L
        c.p += titleLen
        h = (h xor 0x1F) * 0x100000001b3L
        val authorsLen = c.varint()
        var spaces = 0
        for (i in c.p until c.p + authorsLen) {
            if (a[i] == ' '.code.toByte() && ++spaces == 2) break
            h = (h xor (a[i].toLong() and 0xFF)) * 0x100000001b3L
        }
        return h
    }

    /** The file was replaced since it was verified (a new copy was moved into place): it is opened again, it is not damaged. */
    class Replaced : IOException("index replaced")

    /** The open file is the verified one: same size and the same checksum in its header (40 bytes read, not the whole file). */
    private fun sameFile(raf: RandomAccessFile): Boolean {
        if (raf.length() != IndexFormat.HEADER + bodyLength) return false
        val h = ByteArray(IndexFormat.HEADER)
        raf.seek(0); raf.readFully(h)
        val b = java.nio.ByteBuffer.wrap(h)
        return b.getLong(8) == builtAt && b.getInt(32) == crc
    }

    private fun readBook(raf: RandomAccessFile, offset: Long): FreeBook {
        if (offset < IndexFormat.HEADER || offset >= termsOffset) throw IOException("corrupt index")
        raf.seek(offset)
        val head = ByteArray(5)
        val got = raf.read(head)
        val h = Cur(head, 0, got.coerceAtLeast(0))
        val len = h.varint()
        if (len <= 0 || len > MAX_RECORD) throw IOException("corrupt index")
        val buf = ByteArray(len)
        raf.seek(offset + h.p)
        raf.readFully(buf)
        val c = Cur(buf, 0, len)
        val id = c.varint(); c.byte()
        val langs = c.str(); c.skipStr(); c.skipStr(); c.skipStr()
        repeat(c.varint()) { c.varint() }
        repeat(c.varint()) { c.varint() }
        val title = c.str(); val authors = c.str()
        val people = BookNames.authors(authors.split(';').map { it.trim() }.filter { it.isNotEmpty() })
        return GutenbergMirror.mirrored(FreeBook(id, title, people, langs.split(','), null, GutenbergCatalog.epubOf(id)))
    }

    /** [words] each match the title (best), the authors, or one of the subjects of the book. -1: one does not match anywhere. */
    private fun relevance(words: List<String>, title: String, authors: String, terms: TermScan, subs: IntArray, ns: Int, shelves: IntArray, nb: Int): Int {
        var total = 0
        for ((wi, w) in words.withIndex()) {
            // A whole word counts more than the start of a longer one: "verne" finds Jules Verne's books before "Verner's Pride".
            val score = when {
                hasWord(title, w) -> 5
                hasWord(authors, w) -> 5
                IndexText.hasWordStart(title, w) -> 3
                IndexText.hasWordStart(authors, w) -> 2
                terms.wordBits[wi].let { bits -> (0 until ns).any { bits.get(subs[it]) } || (0 until nb).any { bits.get(shelves[it]) } } -> 1
                else -> return -1
            }
            total += score
        }
        val joined = words.joinToString(" ")
        // The title starts with the text: in whole words (+6), or, for several words, with the last one still being typed (+3); a single word that
        // merely starts the first word of a title ("verne" in "Verner's Pride") is not a title match.
        if (title == joined) total += 12
        else if (title.startsWith("$joined ")) total += 6
        else if (words.size > 1 && title.startsWith(joined)) total += 3
        return total
    }

    companion object {
        const val PAGE = 25
        private const val MAX_RECORD = 200_000
        /** The most a subject match counts in the order (see [page]): the subject itself on a bookshelf and in a subject heading. */
        private const val RULE_CAP = 6

        private fun hasWord(norm: String, w: String): Boolean = norm == w || norm.startsWith("$w ") || norm.endsWith(" $w") || norm.contains(" $w ")

        private fun hasLanguage(langs: String, lang: String): Boolean {
            var from = 0
            while (from <= langs.length) {
                val e = langs.indexOf(',', from).let { if (it < 0) langs.length else it }
                if (e - from == lang.length && langs.regionMatches(from, lang, 0, lang.length)) return true
                from = e + 1
            }
            return false
        }

        /** When the index [file] was built and how many books it holds, from its header only (no check of the body); null when it is not an index. For the diagnostic page. */
        fun peek(file: File): Pair<Long, Int>? = try {
            if (!file.isFile || file.length() < IndexFormat.HEADER) null else {
                val h = ByteArray(IndexFormat.HEADER)
                FileInputStream(file).use { f -> var off = 0; while (off < h.size) { val r = f.read(h, off, h.size - off); if (r < 0) break; off += r }; if (off < h.size) return null }
                val b = java.nio.ByteBuffer.wrap(h)
                val magic = ByteArray(4).also { b.get(it) }
                val version = b.getInt(); val builtAt = b.getLong(); val count = b.getInt()
                if (magic.contentEquals(IndexFormat.MAGIC) && version == IndexFormat.VERSION) builtAt to count else null
            }
        } catch (e: IOException) { null }

        /** Opens [file] and checks it end to end (header, size, checksum). Null when it is missing, of another version or damaged. */
        fun open(file: File): GutenbergIndex? = try {
            if (!file.isFile || file.length() < IndexFormat.HEADER) null else {
                val modified = file.lastModified()
                val h = ByteArray(IndexFormat.HEADER)
                FileInputStream(file).use { f ->
                    var off = 0
                    while (off < h.size) { val r = f.read(h, off, h.size - off); if (r < 0) break; off += r }
                    if (off < h.size) return null
                }
                val b = java.nio.ByteBuffer.wrap(h)
                val magic = ByteArray(4).also { b.get(it) }
                val version = b.getInt(); val builtAt = b.getLong(); val count = b.getInt(); val termCount = b.getInt()
                val termsOffset = b.getInt().toLong(); val bodyLength = b.getInt().toLong(); val crc = b.getInt()
                val ok = magic.contentEquals(IndexFormat.MAGIC) && version == IndexFormat.VERSION && count in 1..2_000_000 && termCount in 0..2_000_000 &&
                    bodyLength > 0 && file.length() == IndexFormat.HEADER + bodyLength && termsOffset in IndexFormat.HEADER..(IndexFormat.HEADER + bodyLength)
                if (!ok) null else {
                    val sum = CRC32()
                    BufferedInputStream(FileInputStream(file), 64 * 1024).use { f ->
                        f.skip(IndexFormat.HEADER.toLong())
                        val tmp = ByteArray(64 * 1024)
                        while (true) { val r = f.read(tmp); if (r < 0) break; sum.update(tmp, 0, r) }
                    }
                    if (sum.value.toInt() != crc) null else GutenbergIndex(file, builtAt, count, termCount, termsOffset, bodyLength, modified, crc)
                }
            }
        } catch (e: IOException) { null } catch (e: RuntimeException) { null }
    }
}

/**
 * What the table of terms says for one question: the weight of each term for the subject tile, and, for each typed word, the terms that contain it.
 * Read once per question (the table is about 1.5 MB); the strings are dropped as they are looked at.
 */
private class TermScan(
    val ruleWeights: IntArray?,
    val wordBits: List<BitSet>,
    val subjectBits: List<BitSet>,
    val excludeBits: List<BitSet>,
) {
    companion object {
        fun read(raf: RandomAccessFile, offset: Long, end: Long, termCount: Int, q: CatalogueQuery): TermScan {
            val rule = q.rule
            val weights = if (rule != null) IntArray(termCount) else null
            val wordBits = q.words.map { BitSet(termCount) }
            val subjectBits = q.subjectWords.map { BitSet(termCount) }
            val excludeBits = q.excludedSubjectWords.map { BitSet(termCount) }
            if (weights == null && wordBits.isEmpty() && subjectBits.isEmpty() && excludeBits.isEmpty()) return TermScan(null, wordBits, subjectBits, excludeBits)
            run {
                raf.seek(offset)
                val s = Seq(RafInput(raf), end - offset)
                var buf = ByteArray(512)
                for (i in 0 until termCount) {
                    val len = s.varint()
                    if (len <= 0 || len > IndexFormat.MAX_STRING + 8) throw IOException("corrupt index")
                    if (len > buf.size) buf = ByteArray(len)
                    s.read(buf, len)
                    val shelf = buf[0] == 'B'.code.toByte()
                    val text = String(buf, 1, len - 1, StandardCharsets.UTF_8)
                    if (weights != null) weights[i] = rule!!.weighTerm(shelf, text)
                    for ((k, w) in q.words.withIndex()) if (IndexText.hasWordStart(text, w)) wordBits[k].set(i)
                    if (!shelf) {
                        for ((k, w) in q.subjectWords.withIndex()) if (IndexText.hasWordStart(text, w)) subjectBits[k].set(i)
                        for ((k, w) in q.excludedSubjectWords.withIndex()) if (IndexText.hasWordStart(text, w)) excludeBits[k].set(i)
                    }
                }
            }
            return TermScan(weights, wordBits, subjectBits, excludeBits)
        }
    }
}

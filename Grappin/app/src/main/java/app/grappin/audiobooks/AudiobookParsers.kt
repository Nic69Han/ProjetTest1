package app.grappin.audiobooks

import app.grappin.explorer.ArchiveIds
import app.grappin.explorer.ArchiveQuery
import app.grappin.explorer.BookJson
import app.grappin.explorer.BookLanguages
import app.grappin.explorer.BookNames
import app.grappin.explorer.ExplorerQuery
import app.grappin.player.Library
import okhttp3.HttpUrl
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/**
 * The readings of one answer, with how many rows the answer itself had ([raw]): a page whose rows were partly dropped here (another language, no
 * title) is not mistaken for the last page of the list (see [AudiobookPager.complete]).
 */
class AudioHits(private val hits: List<AudioHit>, val raw: Int) : List<AudioHit> by hits {
    override fun equals(other: Any?): Boolean = hits == other
    override fun hashCode(): Int = hits.hashCode()
    override fun toString(): String = hits.toString()

    companion object {
        /** The rows the answer of [list] had (its own size for a plain list). */
        fun rawOf(list: List<AudioHit>): Int = (list as? AudioHits)?.raw ?: list.size
    }
}

/** What a list of readings can be sorted by. */
enum class AudioSort(val wire: String) { DOWNLOADS("downloads desc"), NEWEST("addeddate desc") }

/**
 * The searches for free readings (the audiobooks recorded by volunteers and kept on the Internet Archive). Only the typed text and the language
 * are sent, in the address; nothing else. Items that can only be borrowed, or that the Archive restricts, are excluded in the query and again
 * when the files are read (see [AudiobookParser.book]).
 */
object AudiobookQuery {
    const val COLLECTION = "librivoxaudio"

    /** The part of every query: audio of the volunteers' collection, never a borrowable or restricted item. */
    val BASE: String = "collection:$COLLECTION AND mediatype:audio AND ${ArchiveQuery.EXCLUDE_LENDING}"

    private fun lang(language: String) = BookLanguages.archiveSpellings(language).joinToString(" OR ")

    /** The query of a text search (title or author, every word) in [language]; null when no word is left to search. */
    fun search(query: String, language: String): String? {
        val t = ArchiveQuery.tokens(query).ifEmpty { return null }
        val w = t.joinToString(" AND ")
        return "(title:($w) OR creator:($w)) AND language:(${lang(language)}) AND $BASE"
    }

    /** The query of a subject (words of the Archive's own subject list) in [language]; null when nothing is left. */
    fun subject(subject: String, language: String): String? {
        val w = ArchiveQuery.subjectWords(subject)?.split(' ')?.filter { it.isNotEmpty() }?.joinToString(" AND ") ?: return null
        return "subject:($w) AND language:(${lang(language)}) AND $BASE"
    }

    /** Every reading in [language] (the home shelves: sorted by downloads or by newest). */
    fun home(language: String): String = "language:(${lang(language)}) AND $BASE"

    /** The readings of [ids] (the resolution of a remembered book), excluding what must not be offered. */
    fun byIdentifiers(ids: List<String>): String? {
        val ok = ids.filter(ArchiveIds::valid).distinct().ifEmpty { return null }
        return "identifier:(${ok.joinToString(" OR ")}) AND $BASE"
    }

    /** The request: [page] is 1-based. The fields asked are the ones [AudiobookParser.hits] reads. */
    fun url(q: String, rows: Int, page: Int, sort: AudioSort = AudioSort.DOWNLOADS): String =
        HttpUrl.Builder().scheme("https").host("archive.org").addPathSegments("advancedsearch.php")
            .addQueryParameter("q", q)
            .apply { listOf("identifier", "title", "creator", "language", "runtime", "downloads", "description").forEach { addQueryParameter("fl[]", it) } }
            .addQueryParameter("sort[]", sort.wire)
            .addQueryParameter("rows", rows.coerceIn(1, 200).toString()).addQueryParameter("page", page.coerceAtLeast(1).toString()).addQueryParameter("output", "json").build().toString()

    fun metadataUrl(id: String): String? = ArchiveQuery.metadataUrl(id)
}

/** The subjects of the Explorer's audio home. [words] are the Archive's own subject words (English whatever the language of the reading). */
enum class AudioSubject(val words: String) {
    NOVELS("fiction"), CRIME("crime mystery"), POETRY("poetry"), PHILOSOPHY("philosophy"), KIDS("children");
}

object AudiobookParser {
    private val READ_BY = Regex("""(?:read by|narrated by|reader:|lu par|le[ií]do por|lido por)\s+([^.,\n<]{2,60})""", RegexOption.IGNORE_CASE)
    private val TAGS = Regex("<[^>]*>")

    /** "17:42:08", "42:08" or "3722.5" (seconds) as seconds; null for anything else. */
    fun seconds(raw: String?): Long? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (':' in s) {
            val parts = s.split(':').map { it.trim().toDoubleOrNull() ?: return null }
            if (parts.size !in 2..3 || parts.any { it < 0 }) return null
            return parts.fold(0.0) { acc, p -> acc * 60 + p }.toLong()
        }
        return s.toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }?.toLong()
    }

    /** The reader named in a description or a field: "Read by Marc Dupont." -> "Marc Dupont". Null when nothing is said. */
    fun narrator(description: String?, vararg fields: String?): String? {
        fields.firstNotNullOfOrNull { it?.trim()?.takeIf { s -> s.isNotEmpty() && s.length <= 80 } }?.let { return it }
        val text = TAGS.replace(description.orEmpty(), " ").replace(Regex("\\s+"), " ")
        return READ_BY.find(text)?.groupValues?.get(1)?.trim()?.trimEnd(',', ';', ' ')?.takeIf { it.isNotEmpty() }
    }

    /** The readings of an advancedsearch answer. An error answer or a document that is not JSON is an [IOException] (the source failed). */
    fun hits(text: String): List<AudioHit> {
        val o = BookJson.root(text)
        if (o.has("error")) throw IOException("service error")
        val docs = o.optJSONObject("response")?.optJSONArray("docs") ?: throw IOException("no response")
        return AudioHits((0 until docs.length()).mapNotNull { i ->
            val d = docs.optJSONObject(i) ?: return@mapNotNull null
            val id = d.optString("identifier", "").takeIf(ArchiveIds::valid) ?: return@mapNotNull null
            val title = BookJson.strings(d, "title").firstOrNull()?.let(BookNames::title)?.ifEmpty { null } ?: return@mapNotNull null
            val description = BookJson.strings(d, "description").firstOrNull()
            AudioHit(
                id, title, BookNames.authors(BookJson.strings(d, "creator")), BookJson.strings(d, "language"),
                narrator(description), seconds(BookJson.strings(d, "runtime").firstOrNull()),
                downloads = (d.opt("downloads") as? Number)?.toLong() ?: BookJson.strings(d, "downloads").firstOrNull()?.toLongOrNull() ?: 0L,
            )
        }, docs.length())
    }

    /** The readings of a search in [language]: a hit whose language is known and is another one is dropped. */
    fun search(text: String, language: String): List<AudioHit> = hits(text).let { all -> AudioHits(all.filter { BookLanguages.matches(language, it.languages) }, AudioHits.rawOf(all)) }

    // ------------------------------------------------------------------------------------------------ the item's files

    /** The audio formats the Archive names for its MP3 files, from the one read first to the last resort. */
    val FORMATS: List<String> = listOf("64kbps mp3", "128kbps mp3", "vbr mp3", "mp3")

    // Whole words only ("_", "-", digits and "." separate them): a chapter named after "Isaacs" or "lilacs" is not a protected file.
    private val PROTECTED_NAME = Regex("""(?<![a-z])(lcp|acsm?|encrypted|encrypt|drm)(?![a-z])""", RegexOption.IGNORE_CASE)
    private val BITRATE_TAIL = Regex("""[_-]?(64|128|32|96|192)\s?kb(ps)?$""", RegexOption.IGNORE_CASE)

    private fun sizeOf(f: JSONObject): Long = (f.opt("size") as? Number)?.toLong() ?: (f.opt("size") as? String)?.trim()?.toLongOrNull() ?: 0L

    private fun trackOf(f: JSONObject): Int? = BookJson.strings(f, "track").firstOrNull()?.substringBefore('/')?.trim()?.toIntOrNull()

    private fun humanName(name: String): String =
        name.substringBeforeLast('.').substringAfterLast('/').replace(BITRATE_TAIL, "").replace('_', ' ').replace(Regex("\\s+"), " ").trim()

    /** The size the "Keep" button may show for [chapters] (the chosen ones, or all). */
    fun bytesOf(chapters: List<AudioChapter>): Long = chapters.sumOf { it.sizeBytes.coerceAtLeast(0) }

    /**
     * The reading described by an item's metadata (the answer of /metadata/<id>), or null when it must not be offered: dark, restricted, a borrowable
     * item, not audio, with no usable MP3. The chapters are the files of ONE MP3 format (the first of [FORMATS] the item has: the smaller derivative
     * is preferred), in the order of their track number then their name, with the durations the metadata gives. Chapter addresses are built here
     * from the item's identifier and the file name (https, archive.org/download/...): nothing is copied from the answer as an address.
     */
    fun book(metadata: String): Audiobook? {
        val o = try { JSONObject(metadata) } catch (e: JSONException) { throw IOException("malformed answer", e) }
        val m = o.optJSONObject("metadata") ?: return null
        val id = m.optString("identifier", "").takeIf(ArchiveIds::valid) ?: return null
        if (o.optBoolean("is_dark", false)) return null
        if (BookJson.strings(m, "access-restricted-item").any { it.equals("true", true) }) return null
        val collections = BookJson.strings(m, "collection").map { it.lowercase() }
        if (collections.any { it in ArchiveQuery.LENDING_COLLECTIONS }) return null
        val media = BookJson.strings(m, "mediatype").firstOrNull()
        if (media != null && !media.equals("audio", true)) return null
        val title = BookJson.strings(m, "title").firstOrNull()?.let(BookNames::title)?.ifEmpty { null } ?: return null
        val files = o.optJSONArray("files") ?: return null
        val usable = (0 until files.length()).mapNotNull { files.optJSONObject(it) }.filter { f ->
            val name = f.optString("name", "")
            name.lowercase().endsWith(".mp3") && !PROTECTED_NAME.containsMatchIn(name) && !name.startsWith("__ia") &&
                name.split('/').none { it.isEmpty() || it == "." || it == ".." } && !f.optString("private", "").equals("true", true) && f.opt("private") != true
        }
        val format = FORMATS.firstOrNull { want -> usable.any { it.optString("format", "").trim().lowercase() == want } } ?: return null
        val picked = usable.filter { it.optString("format", "").trim().lowercase() == format }
        val ordered = picked.sortedWith(compareBy<JSONObject>({ trackOf(it) ?: Int.MAX_VALUE }, { NaturalOrder.key(it.optString("name", "")) }))
        val chapters = ordered.mapIndexedNotNull { i, f ->
            val name = f.getString("name")
            val url = HttpUrl.Builder().scheme("https").host("archive.org").addPathSegment("download").addPathSegment(id).addPathSegments(name).build().toString()
            val t = BookJson.strings(f, "title").firstOrNull()?.let(BookNames::title)?.takeIf { it.isNotEmpty() } ?: humanName(name).ifEmpty { "${i + 1}" }
            AudioChapter(i + 1, t, url, name.substringAfterLast('/'), seconds(BookJson.strings(f, "length").firstOrNull()) ?: 0L, sizeOf(f))
        }.ifEmpty { return null }
        val authors = BookNames.authors(BookJson.strings(m, "creator"))
        val description = BookJson.strings(m, "description").firstOrNull()
        val language = BookJson.strings(m, "language").firstNotNullOfOrNull { BookLanguages.code(it) }
        return Audiobook(id, title, authors, narrator(description, BookJson.strings(m, "narrator").firstOrNull(), BookJson.strings(m, "reader").firstOrNull()), language, chapters)
    }
}

/** A name order that puts "ch2" before "ch10". */
object NaturalOrder {
    private val NUM = Regex("""\d+""")

    /** A key that sorts like a person reads: runs of digits padded to the same width. */
    fun key(name: String): String = NUM.replace(name.lowercase()) { it.value.padStart(12, '0') }
}

/** Several readings of the same work grouped, so that the list shows each work once and the page offers the readers. */
object AudiobookVersions {
    /** The key of a work: its title (without a "(version 2)" tail) and first author, accents and case ignored. */
    fun keyOf(h: AudioHit): String {
        val title = Library.normalize(h.title.replace(Regex("""\s*[(\[]\s*(version|ver\.?|vers\.?|v)\s*\d+\s*[)\]]""", RegexOption.IGNORE_CASE), ""))
        return title + "|" + Library.normalize(h.author.orEmpty())
    }

    /** [hits] grouped by work, in the order of their first reading; inside a work the most downloaded reading is first. */
    fun group(hits: List<AudioHit>): List<AudioWork> {
        val map = LinkedHashMap<String, MutableList<AudioHit>>()
        for (h in hits) map.getOrPut(keyOf(h)) { mutableListOf() }.add(h)
        return map.map { (k, v) -> AudioWork(k, v.sortedByDescending { it.downloads }.distinctBy { it.id }) }
    }

    /** The label of one reading in the picker: "French · Marc Dupont", the reader or else the length. */
    fun label(h: AudioHit, languageName: String?): String =
        listOfNotNull(languageName?.takeIf { it.isNotBlank() }, h.narrator ?: AudiobookFormat.length(h.durationSec)).joinToString(" · ")
}

/** "Also as an audiobook": whether a reading is the one of a given book (same title, and the author when both are known). */
object AudiobookMatch {
    /** True when [hit] reads the book [title] by [author]: the same words in the title (a reading may add "Vol. 1" or a subtitle), the same author name when both have one. */
    fun reads(hit: AudioHit, title: String, author: String?): Boolean {
        val t = Library.normalize(title)
        val h = Library.normalize(hit.title)
        if (t.isEmpty() || h.isEmpty() || !(h == t || h.startsWith("$t ") || t.startsWith("$h "))) return false
        val a = Library.normalize(author.orEmpty())
        val b = Library.normalize(hit.author.orEmpty())
        return a.isEmpty() || b.isEmpty() || a == b || a.split(' ').last() == b.split(' ').last()
    }
}

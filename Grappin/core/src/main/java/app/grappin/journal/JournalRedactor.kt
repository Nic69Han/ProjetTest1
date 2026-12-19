package app.grappin.journal

/**
 * Everything that enters the journal goes through here first, so that nothing identifying is ever kept: a link is reduced to its domain name
 * (no scheme, path, query, credentials or port), a file to its extension, and free text loses its quoted strings, e-mail addresses, addresses of
 * the network, tokens, paths and long numbers. Pure and cheap: a few regular expressions on a short text.
 */
object JournalRedactor {
    const val MAX_MESSAGE = 160
    private const val MAX_INPUT = 400

    private val SECOND_LEVEL = setOf("co", "com", "org", "net", "gov", "edu", "ac", "or", "ne", "go")
    private val IPV4_WHOLE = Regex("""(?:\d{1,3}\.){3}\d{1,3}""")

    private val QUOTED = Regex("""["“”«][^"“”«»\n]{0,200}["“”»]|(?<![\p{L}\p{N}])['‘][^'‘’\n]{1,200}['’](?![\p{L}\p{N}])""")
    // A quote left open (a message cut short, a title with a stray quote): everything after it is text.
    private val UNCLOSED = Regex("""["“”«»][^\n]*""")
    private const val EXT = "mp3|m4a|aac|ogg|opus|flac|wav|wma|mp4|mkv|webm|avi|mov|m4v|jpg|jpeg|png|webp|gif|heic|pdf|epub|cbz|cbr|fb2|mobi|azw3|docx?|xlsx?|pptx?|txt|zip|rar|7z|tar|gz|apk|torrent|lrc|srt|vtt"
    // Links without "//" that carry content in their body (a magnet names the file, a mailto the person, a data: the bytes).
    private val OPAQUE_URI = Regex("""(?i)\b(?:magnet|mailto|data|tel|sms|javascript|geo|urn|intent|market):[^\s"'<>)\]]+""")
    // A file link may hold spaces: up to its extension when it has one, else to the end of the line.
    private val FILE_URI = Regex("""(?i)\bfile:/{1,3}(?:[^\n"'<>]*?\.(?:$EXT)\b|[^\n"'<>]*)""")
    private val USERINFO = Regex("""(?<![\p{L}\p{N}])[^\s/@:"'<>()\[\]]+:[^\s/@"'<>()\[\]]+@(?=[\p{L}\p{N}\[])""")
    private val JWT = Regex("""\beyJ[A-Za-z0-9_\-]{4,}\.[A-Za-z0-9_\-]{4,}(?:\.[A-Za-z0-9_\-]*)?""")
    private val COOKIE_HEADER = Regex("""(?i)\b(set-cookie|cookie)(\s*[:=]\s*)[^\n]*""")
    // "a=1; b=2" (cookies) and "a=1&b=2" (a query string on its own): every value goes.
    private val PAIRS = Regex("""(?:[A-Za-z0-9_.\-]+=[^\s;&]*\s*[;&]\s*)+[A-Za-z0-9_.\-]+=[^\s;&]*""")
    private val PERCENT = Regex("""\S*(?:%[0-9A-Fa-f]{2}\S*){2,}""")
    // A host name with sub-domains on its own ("api.cdn.example.com"): its registered name only. Lower-case last label, so class names stay.
    private val BARE_HOST = Regex("""(?<![\p{L}\p{N}@.\-_/])(?:[a-z0-9](?:[a-z0-9\-]*[a-z0-9])?\.){2,}[a-z]{2,24}(?::\d{1,5})?(?![\p{L}\p{N}.\-_(])""")
    private val UNC_PATH = Regex("""\\\\[^\s\\]+\\[^\n:]*""")
    private val RELATIVE_PATH = Regex("""(?<![\p{L}\p{N}/\[])[^\s/\[\]]+(?:/[^/\n:\]]+){2,}""")
    // An identifier mixing upper case, lower case and digits (a video id, a key): not a class name (those come with a dot).
    private val MIXED_ID = Regex("""(?<![A-Za-z0-9_\-.])(?=[A-Za-z0-9_\-]*\d)(?=[A-Za-z0-9_\-]*[a-z])(?=[A-Za-z0-9_\-]*[A-Z])[A-Za-z0-9_\-]{10,64}(?![A-Za-z0-9_\-.])""")
    // Words in another script, emoji or direction marks (titles, names): the separators of the journal's own lines stay.
    private val NON_ASCII = Regex("""\S*[^\x00-\x7F·…→\s]\S*(?:\s+\S*[^\x00-\x7F·…→\s]\S*)*""")
    private val SCHEME_URL = Regex("""(?i)\b[a-z][a-z0-9+.\-]{1,15}://[^\s"'<>)\]]*""")
    private val WWW_URL = Regex("""(?i)\bwww\.[^\s"'<>)\]]+""")
    private val HOST_PATH = Regex("""(?i)(?<![\p{L}\p{N}@.])(?:[\p{L}\p{N}\-]+\.)+[\p{L}]{2,24}(?::\d{1,5})?[/?#][^\s"'<>)\]]*""")
    private val EMAIL = Regex("""[\p{L}\p{N}._%+\-]+@[\p{L}\p{N}.\-]+\.[\p{L}]{2,}""")
    private val HEX = "[0-9a-fA-F]{1,4}"
    private val IPV6_FULL = Regex("""(?<![\p{L}\p{N}:])(?:$HEX:){7}$HEX(?![\p{L}\p{N}])""")
    private val IPV6_SHORT = Regex("""(?<![\p{L}\p{N}:])(?:$HEX(?::$HEX){0,6}::(?:$HEX(?::$HEX){0,6})?|::$HEX(?::$HEX){0,6})(?![\p{L}\p{N}:])""")
    private val IPV4 = Regex("""(?<![\d.])(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)(?::\d{1,5})?(?![\d])""")
    private val SECRET_PAIR = Regex("""(?i)\b(token|key|apikey|secret|password|passwd|pwd|auth|authorization|cookie|session|sid|signature|sig)\b(\s*[:=]\s*)\S+""")
    private val BEARER = Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9\-._~+/]{6,}=*""")
    private val UNIX_PATH = Regex("""(?<![\p{L}\p{N}.:/])(?:/[^/\n:]+){2,}/?""")
    private val WINDOWS_PATH = Regex("""(?i)\b[a-z]:\\[^\n:]*""")
    private val FILE_NAME = Regex("""(?i)[^\s/\\]+\.(?:$EXT)\b""")
    private val LONG_RUN = Regex("""[A-Za-z0-9_\-+/=]{24,}""")
    private val PHONE = Regex("""\+?\d(?:[ .\-]?\d){9,}""")
    private val LONG_DIGITS = Regex("""\d{6,}""")
    // A dotted version: a dated one ("2026.11.24", "2026.11.24.232653": a year 20xx, a month, a day, a build) or a short one ("1.0.0", two to four numbers
    // of up to four digits, fewer than ten digits in all: "555.123.4567" or "0612.3456.78" is a phone number, not a version). Valid addresses (IPv4) are
    // already "[ip]" here. Tried first, on the same places as the phone number and the long digits.
    private val DATED_VERSION = Regex("""(?<![\d.])20\d{2}\.(?:0?[1-9]|1[0-2])\.(?:0?[1-9]|[12]\d|3[01])(?:\.\d{1,6})?(?!\d|\.\d)""")
    private val SHORT_VERSION = Regex("""(?<![\d.])\d{1,4}(?:\.\d{1,4}){1,3}(?!\d|\.\d)""")
    private val NUMBERS = Regex("""(?<dated>${DATED_VERSION.pattern})|(?<short>${SHORT_VERSION.pattern})|(?<phone>${PHONE.pattern})|(?<digits>${LONG_DIGITS.pattern})""")
    private val SPACES = Regex("""\s+""")
    // The app's own version, as the journal prints it ("1.0.0-beta.8+debug.f4a6c21"): the git short sha is a build tag, not an identifier of the person, and
    // would otherwise be cut up by the rules for ids and numbers. Only this exact shape: three numbers of at most three digits (never ten digits, so never a
    // phone number), an alpha / beta / rc pre-release and/or a debug tag of 7 to 12 hex characters with a letter, or 7 to 9 digits (ten digits or more
    // would be a phone number, left to the rules below).
    private val APP_VERSION = Regex("""(?<![\p{L}\p{N}._\-+])\d{1,3}\.\d{1,3}\.\d{1,3}(?:-(?:alpha|beta|rc)\.\d{1,3})?(?:\+debug(?:\.(?:(?=[0-9a-f]{0,11}[a-f])[0-9a-f]{7,12}|\d{7,9}))?)?(?![\p{L}\p{N}_\-+]|\.\d)""")
    private const val MARK_OPEN = '\u0001'
    private const val MARK_CLOSE = '\u0002'
    private val MARKED = Regex("\u0001(\\d{1,3})\u0002")

    /** The domain name of [raw] (a link or a host name), at most the registered name: "www.example.co.uk/a?b" gives "example.co.uk". */
    fun domain(raw: String?): String {
        var s = raw?.trim().orEmpty()
        s = s.substringAfter("://", s).substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        if (s.startsWith("[")) return "[ip]"
        s = s.substringBefore(':').trimEnd('.').lowercase()
        if (s.isEmpty()) return "[host]"
        if (IPV4_WHOLE.matches(s)) return "[ip]"
        if (!s.contains('.') || s.endsWith(".local") || s.endsWith(".lan") || s.endsWith(".internal") || s.endsWith(".home")) return "[local]"
        val labels = s.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return labels.joinToString(".")
        val tld = labels.last()
        val take = if (tld.length == 2 && labels[labels.size - 2] in SECOND_LEVEL && labels.size >= 3) 3 else 2
        return labels.takeLast(take).joinToString(".")
    }

    /** A file reduced to its extension ("[file].mp3"), or "[file]" when it has none. */
    fun fileRef(name: String?): String {
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) "[file].$ext" else "[file]"
    }

    /** Free text made safe: see the class comment. Never longer than [MAX_MESSAGE] characters, one line. */
    fun text(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        var s = if (raw.length > MAX_INPUT) raw.substring(0, MAX_INPUT) else raw
        // Versions with a tag are set aside under a marker and put back at the end (only if the text around them was kept).
        val versions = ArrayList<String>()
        s = APP_VERSION.replace(s) { m ->
            if (m.value.indexOf('-') < 0 && m.value.indexOf('+') < 0) m.value // a plain "1.0.0" is already kept by the numbers rule below
            else { versions += m.value; "$MARK_OPEN${versions.size - 1}$MARK_CLOSE" }
        }
        s = QUOTED.replace(s, "[text]")
        s = UNCLOSED.replace(s, "[text]")
        s = OPAQUE_URI.replace(s, "[link]")
        s = FILE_URI.replace(s, "[file]")
        s = SCHEME_URL.replace(s) { m ->
            val scheme = m.value.substringBefore("://").lowercase()
            if (scheme in LOCAL_SCHEMES) "[file]" else domain(m.value)
        }
        s = USERINFO.replace(s, "")
        s = WWW_URL.replace(s) { domain(it.value) }
        s = HOST_PATH.replace(s) { domain(it.value) }
        s = EMAIL.replace(s, "[email]")
        s = BARE_HOST.replace(s) { domain(it.value) }
        s = IPV6_FULL.replace(s, "[ip]")
        s = IPV6_SHORT.replace(s, "[ip]")
        s = IPV4.replace(s, "[ip]")
        s = JWT.replace(s, "[token]")
        s = BEARER.replace(s) { "${it.groupValues[1]} [token]" }
        s = COOKIE_HEADER.replace(s) { "${it.groupValues[1]}${it.groupValues[2]}[token]" }
        s = SECRET_PAIR.replace(s) { "${it.groupValues[1]}${it.groupValues[2]}[token]" }
        s = PAIRS.replace(s, "[token]")
        s = PERCENT.replace(s, "[text]")
        s = UNC_PATH.replace(s, "[file]")
        s = WINDOWS_PATH.replace(s, "[file]")
        s = UNIX_PATH.replace(s, "[file]")
        s = RELATIVE_PATH.replace(s, "[file]")
        s = FILE_NAME.replace(s) { m -> "[file]." + m.value.substringAfterLast('.').lowercase() }
        s = LONG_RUN.replace(s) { m -> if (m.value.any { it.isDigit() } || m.value.length >= 40) "[token]" else m.value }
        s = MIXED_ID.replace(s, "[token]")
        s = NUMBERS.replace(s) { m -> if (m.groups["dated"] != null || (m.groups["short"] != null && m.value.count(Char::isDigit) < 10)) m.value else "[n]" }
        s = NON_ASCII.replace(s, "[text]")
        s = MARKED.replace(s) { versions.getOrNull(it.groupValues[1].toInt()) ?: "" }
        s = s.replace(MARK_OPEN.toString(), "").replace(MARK_CLOSE.toString(), "")
        s = SPACES.replace(s, " ").trim()
        return if (s.length > MAX_MESSAGE) s.substring(0, MAX_MESSAGE - 1) + "…" else s
    }

    /** The class and the redacted message of a failure: "SocketTimeoutException · timeout". */
    fun failure(t: Throwable): String {
        val name = t.javaClass.simpleName.ifEmpty { "error" }.take(40)
        val msg = text(t.message)
        return if (msg.isEmpty()) name else "$name · $msg"
    }

    private val LOCAL_SCHEMES = setOf("content", "file", "android.resource", "data", "blob", "jar")
}

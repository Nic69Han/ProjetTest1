package app.grappin.phone

/**
 * What the phone scan leaves out and how it names folders. Everything works on the MediaStore RELATIVE_PATH ("DCIM/Camera/") and the
 * file name, case-insensitively. Pure, unit-tested.
 */
object PhoneRules {
    /** Download/Grappin is the Grappin library: the phone scan never lists it (it would be listed twice). */
    const val GRAPPIN_BASE = "Download/Grappin"

    fun segments(relativePath: String): List<String> = relativePath.split('/').filter { it.isNotBlank() }

    fun isGrappinFolder(relativePath: String): Boolean {
        val p = relativePath.trim('/')
        return p.equals(GRAPPIN_BASE, ignoreCase = true) || p.startsWith("$GRAPPIN_BASE/", ignoreCase = true)
    }

    /**
     * The folder a file is counted and switched under on the Sources page: its first folder ("Music", "WhatsApp"), two levels for the
     * folders that hold many (DCIM/Camera, Pictures/Screenshots, Movies/Clips) and the app folder for Android/media/<app>.
     */
    fun folderKey(relativePath: String): String {
        val s = segments(relativePath)
        if (s.isEmpty()) return ""
        val first = s[0].lowercase()
        return when {
            first in TWO_LEVELS && s.size >= 2 -> s[0] + "/" + s[1]
            first == "android" && s.size >= 3 && s[1].equals("media", ignoreCase = true) -> s[0] + "/" + s[1] + "/" + s[2]
            else -> s[0]
        }
    }

    /** The last folder of the path ("Camera", "Music"...): the group a phone file is listed under (its album-like folder). */
    fun groupOf(relativePath: String): String = segments(relativePath).lastOrNull().orEmpty()

    private val TWO_LEVELS = setOf("dcim", "pictures", "movies")
    private val CHAT_APPS = listOf("whatsapp", "telegram", "signal", "messenger", "viber")
    /** Whole folder names of recorders ("Recordings" is Android's standard folder; an album "Live Recordings" is not one). */
    private val RECORDER_NAMES = setOf("recording", "recordings", "call", "calls", "recorder")
    /** Distinctive parts of recorder folder names. */
    private val RECORDERS = listOf("voice recorder", "voicerecorder", "voice notes", "voicenotes", "voice memo", "voicememo", "sound recorder", "soundrecorder", "call record", "callrecord")
    private val SYSTEM_SOUNDS = setOf("ringtones", "notifications", "alarms", "ui")

    private fun anySegment(path: String, f: (String) -> Boolean) = segments(path).any { f(it.lowercase()) }

    /** A chat app's folder (WhatsApp, Telegram...): what people receive, not what they collect. */
    fun isChatFolder(path: String): Boolean = anySegment(path) { s -> CHAT_APPS.any { it in s } }

    /** A recorder's folder (Recordings, Voice Recorder, call recordings...) that is not the screen recorder's. */
    fun isRecorderFolder(path: String): Boolean = anySegment(path) { s -> "screen" !in s && (s in RECORDER_NAMES || RECORDERS.any { it in s }) }

    fun isSystemSoundFolder(path: String): Boolean = anySegment(path) { it in SYSTEM_SOUNDS }

    /**
     * The folders left out by default for this kind when the person did not choose: chat apps for everything, the recorders and the system
     * sounds for the music. [kind] null: any kind (what the Sources page shows for a folder).
     */
    fun defaultExcluded(path: String, kind: PhoneKind?): Boolean =
        isChatFolder(path) || ((kind == null || kind == PhoneKind.AUDIO) && (isRecorderFolder(path) || isSystemSoundFolder(path)))

    /** Never listed, whatever the person chose: hidden and cache folders, thumbnails, Android/data, trash. */
    fun alwaysExcluded(path: String): Boolean {
        val s = segments(path)
        if (s.size >= 2 && s[0].equals("android", ignoreCase = true) && s[1].equals("data", ignoreCase = true)) return true
        return s.any { seg ->
            val l = seg.lowercase()
            l.startsWith(".") || l == "thumbnails" || l == "thumbnail" || l == "thumbs" || l == ".thumbnails" || l == "cache" || l == "trash"
        }
    }

    fun isScreenRecording(path: String, name: String): Boolean {
        val n = name.lowercase()
        return anySegment(path) { "screen record" in it || "screenrecord" in it || "screen_record" in it || "screen-record" in it } ||
            n.startsWith("screenrecord") || n.startsWith("screen_record") || n.startsWith("screen-record") || n.startsWith("screen record")
    }

    fun isScreenshot(path: String, name: String): Boolean {
        val n = name.lowercase()
        return anySegment(path) { "screenshot" in it || "screen shot" in it || "screen_shot" in it || "screencap" in it } ||
            n.startsWith("screenshot") || n.startsWith("screen_shot") || n.startsWith("screen shot") || n.startsWith("screencap")
    }

    fun isSticker(path: String, name: String): Boolean = anySegment(path) { "sticker" in it } || "sticker" in name.lowercase()
}

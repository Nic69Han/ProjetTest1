package app.grappin.phone

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import app.grappin.player.MediaAccess

/** Reads every row of one MediaStore collection outside Download/Grappin. Blocking. Faked in the tests. */
fun interface PhoneSource {
    fun query(kind: PhoneKind): List<PhoneRow>
}

/**
 * The phone-wide scan: Audio, Video and Images of the whole storage (every volume), filtered by [PhoneFilter]. Only the kinds the person
 * switched on AND the permission allows are read. The result is kept while MediaStore's generation number and the settings do not change,
 * so a rescan after a download, a tab switch or a resume costs nothing when no media changed. Blocking: call off the main thread.
 */
class PhoneScanner(
    private val access: () -> MediaAccess,
    private val source: PhoneSource,
    /** MediaStore's change counter (API 30+): -1 when unknown (nothing is cached then). */
    private val generation: () -> Long = { -1L },
) {
    constructor(ctx: Context) : this(
        { MediaAccess.current(ctx) }, MediaStorePhoneSource(ctx.contentResolver),
        { generationOf(ctx) },
    )

    private companion object {
        fun generationOf(ctx: Context): Long = try { MediaStore.getGeneration(ctx, MediaStore.VOLUME_EXTERNAL) } catch (e: Exception) { -1L }
    }

    private data class Key(val sources: PhoneSources, val access: MediaAccess, val generation: Long)
    @Volatile private var cached: Pair<Key, PhoneScanResult>? = null

    /** The kinds that are on but whose permission is missing. */
    fun missingPermission(s: PhoneSources, a: MediaAccess = access()): Set<PhoneKind> = PhoneKind.entries.filterTo(LinkedHashSet()) { s.enabled(it) && !a.allows(it) }

    fun scan(s: PhoneSources): PhoneScanResult {
        if (!s.any) return PhoneScanResult.EMPTY
        val a = access()
        val key = Key(s, a, generation())
        cached?.let { (k, r) -> if (key.generation >= 0 && k == key) return r }
        val rows = ArrayList<PhoneRow>()
        for (k in PhoneKind.entries) if (s.enabled(k) && a.allows(k)) rows += runCatching { source.query(k) }.onFailure { e -> app.grappin.journal.JournalEvents.libraryError("Phone scan", e) }.getOrDefault(emptyList())
        val result = PhoneScanLogic.evaluate(rows, s, missingPermission(s, a))
        cached = key to result
        return result
    }

    /** Forgets the cached result (the next scan reads MediaStore again). */
    fun invalidate() { cached = null }
}

/** The real source: MediaStore's Audio, Video and Images collections, every file outside Download/Grappin. */
class MediaStorePhoneSource(private val resolver: ContentResolver) : PhoneSource {
    override fun query(kind: PhoneKind): List<PhoneRow> {
        val base = baseUri(kind)
        val out = ArrayList<PhoneRow>()
        val cols = ArrayList<String>().apply {
            add(MediaStore.MediaColumns._ID); add(MediaStore.MediaColumns.DISPLAY_NAME); add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.RELATIVE_PATH); add(MediaStore.MediaColumns.SIZE); add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_MODIFIED); add(MediaStore.MediaColumns.YEAR)
            when (kind) {
                PhoneKind.AUDIO -> {
                    add(MediaStore.MediaColumns.DURATION); add(MediaStore.MediaColumns.ARTIST); add(MediaStore.MediaColumns.ALBUM); add(MediaStore.MediaColumns.ALBUM_ARTIST)
                    add(MediaStore.Audio.AudioColumns.IS_MUSIC); add(MediaStore.Audio.AudioColumns.IS_PODCAST); add(MediaStore.Audio.AudioColumns.IS_RINGTONE)
                    add(MediaStore.Audio.AudioColumns.IS_NOTIFICATION); add(MediaStore.Audio.AudioColumns.IS_ALARM); add(MediaStore.Audio.AudioColumns.IS_AUDIOBOOK)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(MediaStore.Audio.AudioColumns.IS_RECORDING)
                }
                PhoneKind.VIDEO -> {
                    add(MediaStore.MediaColumns.DURATION); add(MediaStore.MediaColumns.WIDTH); add(MediaStore.MediaColumns.HEIGHT); add(MediaStore.MediaColumns.DATE_TAKEN)
                    add(MediaStore.MediaColumns.ARTIST); add(MediaStore.MediaColumns.ALBUM)
                }
                PhoneKind.IMAGE -> { add(MediaStore.MediaColumns.WIDTH); add(MediaStore.MediaColumns.HEIGHT); add(MediaStore.MediaColumns.DATE_TAKEN) }
            }
        }
        // Everything but Download/Grappin (LIKE ignores the case, as the storage does); a row without a path is kept (old volumes).
        val selection = "(${MediaStore.MediaColumns.RELATIVE_PATH} IS NULL OR ${MediaStore.MediaColumns.RELATIVE_PATH} NOT LIKE ?)"
        resolver.query(base, cols.toTypedArray(), selection, arrayOf("${PhoneRules.GRAPPIN_BASE}/%"), null)?.use { cur ->
            val ix = HashMap<String, Int>().also { m -> for (n in cols) m[n] = cur.getColumnIndex(n) }
            while (cur.moveToNext()) {
                val id = cur.long(ix, MediaStore.MediaColumns._ID)
                val name = cur.str(ix, MediaStore.MediaColumns.DISPLAY_NAME) ?: continue
                val takenMs = cur.long(ix, MediaStore.MediaColumns.DATE_TAKEN)
                val added = cur.long(ix, MediaStore.MediaColumns.DATE_ADDED)
                out += PhoneRow(
                    id = id, kind = kind, name = name, mime = cur.str(ix, MediaStore.MediaColumns.MIME_TYPE),
                    relativePath = cur.str(ix, MediaStore.MediaColumns.RELATIVE_PATH).orEmpty(),
                    sizeBytes = cur.long(ix, MediaStore.MediaColumns.SIZE), durationMs = cur.long(ix, MediaStore.MediaColumns.DURATION),
                    width = cur.long(ix, MediaStore.MediaColumns.WIDTH).toInt(), height = cur.long(ix, MediaStore.MediaColumns.HEIGHT).toInt(),
                    // A photo or a video is dated by when it was taken (a copy keeps its date); a track by when it arrived.
                    addedSeconds = if (kind != PhoneKind.AUDIO && takenMs > 0) takenMs / 1000 else added,
                    modifiedSeconds = cur.long(ix, MediaStore.MediaColumns.DATE_MODIFIED),
                    artist = cur.str(ix, MediaStore.MediaColumns.ARTIST), album = cur.str(ix, MediaStore.MediaColumns.ALBUM),
                    albumArtist = cur.str(ix, MediaStore.MediaColumns.ALBUM_ARTIST),
                    uri = ContentUris.withAppendedId(base, id).toString(),
                    isMusic = cur.long(ix, MediaStore.Audio.AudioColumns.IS_MUSIC) != 0L, isPodcast = cur.long(ix, MediaStore.Audio.AudioColumns.IS_PODCAST) != 0L,
                    isRingtone = cur.long(ix, MediaStore.Audio.AudioColumns.IS_RINGTONE) != 0L, isNotification = cur.long(ix, MediaStore.Audio.AudioColumns.IS_NOTIFICATION) != 0L,
                    isAlarm = cur.long(ix, MediaStore.Audio.AudioColumns.IS_ALARM) != 0L, isAudiobook = cur.long(ix, MediaStore.Audio.AudioColumns.IS_AUDIOBOOK) != 0L,
                    isRecording = cur.long(ix, MediaStore.Audio.AudioColumns.IS_RECORDING) != 0L,
                    year = if (kind == PhoneKind.AUDIO) cur.long(ix, MediaStore.MediaColumns.YEAR).toInt() else 0, takenMs = takenMs,
                )
            }
        }
        return out
    }

    private fun Cursor.str(ix: Map<String, Int>, col: String): String? = ix[col]?.takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }
    private fun Cursor.long(ix: Map<String, Int>, col: String): Long = ix[col]?.takeIf { it >= 0 && !isNull(it) }?.let { getLong(it) } ?: 0L

    private fun baseUri(k: PhoneKind): Uri = when (k) {
        PhoneKind.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        PhoneKind.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        PhoneKind.IMAGE -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    }
}

/**
 * Tells when the media of the phone change (a new photo, a deleted track): [onChange] is called on the main thread for every change the
 * system reports; the caller debounces. Register while a source is on, unregister otherwise.
 */
class PhoneMediaWatcher(private val resolver: ContentResolver, private val onChange: () -> Unit) {
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = onChange()
        override fun onChange(selfChange: Boolean, uri: Uri?) = onChange()
    }
    private var registered = false

    @Synchronized fun start() {
        if (registered) return
        for (k in PhoneKind.entries) {
            val u = when (k) {
                PhoneKind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                PhoneKind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                PhoneKind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            runCatching { resolver.registerContentObserver(u, true, observer) }
        }
        registered = true
    }

    @Synchronized fun stop() {
        if (!registered) return
        runCatching { resolver.unregisterContentObserver(observer) }
        registered = false
    }
}

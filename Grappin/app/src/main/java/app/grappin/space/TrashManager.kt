package app.grappin.space

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore

/** Where a file stands in MediaStore. */
sealed interface FileState {
    /** On the phone, not trashed. [owned]: Grappin created it (it can trash and restore it without asking). */
    data class Present(val owned: Boolean) : FileState
    /** In Android's trash until [expiresAt] (epoch millis, 0 = unknown). */
    data class Trashed(val owned: Boolean, val expiresAt: Long) : FileState
    /** Not in MediaStore any more (deleted, or the trash retention ran out). Only reported when the query itself worked. */
    data object Gone : FileState
    /** The query failed: nothing is known, so nothing is changed. */
    data object Unknown : FileState
}

/**
 * The only place that talks to MediaStore's trash. A request for [MediaStore.createTrashRequest] returns a PendingIntent the UI
 * launches with an ActivityResult launcher: Android shows its consent dialog for files the app does not own (and for the ones it
 * does, the same request is used so there is one path). Files Grappin created can also be trashed and restored without any dialog
 * ([trashOwned] / [restoreOwned]): that is what auto mode uses, because nobody is there to answer a dialog.
 * Locations that are not content:// URIs (paths saved by versions before Android 11) are never handled here.
 */
class TrashManager(private val context: Context) {
    private val resolver get() = context.contentResolver
    private val filesUri: Uri get() = MediaStore.Downloads.EXTERNAL_CONTENT_URI

    /** The MediaStore URI of a saved location, or null for a plain path or a foreign URI. */
    fun uriOf(location: String?): Uri? =
        location?.takeIf { it.startsWith("content://") }?.let { Uri.parse(it) }?.takeIf { it.authority == MediaStore.AUTHORITY }

    fun trashRequest(uris: Collection<Uri>): PendingIntent = MediaStore.createTrashRequest(resolver, uris, true)

    fun restoreRequest(uris: Collection<Uri>): PendingIntent = MediaStore.createTrashRequest(resolver, uris, false)

    /**
     * The consent request for deleting files for good ([MediaStore.createDeleteRequest]). Needed for files Grappin does not own, such as
     * the ones an earlier install saved: a plain delete on them fails (a RecoverableSecurityException at best).
     */
    fun deleteRequest(uris: Collection<Uri>): PendingIntent = MediaStore.createDeleteRequest(resolver, uris)

    /**
     * Of [uris], the files this app can see but does not own: changing or deleting them needs the system's consent dialog. Files it cannot
     * see at all are not listed (nothing can be asked for them). One batched query per 500. Blocking.
     */
    fun foreign(uris: Collection<Uri>): List<Uri> {
        val byId = uris.mapNotNull { u -> runCatching { ContentUris.parseId(u) }.getOrNull()?.let { it to u } }.toMap()
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val out = ArrayList<Uri>()
        for (chunk in byId.keys.chunked(500)) {
            val args = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns._ID} IN (${chunk.joinToString(",") { "?" }})")
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, chunk.map { it.toString() }.toTypedArray())
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            }
            runCatching {
                resolver.query(files, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.OWNER_PACKAGE_NAME), args, null)?.use { c ->
                    while (c.moveToNext()) {
                        val u = byId[c.getLong(0)] ?: continue
                        if (isForeign(c.getString(1), context.packageName)) out += u
                    }
                }
            }
        }
        return out
    }

    /** Present / trashed / gone for each URI, in one batched query per 500 (never one query per file). Blocking. */
    fun inspect(uris: Collection<Uri>): Map<Uri, FileState> {
        val out = HashMap<Uri, FileState>()
        val byId = uris.mapNotNull { u -> runCatching { ContentUris.parseId(u) }.getOrNull()?.let { it to u } }.toMap()
        val unknown = HashSet<Long>()
        for (chunk in byId.keys.chunked(500)) {
            val args = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns._ID} IN (${chunk.joinToString(",") { "?" }})")
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, chunk.map { it.toString() }.toTypedArray())
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            }
            val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_TRASHED, MediaStore.MediaColumns.DATE_EXPIRES, MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
            var answered = false
            runCatching {
                resolver.query(filesUri, proj, args, null)?.use { c ->
                    answered = true
                    while (c.moveToNext()) {
                        val uri = byId[c.getLong(0)] ?: continue
                        val owned = c.getString(3) == context.packageName
                        out[uri] = if (c.getInt(1) == 1) FileState.Trashed(owned, if (c.isNull(2)) 0L else c.getLong(2) * 1000) else FileState.Present(owned)
                    }
                }
            }
            // A failed query is not "gone": the files of that chunk are Unknown and nothing may be concluded from them.
            if (!answered) unknown += chunk
        }
        for ((id, u) in byId) out.putIfAbsent(u, if (id in unknown) FileState.Unknown else FileState.Gone)
        return out
    }

    /** Trashes the files Grappin owns without a dialog; returns the ones that are trashed now. */
    fun trashOwned(uris: Collection<Uri>): Set<Uri> = setTrashed(uris, true)

    /** Restores owned files from the trash without a dialog. */
    fun restoreOwned(uris: Collection<Uri>): Set<Uri> = setTrashed(uris, false)

    private fun setTrashed(uris: Collection<Uri>, trashed: Boolean): Set<Uri> {
        val done = HashSet<Uri>()
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0) }
        for (u in uris) if (runCatching { resolver.update(u, values, null, null) }.getOrDefault(0) > 0) done += u
        return done
    }

    /**
     * Every file of Downloads/Grappin that is on the phone (not trashed), by URI string, or null when the query failed.
     * One query for the whole list: this is what the "file is gone" check of the Done list compares with.
     */
    fun presentLocations(): Set<String>? = runCatching {
        val out = HashSet<String>()
        val base = Environment.DIRECTORY_DOWNLOADS + "/Grappin/"
        resolver.query(filesUri, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$base%"), null)?.use { c ->
            while (c.moveToNext()) out += ContentUris.withAppendedId(filesUri, c.getLong(0)).toString()
        } ?: return@runCatching null
        out
    }.getOrNull()

    companion object {
        /** A file the app did not create (or whose owner MediaStore does not know) cannot be written or deleted without consent. */
        fun isForeign(owner: String?, packageName: String): Boolean = owner != packageName
    }
}

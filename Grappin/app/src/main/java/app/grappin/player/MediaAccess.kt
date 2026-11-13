package app.grappin.player

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** The MediaStore collections the disk scan can read. [DOWNLOADS] holds the files this install owns; [AUDIO] and [VIDEO] need a media permission. */
enum class ScanCollection { DOWNLOADS, AUDIO, VIDEO }

/**
 * Which media permissions the app holds. Files saved by an earlier install are no longer owned by this one (Android 11+), so they are
 * only visible through the Audio and Video collections and only with the matching permission.
 */
data class MediaAccess(val audio: Boolean, val video: Boolean) {
    val any: Boolean get() = audio || video

    /** The collections to read: Downloads always (own files need no permission), Audio / Video when allowed. */
    fun collections(): List<ScanCollection> = buildList {
        add(ScanCollection.DOWNLOADS)
        if (audio) add(ScanCollection.AUDIO)
        if (video) add(ScanCollection.VIDEO)
    }

    companion object {
        val NONE = MediaAccess(audio = false, video = false)

        /** Android 13 split the storage permission by media type; before it, READ_EXTERNAL_STORAGE covers both. */
        fun of(sdk: Int, isGranted: (String) -> Boolean): MediaAccess =
            if (sdk >= Build.VERSION_CODES.TIRAMISU) MediaAccess(isGranted(Manifest.permission.READ_MEDIA_AUDIO), isGranted(Manifest.permission.READ_MEDIA_VIDEO))
            else isGranted(Manifest.permission.READ_EXTERNAL_STORAGE).let { MediaAccess(it, it) }

        /** The permissions to ask for on this Android version. */
        fun permissions(sdk: Int): Array<String> =
            if (sdk >= Build.VERSION_CODES.TIRAMISU) arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
            else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

        fun current(ctx: Context): MediaAccess =
            of(Build.VERSION.SDK_INT) { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }
}

/** What happened to a permission request. */
enum class RecoverOutcome {
    /** At least one media permission was given: the scan can read more. */
    GRANTED,
    /** Refused, but Android will still show the dialog next time. */
    DENIED,
    /** Refused and Android will not ask again: only the app's settings page can change it. */
    DENIED_PERMANENTLY;

    companion object {
        /** [results]: permission -> granted. [canAskAgain]: the system's "show rationale" answer, which is false for a permanent refusal. */
        fun of(results: Map<String, Boolean>, canAskAgain: (String) -> Boolean): RecoverOutcome = when {
            results.values.any { it } -> GRANTED
            results.isEmpty() -> DENIED // the request was interrupted: nothing was answered
            results.keys.any(canAskAgain) -> DENIED
            else -> DENIED_PERMANENTLY
        }
    }
}

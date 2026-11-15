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
data class MediaAccess(val audio: Boolean, val video: Boolean, val images: Boolean = false) {
    val any: Boolean get() = audio || video

    /** Whether the phone scan may read this kind. Photos may be a partial grant (Android 14 "selected photos only"): the scan then sees what was shared. */
    fun allows(kind: app.grappin.phone.PhoneKind): Boolean = when (kind) {
        app.grappin.phone.PhoneKind.AUDIO -> audio
        app.grappin.phone.PhoneKind.VIDEO -> video
        app.grappin.phone.PhoneKind.IMAGE -> images
    }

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
            if (sdk >= Build.VERSION_CODES.TIRAMISU) MediaAccess(
                isGranted(Manifest.permission.READ_MEDIA_AUDIO), isGranted(Manifest.permission.READ_MEDIA_VIDEO),
                // Android 14: "Select photos and videos" grants only READ_MEDIA_VISUAL_USER_SELECTED; the scan then lists what was shared.
                images = isGranted(Manifest.permission.READ_MEDIA_IMAGES) || (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && isGranted(VISUAL_USER_SELECTED)),
            )
            else isGranted(Manifest.permission.READ_EXTERNAL_STORAGE).let { MediaAccess(it, it, it) }

        const val VISUAL_USER_SELECTED = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"

        /**
         * The permissions that unlock [kinds] on this Android version: asked only when the person switches a source on. Photos also ask for
         * the "selected photos" permission on Android 14, which lets the person share only some of them.
         */
        fun permissionsFor(sdk: Int, kinds: Collection<app.grappin.phone.PhoneKind>): Array<String> {
            if (kinds.isEmpty()) return emptyArray()
            if (sdk < Build.VERSION_CODES.TIRAMISU) return arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            val out = LinkedHashSet<String>()
            for (k in kinds) when (k) {
                app.grappin.phone.PhoneKind.AUDIO -> out += Manifest.permission.READ_MEDIA_AUDIO
                app.grappin.phone.PhoneKind.VIDEO -> out += Manifest.permission.READ_MEDIA_VIDEO
                app.grappin.phone.PhoneKind.IMAGE -> { out += Manifest.permission.READ_MEDIA_IMAGES; if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) out += VISUAL_USER_SELECTED }
            }
            return out.toTypedArray()
        }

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

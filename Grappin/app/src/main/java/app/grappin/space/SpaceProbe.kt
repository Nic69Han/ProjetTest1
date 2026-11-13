package app.grappin.space

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File

/** Free and total space of the phone's shared storage (where Downloads/Grappin lives). Cheap: one StatFs call. */
open class SpaceProbe(private val context: Context) {
    private fun dir(): File = context.getExternalFilesDir(null) ?: context.filesDir

    /** Bytes an app can still write; [Long.MAX_VALUE] when the volume cannot be read (the guard then never blocks a download). */
    open fun freeBytes(): Long = runCatching { StatFs(dir().path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    /** The phone's storage capacity as the system settings show it (-1 when unknown). */
    open fun totalBytes(): Long = runCatching {
        context.getSystemService(StorageStatsManager::class.java).getTotalBytes(StorageManager.UUID_DEFAULT)
    }.recoverCatching { StatFs(dir().path).totalBytes }.getOrDefault(-1L)
}

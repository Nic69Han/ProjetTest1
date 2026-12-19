package app.grappin

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import app.grappin.explorer.DeviceInfo
import app.grappin.explorer.DeviceTiers
import app.grappin.explorer.ExplorerProfile

/** Reads the phone once (a few system calls, no disk, no network) and remembers its [ExplorerProfile]; the app warms it up off the main thread. */
object DeviceProfile {
    @Volatile private var cached: ExplorerProfile? = null

    /** The profile of this phone; MID until it is read. */
    val current: ExplorerProfile get() = cached ?: ExplorerProfile.of(app.grappin.explorer.DeviceTier.MID)

    fun get(context: Context): ExplorerProfile = cached ?: synchronized(this) {
        cached ?: run {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            ExplorerProfile.of(
                DeviceTiers.of(DeviceInfo(am.isLowRamDevice, am.memoryClass, mi.totalMem / (1024 * 1024), Runtime.getRuntime().availableProcessors(), Build.VERSION.SDK_INT)),
            ).also { cached = it }
        }
    }
}

package app.grappin.util

import java.util.Locale

object Format {
    fun size(bytes: Long): String {
        if (bytes < 0) return "?"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = bytes / 1024.0
        var i = 0
        while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
        return String.format(Locale.getDefault(), "%.1f %s", v, units[i])
    }

    fun speed(bytesPerSec: Long): String = size(bytesPerSec) + "/s"

    fun eta(remainingBytes: Long, bytesPerSec: Long): String {
        if (remainingBytes < 0 || bytesPerSec <= 0) return "--:--"
        val s = remainingBytes / bytesPerSec
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%02d:%02d", m, sec)
    }

    /** h:mm:ss / mm:ss of a duration in seconds. */
    fun duration(totalSec: Long): String {
        if (totalSec < 0) return "--:--"
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** (value, unit) of a size, e.g. 12.4 / "MB" - for stat tiles that style the unit separately. */
    fun sizeParts(bytes: Long): Pair<String, String> {
        if (bytes <= 0) return "0" to "B"
        if (bytes < 1024) return "$bytes" to "B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = bytes / 1024.0
        var i = 0
        while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
        return String.format(Locale.getDefault(), "%.1f", v) to units[i]
    }
}

package app.grappin.util

/** How a scheduled start / stop is delivered. */
enum class BookingMode {
    /** AlarmManager exact alarm: its delivery is a documented exemption for starting a foreground service from the background. */
    EXACT,
    /** No exact alarm allowed (Android 12+ permission revoked): inexact alarm, then a WorkManager job that keeps the process alive. */
    INEXACT,
}

object ScheduleBooking {
    /** [canScheduleExact] is AlarmManager.canScheduleExactAlarms(), only meaningful (and only consulted) from API 31. */
    fun mode(sdkInt: Int, canScheduleExact: Boolean): BookingMode =
        if (sdkInt < 31 || canScheduleExact) BookingMode.EXACT else BookingMode.INEXACT

    /** Longest a keep-alive job waits for the downloads (a WorkManager job is stopped after about 10 minutes anyway). */
    const val KEEP_ALIVE_MAX_MS = 9L * 60_000
}

package app.grappin

import app.grappin.util.BookingMode
import app.grappin.util.ScheduleBooking
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleBookingTest {
    @Test fun beforeAndroid12ExactAlarmsNeedNoCheck() {
        assertEquals(BookingMode.EXACT, ScheduleBooking.mode(30, canScheduleExact = false))
        assertEquals(BookingMode.EXACT, ScheduleBooking.mode(26, canScheduleExact = false))
    }

    @Test fun fromAndroid12TheExactAlarmPermissionDecides() {
        assertEquals(BookingMode.EXACT, ScheduleBooking.mode(31, canScheduleExact = true))
        assertEquals(BookingMode.EXACT, ScheduleBooking.mode(35, canScheduleExact = true))
        assertEquals(BookingMode.INEXACT, ScheduleBooking.mode(31, canScheduleExact = false))
        assertEquals(BookingMode.INEXACT, ScheduleBooking.mode(35, canScheduleExact = false))
    }

    @Test fun keepAliveStaysUnderWorkManagersTenMinutes() {
        assert(ScheduleBooking.KEEP_ALIVE_MAX_MS < 10 * 60_000)
    }
}

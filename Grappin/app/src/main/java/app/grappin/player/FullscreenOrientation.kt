package app.grappin.player

/** Pure rules for leaving the landscape fullscreen of the video player. */
object FullscreenOrientation {
    enum class Pose { PORTRAIT, LANDSCAPE, OTHER }

    /** Which way the device is physically held, from OrientationEventListener degrees (0..359; -1 = flat / unknown). */
    fun pose(degrees: Int, margin: Int = 25): Pose {
        if (degrees < 0) return Pose.OTHER
        val d = degrees % 360
        fun near(target: Int): Boolean {
            val diff = kotlin.math.abs(d - target)
            return minOf(diff, 360 - diff) <= margin
        }
        return when {
            near(0) || near(180) -> Pose.PORTRAIT
            near(90) || near(270) -> Pose.LANDSCAPE
            else -> Pose.OTHER
        }
    }

    /**
     * Fullscreen is left by rotating back to portrait, but only after the device has been seen in landscape once
     * ([armed]); otherwise entering fullscreen from a portrait grip would leave it straight away.
     */
    fun shouldExit(pose: Pose, armed: Boolean): Boolean = armed && pose == Pose.PORTRAIT

    /**
     * With the system auto-rotate lock on, SCREEN_ORIENTATION_UNSPECIFIED keeps the current (landscape) rotation, so a
     * portrait start must be forced first. With auto-rotate on, UNSPECIFIED alone lets the sensor decide.
     */
    fun mustForcePortraitFirst(autoRotate: Boolean, enteredInPortrait: Boolean): Boolean = !autoRotate && enteredInPortrait
}

package app.grappin

import app.grappin.player.FullscreenOrientation
import app.grappin.player.FullscreenOrientation.Pose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenOrientationTest {
    @Test fun poseFromDegrees() {
        assertEquals(Pose.PORTRAIT, FullscreenOrientation.pose(0))
        assertEquals(Pose.PORTRAIT, FullscreenOrientation.pose(350))
        assertEquals(Pose.PORTRAIT, FullscreenOrientation.pose(170))
        assertEquals(Pose.LANDSCAPE, FullscreenOrientation.pose(90))
        assertEquals(Pose.LANDSCAPE, FullscreenOrientation.pose(265))
        assertEquals(Pose.OTHER, FullscreenOrientation.pose(45))
        assertEquals(Pose.OTHER, FullscreenOrientation.pose(-1))
    }

    @Test fun exitOnlyAfterLandscapeWasSeen() {
        assertFalse(FullscreenOrientation.shouldExit(Pose.PORTRAIT, armed = false))
        assertTrue(FullscreenOrientation.shouldExit(Pose.PORTRAIT, armed = true))
        assertFalse(FullscreenOrientation.shouldExit(Pose.LANDSCAPE, armed = true))
        assertFalse(FullscreenOrientation.shouldExit(Pose.OTHER, armed = true))
    }

    @Test fun portraitIsForcedFirstOnlyWhenRotationIsLocked() {
        assertTrue(FullscreenOrientation.mustForcePortraitFirst(autoRotate = false, enteredInPortrait = true))
        assertFalse(FullscreenOrientation.mustForcePortraitFirst(autoRotate = true, enteredInPortrait = true))
        assertFalse(FullscreenOrientation.mustForcePortraitFirst(autoRotate = false, enteredInPortrait = false))
    }
}

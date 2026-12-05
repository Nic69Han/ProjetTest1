package app.grappin

import app.grappin.data.SettingsRepository
import app.grappin.data.ShareMode
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** The sharing setting (default Play for every install). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class ShareRobolectricTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun anInstallThatNeverChoseSharesToPlayAndTheChoiceIsKept() {
        ctx.getSharedPreferences("settings", 0).edit().clear().commit()
        assertEquals(ShareMode.PLAY, SettingsRepository(ctx).current.shareMode)
        SettingsRepository(ctx).update { it.copy(shareMode = ShareMode.DOWNLOAD) }
        assertEquals(ShareMode.DOWNLOAD, SettingsRepository(ctx).current.shareMode)
        ctx.getSharedPreferences("settings", 0).edit().putString("shareMode", "nonsense").commit()
        assertEquals(ShareMode.PLAY, SettingsRepository(ctx).current.shareMode)
    }
}

package app.grappin

import app.grappin.data.SettingsRepository
import app.grappin.phone.PhoneSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** The Sources settings are stored in the settings file: a new repository (a new launch) reads back what an old one wrote. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class PhoneSettingsRobolectricTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun theDefaultsAreMusicAndVideosOnPhotosOff() {
        ctx.getSharedPreferences("settings", 0).edit().clear().commit()
        val p = SettingsRepository(ctx).current.phoneSources
        assertEquals(PhoneSources(), p)
        assertTrue(p.music); assertTrue(p.videos); assertFalse(p.photos)
    }

    @Test fun everyChoiceSurvivesARestart() {
        ctx.getSharedPreferences("settings", 0).edit().clear().commit()
        val chosen = PhoneSources(
            music = false, videos = true, photos = true, minMusicSeconds = 120, minMusicKb = 1000, minVideoSeconds = 30, minPhotoKb = 100, minPhotoPx = 800,
            screenRecordings = true, screenshots = true, folders = mapOf("WhatsApp" to true, "Music" to false, "DCIM/Camera" to true),
        )
        SettingsRepository(ctx).update { it.copy(phoneSources = chosen) }
        assertEquals(chosen, SettingsRepository(ctx).current.phoneSources)
    }

    @Test fun otherSettingsAreNotTouchedByTheSources() {
        ctx.getSharedPreferences("settings", 0).edit().clear().commit()
        val repo = SettingsRepository(ctx)
        repo.update { it.copy(maxParallel = 5) }
        repo.update { it.copy(phoneSources = it.phoneSources.copy(photos = true)) }
        val again = SettingsRepository(ctx).current
        assertEquals(5, again.maxParallel)
        assertTrue(again.phoneSources.photos)
    }

    @Test fun aFolderCanBePutBackOnTheDefaultRules() {
        ctx.getSharedPreferences("settings", 0).edit().clear().commit()
        val repo = SettingsRepository(ctx)
        repo.update { it.copy(phoneSources = it.phoneSources.withFolder("WhatsApp", true)) }
        repo.update { it.copy(phoneSources = it.phoneSources.withFolder("WhatsApp", null)) }
        assertTrue(SettingsRepository(ctx).current.phoneSources.folders.isEmpty())
    }

    @Test fun theFilesTakenOutOfGrappinSurviveARestart() {
        ctx.getSharedPreferences("settings", 0).edit().clear().commit()
        val repo = SettingsRepository(ctx)
        repo.update { it.copy(phoneSources = it.phoneSources.withHidden(listOf("content://media/external/audio/media/7", "content://media/external/video/media/9"))) }
        assertEquals(setOf("content://media/external/audio/media/7", "content://media/external/video/media/9"), SettingsRepository(ctx).current.phoneSources.hidden)
        repo.update { it.copy(phoneSources = it.phoneSources.withoutHidden()) }
        assertTrue(SettingsRepository(ctx).current.phoneSources.hidden.isEmpty())
    }
}

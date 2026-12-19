package app.grappin

import app.grappin.player.LibrarySort
import app.grappin.player.LibraryPrefsRules
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerPrefsRepository
import app.grappin.player.VideoSorts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** The order of the music and the videos: the release date is the first view, and a choice (with its direction) is kept per type. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class DateSortPrefsTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private fun clear() = ctx.getSharedPreferences("player", 0).edit().clear().commit()

    @Test fun theFirstViewIsTheReleaseDateForTheMusicAndTheVideos() {
        clear()
        val p = PlayerPrefsRepository(ctx).current
        assertEquals(LibrarySort.RELEASE_DATE, p.sort); assertEquals(LibrarySort.RELEASE_DATE, p.videoSort)
        assertFalse(p.musicReversed); assertFalse(p.videoReversed)
        assertEquals(LibrarySort.RELEASE_DATE, PlayerPrefs().sort)
    }

    @Test fun anOldInstallThatNeverChoseAnOrderLandsOnTheReleaseDate() {
        clear()
        ctx.getSharedPreferences("player", 0).edit().putString("libSort", "DATE_ADDED").putString("libVideoSort", "DATE_ADDED").commit()
        val p = PlayerPrefsRepository(ctx).current
        assertEquals(LibrarySort.RELEASE_DATE, p.sort); assertEquals(LibrarySort.RELEASE_DATE, p.videoSort)
        // The orders somebody chose before are theirs.
        ctx.getSharedPreferences("player", 0).edit().putString("libSort", "TITLE").putString("libVideoSort", "DURATION").commit()
        val q = PlayerPrefsRepository(ctx).current
        assertEquals(LibrarySort.TITLE, q.sort); assertEquals(LibrarySort.DURATION, q.videoSort)
    }

    @Test fun aChoiceOfDateAddedIsKeptOnceMadeAndSoIsTheDirectionPerType() {
        clear()
        val repo = PlayerPrefsRepository(ctx)
        repo.update { it.copy(sort = LibrarySort.DATE_ADDED, videoSort = LibrarySort.TITLE, musicReversed = true, videoReversed = false) }
        val back = PlayerPrefsRepository(ctx).current // a new launch
        assertEquals(LibrarySort.DATE_ADDED, back.sort); assertEquals(LibrarySort.TITLE, back.videoSort)
        assertTrue(back.musicReversed); assertFalse(back.videoReversed)
        repo.update { it.copy(videoReversed = true) }
        val again = PlayerPrefsRepository(ctx).current
        assertTrue(again.musicReversed); assertTrue(again.videoReversed)
        assertEquals(LibrarySort.DATE_ADDED, again.sort)
    }

    @Test fun theVideoMenuOffersTheFourOrders() {
        assertEquals(listOf(LibrarySort.RELEASE_DATE, LibrarySort.DATE_ADDED, LibrarySort.TITLE, LibrarySort.DURATION), VideoSorts)
    }

    @Test fun theDefaultRuleOnlyMovesTheOldDefault() {
        assertEquals(LibrarySort.RELEASE_DATE, LibraryPrefsRules.releaseDefault(LibrarySort.DATE_ADDED, chose = false))
        assertEquals(LibrarySort.DATE_ADDED, LibraryPrefsRules.releaseDefault(LibrarySort.DATE_ADDED, chose = true))
        assertEquals(LibrarySort.TITLE, LibraryPrefsRules.releaseDefault(LibrarySort.TITLE, chose = false))
    }
}

package app.grappin.screenshots

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.moments.MomentKind
import app.grappin.moments.MusicChoice
import app.grappin.moments.MusicSource
import app.grappin.moments.RenderState
import app.grappin.phone.Origin
import app.grappin.ui.HomeActions
import app.grappin.ui.HomeContent
import app.grappin.ui.HomeData
import app.grappin.ui.MomentCard
import app.grappin.ui.MomentsContent
import app.grappin.ui.MomentsData
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** Moments: the card of the Home and the page, as in the mockup (row "les moments waouh", 5), dark and light. */
class MomentsShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val now = System.currentTimeMillis()
    private fun cover(name: String, art: String, type: LibraryType = LibraryType.VIDEOS) =
        LibraryEntry("content://x/$name", name, name.substringBeforeLast('.'), type, null, 3_000_000, now, "Camera", mediaId = null, thumbnailUrl = art, origin = Origin.PHONE)

    private val covers = listOf(cover("a.jpg", "art:aurora"), cover("b.jpg", "art:ocean"), cover("c.jpg", "art:dunes"))
    private val lisbon = MomentCard("2025-10-11..2025-10-14", "Trip, October 2025", null, covers, 45, 24, 3, MomentKind.TRIP, MusicSource.Track("content://m/1", "Glass Tide", "NiChaN"), 27)
    private val yearAgo = MomentCard("2025-06-09..2025-06-09", "A year ago", "June 2025", listOf(covers[1], covers[2], covers[0]), 40, 14, 2, MomentKind.YEAR_AGO, MusicSource.Calm, 16)
    private val weekend = MomentCard("2026-03-14..2026-03-15", "Weekend of 14 March", null, listOf(covers[2], covers[0]), 38, 12, 1, MomentKind.WEEKEND, MusicSource.Calm, 13)
    private val film = LibraryEntry("content://x/film", "Trip, October 2025 (2025-10-11).mp4", "Trip, October 2025 (2025-10-11)", LibraryType.VIDEOS, "video/mp4", 40_000_000, now, "Moments", mediaId = 7, durationMs = 45_000, thumbnailUrl = "art:peaks")
    private val choices = emptyList<MusicChoice>()

    private fun home(dark: Boolean, render: RenderState = RenderState.Idle) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            ShotFrame(dark, 1) {
                HomeContent(HomeData(5, mapOf(LibraryType.MUSIC to 128, LibraryType.VIDEOS to 42, LibraryType.PHOTOS to 310), null, null, true, listOf(covers[0]), covers, moment = lisbon, momentRender = render, hasMoments = true), object : HomeActions {}, { 0f }, null)
            }
        }
    }

    private fun page(dark: Boolean, render: RenderState = RenderState.Idle, data: MomentsData) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot { ShotFrame(dark, null) { MomentsContent(data, render, object : app.grappin.ui.MomentsActions {}) } }
    }

    @Test fun home_dark() = home(true)
    @Test fun home_light() = home(false)
    @Test fun home_rendering_dark() = home(true, RenderState.Running("2025-10-11..2025-10-14", 42))
    @Test fun home_busy_dark() = home(true, RenderState.Queued("2025-06-09..2025-06-09"))
    @Test fun page_busy_dark() = page(true, RenderState.Running("2025-06-09..2025-06-09", 42), MomentsData(listOf(lisbon, yearAgo), listOf(film), choices))
    @Test fun page_dark() = page(true, data = MomentsData(listOf(lisbon, yearAgo, weekend), listOf(film), choices))
    @Test fun page_light() = page(false, data = MomentsData(listOf(lisbon, yearAgo, weekend), listOf(film), choices))
    @Test fun page_rendering_dark() = page(true, RenderState.Running("2025-10-11..2025-10-14", 42), MomentsData(listOf(lisbon, yearAgo), listOf(film), choices))
    @Test fun page_film_dark() = page(true, data = MomentsData(emptyList(), listOf(film), choices))
    @Test fun page_empty_dark() = page(true, data = MomentsData())
}

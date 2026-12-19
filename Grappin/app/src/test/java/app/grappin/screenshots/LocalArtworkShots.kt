package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.art.LocalThumb
import app.grappin.ui.LocalArtworkResolver
import app.grappin.ui.MediaArt
import app.grappin.ui.grappin
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** Files without a picture of their own: the picture made from the file (faked here with example artwork) or a generated cover. */
class LocalArtworkShots {
    @get:Rule val rule = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "en", nightMode = NightMode.NIGHT),
        renderingMode = RenderingMode.NORMAL, useDeviceResolution = true,
    )

    /** Stands for the generator: files whose name contains "frame" or "cover" get a picture, the others fail and keep the generated cover. */
    private val fake: (Any?) -> androidx.compose.ui.graphics.painter.Painter? = { m ->
        if (m is LocalThumb) {
            if ("frame" in m.location || "cover" in m.location) ExampleArtwork.resolve("art:" + m.location) else null
        } else ExampleArtwork.resolve(m)
    }

    private val videos = listOf("frame-concert", "Indila - Dernière Danse (Clip Officiel)", "frame-harbour", "Mon voyage à Lisbonne", "frame-aurora", "Tuto montage 04")
    private val songs = listOf("cover-nuits-blanches" to "HolyBrune", "Lyon 2h du mat" to "HolyBrune", "cover-dunes" to "Studio Nord", "Dernière Danse" to "Indila", "Été 2025" to "Mix")

    @Test fun videoGridAndMusicList() {
        rule.snapshot {
            ShotFrame(true, 1) {
                CompositionLocalProvider(LocalArtworkResolver provides fake) {
                    val g = grappin
                    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Vidéos", color = g.ink, fontSize = 22.sp)
                        videos.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pair.forEach { v ->
                                    MediaArt(null, LocalThumb("/v/$v.mp4", true), v, Modifier.weight(1f).aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)), video = true)
                                }
                            }
                        }
                        Text("Musique", color = g.ink, fontSize = 22.sp)
                        songs.forEach { (title, artist) ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                MediaArt(null, LocalThumb("/m/$title.mp3", false), title, Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)), video = false)
                                Column { Text(title, color = g.ink, fontSize = 15.sp); Text(artist, color = g.muted, fontSize = 13.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
}

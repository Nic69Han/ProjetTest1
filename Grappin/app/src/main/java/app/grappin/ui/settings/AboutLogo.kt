package app.grappin.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectTapGestures
import app.grappin.R
import app.grappin.ui.grappin

/**
 * The Grappin logo and name at the top of the About page. It is a picture, not a button: a screen reader reads its description and nothing
 * else, and a tap gives no feedback of its own (see [app.grappin.journal.TapWindow] for what a series of taps does).
 */
@Composable
fun AboutLogo(onTap: (() -> Unit)? = null) {
    val g = grappin
    val tapModifier = if (onTap == null) Modifier else Modifier.pointerInput(onTap) { detectTapGestures { onTap() } }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(72.dp).clip(RoundedCornerShape(21.dp)).background(g.amber).then(tapModifier)) {
            Image(painterResource(R.drawable.ic_launcher_foreground), stringResource(R.string.jr_logo_desc), Modifier.size(72.dp))
        }
        Text(stringResource(R.string.app_name), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
    }
}

/** The small "BETA" mark next to a row that only beta builds show. */
@Composable
fun BetaBadge() {
    val g = grappin
    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(g.amber).padding(horizontal = 8.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.jr_beta_badge), color = g.onAmber, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

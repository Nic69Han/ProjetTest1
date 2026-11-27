package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.grappin.R
import app.grappin.ui.settings.GlyphIcon

/** What a screen reader says for a heart: the action it will do ("Add to favorites" / "Remove from favorites"), then the title it is for. */
@Composable
internal fun heartDescription(on: Boolean, title: String? = null): String {
    val action = stringResource(if (on) R.string.fav_remove else R.string.fav_add)
    return if (title.isNullOrBlank()) action else "$action: $title"
}

/**
 * The heart, the same everywhere (rows, players, Explorer, photos, stations): filled amber when liked, outlined in the secondary colour
 * otherwise, a 48 dp touch target, a short tick on every tap. [on] is the state the screen already shows (it flips at once: the state
 * comes from the favourites flow, which includes the tap before it is written).
 */
@Composable
internal fun HeartButton(on: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, title: String? = null, enabled: Boolean = true, size: Dp = 22.dp, onScrim: Boolean = false) {
    val g = grappin
    val haptic = rememberHaptic()
    val cd = heartDescription(on, title)
    Box(
        modifier.size(48.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = cd) { haptic(HapticFeedbackType.TextHandleMove); onToggle() }
            .semantics { contentDescription = cd },
        contentAlignment = Alignment.Center,
    ) {
        // Over a picture: a dark disc under the heart and a white outline (the secondary grey is not readable there).
        if (onScrim) Box(Modifier.size(32.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
            GlyphIcon(if (on) LibGlyphs.HeartFilled else LibGlyphs.Heart, if (on) g.amber else androidx.compose.ui.graphics.Color.White, 16.dp)
        } else GlyphIcon(if (on) LibGlyphs.HeartFilled else LibGlyphs.Heart, if (on) g.amber else g.muted, size)
    }
}

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.phone.Origin
import app.grappin.phone.OriginFilter

/** True while a page shows the origin marks ("Grappin" / "Téléphone" next to a title): the library has files from the phone scan. */
val LocalOriginMarks = compositionLocalOf { false }

/** The "Tout / Grappin / Téléphone" chips under the title of the Music, Videos and Photos pages. */
@Composable
fun OriginChips(selected: OriginFilter, onSelect: (OriginFilter) -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.origin_filter_label)
    Row(modifier.fillMaxWidth().semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (f in OriginFilter.entries) Pill(
            stringResource(when (f) { OriginFilter.ALL -> R.string.origin_all; OriginFilter.GRAPPIN -> R.string.origin_grappin; OriginFilter.PHONE -> R.string.origin_phone }),
            f == selected, { onSelect(f) },
        )
    }
}

private val GrappinMark = Color(0xFFFFB547)
private val PhoneMark = Color(0xFFA9B8F2)

/** The small "Grappin" / "Téléphone" mark of a row (amber / blue, like the design). */
@Composable
fun OriginBadge(origin: Origin, modifier: Modifier = Modifier) {
    val tint = if (origin == Origin.PHONE) PhoneMark else GrappinMark
    val text = stringResource(if (origin == Origin.PHONE) R.string.origin_phone else R.string.origin_grappin)
    val desc = stringResource(if (origin == Origin.PHONE) R.string.origin_badge_phone_desc else R.string.origin_badge_grappin_desc)
    Text(
        text, color = tint, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(tint.copy(alpha = 0.2f)).padding(horizontal = 6.dp, vertical = 2.dp).semantics { contentDescription = desc },
    )
}

/** "Allow access to see the phone's media": shown when the phone's sources are on but Android's media access is missing. */
@Composable
fun PhoneAccessCard(onAllow: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(g.card).padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 2.dp)) {
        Text(stringResource(R.string.sources_need_access), color = g.ink, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(end = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onAllow, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sources_allow), color = (if (g.dark) g.amber else g.accent), fontWeight = FontWeight.ExtraBold) }
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.upd_later), color = g.muted) }
        }
    }
}

/** "✓ 1 326 médias du téléphone ajoutés · 412 fichiers ignorés (sonneries, notes vocales…)". */
@Composable
fun PhoneSummaryNote(added: Int, ignored: Int, modifier: Modifier = Modifier) {
    val g = grappin
    val text = "✓ " + listOfNotNull(
        pluralStringResource(R.plurals.phone_added_n, added, added),
        ignored.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.phone_ignored_n, it, it) },
    ).joinToString(" · ")
    Text(
        text, color = g.muted, fontSize = 12.sp, lineHeight = 17.sp,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(g.card).padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

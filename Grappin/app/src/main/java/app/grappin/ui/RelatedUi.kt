package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.library.LibraryEntry
import app.grappin.library.Related
import app.grappin.library.Relation
import app.grappin.player.PlayerFormat
import app.grappin.ui.settings.GlyphIcon

/** The label of how a suggestion relates to what plays: "Clip", "Live", "Même concert"... */
@Composable
internal fun relationLabel(r: Relation): String = stringResource(
    when (r) {
        Relation.CLIP -> R.string.related_clip
        Relation.LIVE -> R.string.related_live
        Relation.SAME_CONCERT -> R.string.related_concert
        Relation.ACOUSTIC -> R.string.related_acoustic
        Relation.REMIX -> R.string.related_remix
        Relation.COVER -> R.string.related_cover
        Relation.LYRICS -> R.string.related_lyrics
        Relation.AUDIO -> R.string.related_audio
        Relation.ORIGINAL -> R.string.related_original
        Relation.INTERVIEW -> R.string.related_interview
        Relation.DOCUMENTARY -> R.string.related_documentary
        Relation.MOVIE -> R.string.related_movie
        Relation.BOOK -> R.string.related_book
        Relation.SOUNDTRACK -> R.string.related_soundtrack
    },
)

/**
 * "Aussi dans ta bibliothèque" for what [locations] are (one file, or the files of an album / an artist): hidden while there is nothing to
 * suggest. The suggestions come from the index the app keeps off the main thread; this only draws them.
 */
@Composable
fun RelatedFor(host: PlayerHost, locations: List<String>, modifier: Modifier = Modifier, collapsedCount: Int = 3) {
    val ctx = LocalContext.current
    val items by androidx.compose.runtime.remember(host, locations) { host.relatedTo(locations) }.collectAsStateWithLifecycle(emptyList())
    RelatedSection(items, { host.openRelated(ctx, it) }, modifier, collapsedCount, resetKey = locations)
}

/** The heading and the rows of the suggestions ([resetKey] folds the list again when it changes); beyond [collapsedCount] the rest folds behind "Show N more". Draws nothing for an empty list. */
@Composable
fun RelatedSection(items: List<Related>, onOpen: (Related) -> Unit, modifier: Modifier = Modifier, collapsedCount: Int = 3, resetKey: Any? = null) {
    if (items.isEmpty()) return
    val g = grappin
    // Folded again when the item (the key) changes.
    var expanded by rememberSaveable(resetKey?.toString()) { mutableStateOf(false) }
    val shown = if (expanded || items.size <= collapsedCount + 1) items else items.take(collapsedCount)
    Column(modifier.fillMaxWidth().testTag("related"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.related_title), color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp).semantics { heading() },
        )
        for (r in shown) RelatedRow(r) { onOpen(r) }
        if (items.size > shown.size || (expanded && items.size > collapsedCount + 1)) {
            val label = if (expanded) stringResource(R.string.related_less) else pluralStringResource(R.plurals.related_more, items.size - shown.size, items.size - shown.size)
            Text(
                // Amber text is unreadable on the light background: the light theme's accent there, as elsewhere in the app.
                label, color = if (g.dark) g.amber else g.accent, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { expanded = !expanded }.padding(horizontal = 4.dp, vertical = 12.dp),
            )
        }
    }
}

/** One suggestion, as in the design: a 48 dp cover, the title, "type · relation · length" and an amber chevron, on a card. */
@Composable
private fun RelatedRow(r: Related, onClick: () -> Unit) {
    val g = grappin
    val e = r.entry
    val relation = relationLabel(r.relation)
    val title = when {
        !r.isGroup -> e.title
        r.relation == Relation.SOUNDTRACK -> pluralStringResource(R.plurals.related_soundtrack_tracks, r.group.size, r.group.size)
        else -> pluralStringResource(R.plurals.related_concert_tracks, r.group.size, r.group.size)
    }
    val detail = if (r.isGroup) stringResource(R.string.related_in_order) else e.durationMs.takeIf { it > 0 }?.let { PlayerFormat.clock(it) }
    val cd = stringResource(R.string.related_cd, title, relation)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(g.card)
            .clickable(role = Role.Button, onClickLabel = stringResource(if (e.isPlayable) R.string.menu_play else R.string.action_open), onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = cd }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EntryArt(e, Modifier.size(48.dp), RoundedCornerShape(10.dp), book = e.type == app.grappin.library.LibraryType.BOOKS)
        Column(Modifier.weight(1f)) {
            Text(title, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                GlyphIcon(LibGlyphs.of(e.type), g.muted, 12.dp)
                Text(
                    listOfNotNull(relation, detail).joinToString(" · "), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
        Text("›", color = g.amber, fontSize = 18.sp, modifier = Modifier.clearAndSetSemantics { })
    }
}

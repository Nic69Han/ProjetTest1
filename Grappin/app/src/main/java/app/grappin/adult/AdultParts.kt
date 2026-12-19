package app.grappin.adult

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.ui.HeartButton
import app.grappin.ui.LibGlyphs
import app.grappin.ui.grappin
import app.grappin.ui.settings.Glyph
import app.grappin.ui.settings.GlyphIcon
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest

/** Line icons of the section (the shared ones are used where they exist). */
object AdultGlyphs {
    val Lock = Glyph(strokes = listOf("M6 11h12v9H6zM8 11V8a4 4 0 0 1 8 0v3"))
    val EyeOff = Glyph(strokes = listOf("M3 3l18 18M10.6 6.2A9 9 0 0 1 12 6c5 0 8 6 8 6a14 14 0 0 1-2.5 3.2M6.7 7.7C4.2 9.4 3 12 3 12s3 6 9 6a9 9 0 0 0 3.3-.6"))
    val Shield = Glyph(strokes = listOf("M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z"))
    val Backspace = Glyph(strokes = listOf("M9 5h11v14H9l-6-7zM13 9.5l4 5M17 9.5l-4 5"))
}

private val Placeholders = listOf(
    listOf(Color(0xFF232734), Color(0xFF3E4458)), listOf(Color(0xFF1D2A33), Color(0xFF3F4E5A)),
    listOf(Color(0xFF2A2433), Color(0xFF4C455C)), listOf(Color(0xFF262B26), Color(0xFF485149)),
)

/**
 * The preview of a video. Blurred (the default): the picture goes through [PixelBlur] before anything keeps it, so only the blurred one is
 * ever held, and it is never written to the disk cache (that policy is off for these requests). Under it, a neutral placeholder with a
 * "preview hidden" glyph: what shows while the picture loads, when it fails, and in the screenshots.
 */
@Composable
fun AdultThumb(url: String?, blur: Boolean, width: Dp, height: Dp, durationSec: Int, seed: Int, radius: Dp = 10.dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val colors = Placeholders[seed.mod(Placeholders.size)]
    val shape = RoundedCornerShape(radius)
    val desc = stringResource(R.string.adx_preview_hidden)
    Box(modifier.size(width, height).clip(shape).background(Brush.linearGradient(colors)), contentAlignment = Alignment.Center) {
        // With a duration badge (bottom end) the glyph moves to the top start, so the two never overlap on a small preview.
        if (blur) Box(Modifier.align(if (durationSec > 0) Alignment.TopStart else Alignment.Center).padding(if (durationSec > 0) 6.dp else 0.dp)) {
            GlyphIcon(AdultGlyphs.EyeOff, Color(0xFFC3C8D8), (height.value / (if (durationSec > 0) 3.2f else 2.6f)).coerceIn(12f, 26f).dp)
        }
        if (!url.isNullOrBlank()) {
            val req = remember(url, blur) {
                ImageRequest.Builder(ctx).data(url)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .size(320, 180)
                    .apply { if (blur) transformations(PixelBlur()) }
                    .build()
            }
            AsyncImage(req, contentDescription = if (blur) desc else null, modifier = Modifier.size(width, height), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
        if (durationSec > 0) {
            Text(
                AdultTime.label(durationSec), color = Color(0xFFF2F3F7), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xC7000000)).padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

/** A selectable pill (a site, an order). */
@Composable
fun AdultChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val g = grappin
    Box(
        Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp))
            .background(if (selected) g.chipSelected else g.chip)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) g.onChipSelected else g.onChip, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
}

/** A round action button (an icon and its spoken description). */
@Composable
fun AdultRound(glyph: Glyph, desc: String, onClick: () -> Unit, size: Dp = 40.dp, filled: Boolean = false, tint: Color? = null, modifier: Modifier = Modifier) {
    val g = grappin
    Box(
        modifier.size(size).clip(CircleShape).background(if (filled) g.amber else g.surface2)
            .clickable(role = Role.Button, onClickLabel = desc, onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(glyph, tint ?: if (filled) g.onAmber else g.ink, size * 0.42f) }
}

/** What a row shows about a video, and the callbacks of its buttons. */
data class AdultRowActions(
    val onOpen: () -> Unit, val onToggleFavorite: () -> Unit, val onPlayPause: () -> Unit,
    /** Keep (↓), or delete when the video is already kept. */
    val onKeepOrDelete: () -> Unit,
)

@Composable
fun AdultRow(
    video: AdultVideo, kept: Boolean, keep: KeepPhase?, favorite: Boolean, current: Boolean, playing: Boolean, blur: Boolean, seed: Int,
    actions: AdultRowActions, modifier: Modifier = Modifier,
) {
    val g = grappin
    val dur = AdultTime.label(video.durationSec)
    val spoken = stringResource(R.string.adx_row_desc, video.title, dur.ifEmpty { video.sourceLabel })
    Row(
        modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.adx_play), onClick = actions.onOpen)
            .semantics(mergeDescendants = false) { contentDescription = spoken }
            .padding(start = 20.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AdultThumb(video.thumbnailUrl, blur, 80.dp, 46.dp, video.durationSec, seed, 9.dp)
        Column(Modifier.weight(1f)) {
            Text(video.title, color = if (current) g.amber else g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (video.channel.isNotEmpty()) Text(video.channel, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val state = when {
                keep is KeepPhase.Running -> stringResource(R.string.adx_keeping, keep.percent)
                kept -> "✓ " + stringResource(R.string.adx_on_phone)
                else -> "☁ " + stringResource(R.string.adx_streaming)
            }
            Text(
                state + " · " + video.sourceLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (kept) g.success else g.muted,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.CenterVertically) {
            HeartButton(favorite, actions.onToggleFavorite, Modifier.size(40.dp), title = video.title, size = 20.dp)
            AdultRound(if (playing) LibGlyphs.Pause else LibGlyphs.Play, stringResource(if (playing) R.string.adx_pause else R.string.adx_play), actions.onPlayPause, 40.dp, filled = playing)
            Spacer(4.dp)
            if (kept) AdultRound(LibGlyphs.Trash, stringResource(R.string.adx_delete), actions.onKeepOrDelete, 40.dp)
            else AdultRound(LibGlyphs.Download, stringResource(R.string.adx_keep), actions.onKeepOrDelete, 40.dp)
        }
    }
}

@Composable
private fun Spacer(w: Dp) = androidx.compose.foundation.layout.Spacer(Modifier.width(w))

/** The plain words for the class of a list failure (never what the site's page said). */
@Composable
private fun readWhyText(why: AdultReadWhy, status: String?): String = when (why) {
    AdultReadWhy.AGE -> stringResource(R.string.adx_read_age)
    AdultReadWhy.REGION -> stringResource(R.string.adx_read_region)
    AdultReadWhy.CHALLENGE -> stringResource(R.string.adx_read_challenge)
    AdultReadWhy.REDIRECT -> stringResource(R.string.adx_read_redirect)
    AdultReadWhy.EMPTY -> stringResource(R.string.adx_read_empty)
    AdultReadWhy.HTML -> stringResource(R.string.adx_read_html)
    AdultReadWhy.STATUS -> stringResource(R.string.adx_read_status, status.orEmpty())
    AdultReadWhy.NETWORK -> stringResource(R.string.adx_read_network)
    AdultReadWhy.SHAPE -> stringResource(R.string.adx_read_shape)
    AdultReadWhy.NOTICE -> stringResource(R.string.adx_read_notice)
}

/** One line under the list: this site's usual list was refused, so what is shown comes from its web page. */
@Composable
fun AdultDegradedNote(site: AdultSite, modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.adx_degraded, site.label), color = grappin.muted, fontSize = 12.sp,
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
    )
}

/**
 * "Cannot read this site right now" with its Retry, the way into the section's browser and the diagnostics code (kept in memory only).
 * While a session is used for this site the card says that the site still refuses, with the code and "session active", and offers
 * Retry and Erase; no way round is suggested.
 */
@Composable
fun AdultFailCard(
    site: AdultSite, code: String, onRetry: () -> Unit, modifier: Modifier = Modifier,
    sessionActive: Boolean = false, onBrowser: (() -> Unit)? = null, onErase: () -> Unit = {},
) {
    val g = grappin
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(g.errorSoft).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val why = AdultReadWhy.of(code)
        val diag = stringResource(R.string.adx_diag, code)
        if (sessionActive) {
            Text(stringResource(R.string.adx_web_still_title), color = g.onErrorSoft, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
            Text(stringResource(R.string.adx_web_still_body), color = g.onErrorSoft, fontSize = 12.sp)
            AdultCodeBadge(code, color = g.onErrorSoft, compact = true, display = stringResource(R.string.adx_web_still_code, diag), modifier = Modifier.fillMaxWidth())
        } else {
            Text(stringResource(R.string.adx_site_fail, site.label), color = g.onErrorSoft, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
            Text(readWhyText(why, AdultReadWhy.status(code)), color = g.onErrorSoft, fontSize = 12.sp)
            if (why.tryOtherConnection) Text(stringResource(R.string.adx_hint_connection), color = g.onErrorSoft, fontSize = 12.sp)
            // The code (and the structure signature that may follow it): readable, and a long press copies it, and only it.
            AdultCodeBadge(code, color = g.onErrorSoft, compact = true, display = diag, modifier = Modifier.fillMaxWidth())
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(23.dp)).background(g.errorStrong).clickable(role = Role.Button, onClick = onRetry).padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.adx_retry), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            if (sessionActive) {
                Box(
                    Modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(23.dp)).background(g.errorStrong).clickable(role = Role.Button, onClick = onErase).padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(R.string.adx_web_erase_session), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            } else if (onBrowser != null) {
                AdultBrowserButton(onBrowser, Modifier.weight(1f))
            }
        }
        if (onBrowser != null) {
            Text(
                stringResource(if (sessionActive) R.string.adx_web_still_again else R.string.adx_web_failed_note), color = g.onErrorSoft, fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (sessionActive) AdultBrowserButton(onBrowser, Modifier.fillMaxWidth().padding(top = 6.dp), quiet = true)
        }
    }
}

@Composable
internal fun Dot(filled: Boolean, color: Color, ring: Color) {
    Box(Modifier.size(16.dp).clip(CircleShape).then(if (filled) Modifier.background(color) else Modifier.border(2.dp, ring, CircleShape)))
}

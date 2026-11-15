package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.reader.ReaderTheme
import app.grappin.reader.ReadingDuration

/** The colours of a "resume reading" card: the ones of the book's reading theme, so that it feels like the page it leads to. */
data class BookCardColors(
    val bg: Color, val bgEnd: Color, val text: Color, val muted: Color, val label: Color, val percent: Color,
    val button: Color, val onButton: Color, val track: Color, val outline: Color? = null,
)

fun bookCardColors(theme: ReaderTheme): BookCardColors = when (theme) {
    ReaderTheme.SEPIA -> BookCardColors(
        Color(0xFFF2E8D5), Color(0xFFCDB78F), Color(0xFF2A2015), Color(0xFF6A5A40), Color(0xFF7A5A20), Color(0xFF9A6200),
        Color(0xFF2A2015), Color(0xFFFBF6E9), Color.Black.copy(alpha = 0.12f),
    )
    ReaderTheme.PAPER -> BookCardColors(
        Color(0xFFF7F3EA), Color(0xFFE2DAC6), Color(0xFF1A1C24), Color(0xFF6E7489), Color(0xFF8A5A10), Color(0xFF9A6200),
        Color(0xFF1A1C24), Color(0xFFF7F3EA), Color.Black.copy(alpha = 0.12f),
    )
    ReaderTheme.LIGHT -> BookCardColors(
        Color(0xFFFFFFFF), Color(0xFFE4E6EC), Color(0xFF121212), Color(0xFF6B7080), Color(0xFF8A5A10), Color(0xFF9A6200),
        Color(0xFF121212), Color(0xFFFFFFFF), Color.Black.copy(alpha = 0.12f),
    )
    // True black would vanish into the app's own black: a lifted dark surface with a fine outline.
    ReaderTheme.NIGHT -> BookCardColors(
        Color(0xFF1B1D28), Color(0xFF10121A), Color(0xFFD9DBE3), Color(0xFF8A90A4), Color(0xFFFFB547), Color(0xFFFFB547),
        Color(0xFFFFB547), Color(0xFF12141F), Color.White.copy(alpha = 0.16f), outline = Color.White.copy(alpha = 0.14f),
    )
}

/** Height of the pill and the gap under it: what the lists leave free above the mini-player. */
val ResumePillHeight = 44.dp

/**
 * The slim "Resume · title · 56 % ›" bar above the mini-player. Tap opens the book at its position; the cross or a swipe down hides it.
 */
@Composable
fun ResumePill(b: BookResume, theme: ReaderTheme, onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val c = bookCardColors(theme)
    val e = b.book.entry
    val shape = RoundedCornerShape(16.dp)
    val desc = stringResource(R.string.book_resume_desc, e.title, b.book.percent)
    Row(
        modifier.padding(horizontal = 20.dp).fillMaxWidth().height(ResumePillHeight)
            .shadow(6.dp, shape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(shape).background(c.bg).then(if (c.outline != null) Modifier.border(1.dp, c.outline, shape) else Modifier)
            .pointerInput(Unit) {
                var drag = 0f
                detectVerticalDragGestures(
                    onDragStart = { drag = 0f },
                    onDragEnd = { if (drag > 24.dp.toPx()) onDismiss() },
                    onVerticalDrag = { _, dy -> drag += dy },
                )
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClickLabel = stringResource(R.string.lib_resume), onClick = onOpen)
                .semantics(mergeDescendants = true) { contentDescription = desc }.padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EntryArt(e, Modifier.size(width = 24.dp, height = 32.dp), RoundedCornerShape(4.dp), book = false)
            Text(
                stringResource(R.string.book_resume_pill, e.title), Modifier.weight(1f), color = c.text, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text("${b.book.percent} %", color = c.percent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = c.text)
        }
        val hide = stringResource(R.string.book_resume_dismiss)
        Box(
            Modifier.width(40.dp).fillMaxHeight().clickable(role = Role.Button, onClickLabel = hide, onClick = onDismiss).semantics { contentDescription = hide },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Close, null, Modifier.size(16.dp), tint = c.muted) }
    }
}

/** The big home card: the book's cover, title, where it stands, and a "Read" button. */
@Composable
fun ResumePoster(b: BookResume, theme: ReaderTheme, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val c = bookCardColors(theme)
    val e = b.book.entry
    val shape = RoundedCornerShape(22.dp)
    val desc = stringResource(R.string.book_resume_desc, e.title, b.book.percent)
    val left = b.left?.let { stringResource(R.string.reader_time_left, durationText(it)) }
    val sub = listOfNotNull(b.chapter, left).joinToString(" · ").ifEmpty { "${b.book.percent} %" }
    Box(
        modifier.fillMaxWidth().height(230.dp).clip(shape).background(Brush.linearGradient(listOf(c.bg, c.bgEnd)))
            .then(if (c.outline != null) Modifier.border(1.dp, c.outline, shape) else Modifier)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.lib_resume), onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = desc },
    ) {
        Text(
            stringResource(R.string.book_resume_label), Modifier.padding(start = 20.dp, top = 18.dp).semantics { heading() },
            color = c.label, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, maxLines = 1,
        )
        EntryArt(
            e, Modifier.padding(start = 20.dp, top = 44.dp).size(width = 110.dp, height = 150.dp).shadow(10.dp, RoundedCornerShape(8.dp)),
            RoundedCornerShape(8.dp), book = true,
        )
        Column(Modifier.padding(start = 148.dp, top = 52.dp, end = 16.dp)) {
            Text(e.title, color = c.text, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 24.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(sub, Modifier.padding(top = 6.dp), color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.padding(top = 14.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(c.track)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(b.book.fraction.coerceIn(0f, 1f)).background(Color(0xFFFFB547)))
            }
            Box(
                Modifier.padding(top = 16.dp).height(38.dp).clip(RoundedCornerShape(19.dp)).background(c.button).padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.book_resume_read), color = c.onButton, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
        }
    }
}

@Composable
private fun durationText(d: ReadingDuration): String = when {
    d.isUnderAMinute -> stringResource(R.string.reader_duration_lt1)
    d.hours == 0 -> stringResource(R.string.reader_duration_m, d.minutes)
    d.minutes == 0 -> stringResource(R.string.reader_duration_h, d.hours)
    else -> stringResource(R.string.reader_duration_hm, d.hours, d.minutes)
}

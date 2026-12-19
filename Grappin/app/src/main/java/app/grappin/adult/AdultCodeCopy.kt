package app.grappin.adult

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import app.grappin.R

/**
 * The one write to the clipboard of the section: the failure code of a video ("M3-P403"), so that it can be sent to the developer. The
 * text is the code and nothing else (no address, no title), and the clip is flagged sensitive so that the system does not show a preview of
 * it in its own clipboard UI. Nothing else of the section ever writes the clipboard.
 */
object AdultCodeCopy {
    private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

    /**
     * What is copied: the code and the numbers of its structure signature, never the page's own words ("XH-L · «Title» · 0/212" gives
     * "XH-L · 0/212"): those are shown on the screen only.
     */
    internal fun clipText(shown: String): String = shown.replace(Regex(""" · «[^»]*»"""), "").replace(Regex("""\s+"""), " ").trim()

    /** How a screen reader says the code: letter by letter and digit by digit ("M 3, P 4 0 3"), the rest of the line as it is. */
    internal fun spoken(shown: String): String {
        val head = shown.substringBefore(' ')
        val spelled = head.split('-').joinToString(", ") { part -> part.toList().joinToString(" ") }
        return spelled + shown.substring(head.length)
    }

    fun copy(ctx: Context, shown: String) {
        val code = clipText(shown)
        runCatching {
            val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
            val clip = ClipData.newPlainText("", code)
            clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
            cm.setPrimaryClip(clip)
        }
    }
}

/** The failure code, large and readable; a long press copies it (and only it). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AdultCodeBadge(code: String, modifier: Modifier = Modifier, color: Color = Color.White, compact: Boolean = false, display: String = code) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val copy = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); AdultCodeCopy.copy(ctx, code) }
    val spoken = AdultCodeCopy.spoken(code)
    if (compact) {
        val said = display.replace(code, spoken)
        Text(
            display, color = color, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
            modifier = modifier.semantics { contentDescription = said }.combinedClickable(role = Role.Button, onLongClickLabel = stringResource(R.string.adx_code_copy), onClick = {}, onLongClick = { copy() }),
        )
        return
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            code, color = color, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { contentDescription = spoken }.clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.14f))
                .combinedClickable(role = Role.Button, onLongClickLabel = stringResource(R.string.adx_code_copy), onClick = {}, onLongClick = { copy() })
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Text(stringResource(R.string.adx_code_copy_hint), color = color.copy(alpha = 0.6f), fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    }
}

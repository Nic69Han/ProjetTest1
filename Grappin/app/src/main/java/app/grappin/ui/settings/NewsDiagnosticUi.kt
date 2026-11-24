package app.grappin.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import app.grappin.R
import app.grappin.explorer.NewsDiagnostics
import app.grappin.explorer.NewsSourceId
import app.grappin.ui.labelRes

/** The name of a source of the Actus, as the diagnostic page lists it (the services' own names are not translated). */
internal fun NewsSourceId.diagLabelRes(): Int = when (this) {
    NewsSourceId.YOUTUBE_TV -> R.string.news_diag_src_tv
    NewsSourceId.YOUTUBE_KIOSK -> R.string.news_diag_src_kiosk
    NewsSourceId.SOUNDCLOUD_KIOSK -> R.string.news_diag_src_sc
    NewsSourceId.DAILYMOTION -> R.string.news_diag_src_dm
    NewsSourceId.YOUTUBE_FEEDS -> R.string.news_diag_src_feeds
    NewsSourceId.YOUTUBE_SEARCH -> R.string.news_diag_src_search
}

/**
 * "Diagnostic des actualités": per source, what it answered at the last refresh of the news page (a number of videos or a short error code), and the
 * region it was asked for. Read from memory on the phone; nothing is sent.
 */
@Composable
internal fun NewsDiagnosticSheet(onClose: () -> Unit) {
    val entries = remember { NewsDiagnostics.snapshot() }
    val context = remember { NewsDiagnostics.context() }
    val text = buildString {
        append(stringResource(R.string.news_diag_intro))
        if (context != null) append("\n\n").append(stringResource(R.string.news_diag_region, context.gl, context.hl, context.lists))
        if (entries.isEmpty()) append("\n\n").append(stringResource(R.string.news_diag_none))
        for (e in entries) {
            append("\n\n").append(stringResource(e.source.diagLabelRes())).append('\n')
            val code = e.code
            val status = when {
                code != null -> stringResource(R.string.news_diag_error, code)
                e.items > 0 -> stringResource(R.string.news_diag_ok, e.items)
                else -> stringResource(R.string.news_diag_empty)
            }
            append(status)
            if (e.total > 1) append(' ').append(stringResource(R.string.news_diag_parts, e.ok, e.total))
            append('\n').append(stringResource(R.string.news_diag_cat, stringResource(e.category.labelRes())))
        }
    }
    InfoSheet(stringResource(R.string.news_diag_title), text, onClose)
}

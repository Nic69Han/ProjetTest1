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
        if (context != null && context.gl.isNotEmpty()) append("\n\n").append(stringResource(R.string.news_diag_region, context.gl, context.hl, context.lists))
        context?.metered?.let { append('\n').append(stringResource(if (it) R.string.news_diag_net_mobile else R.string.news_diag_net_wifi)) }
        if (entries.isEmpty()) append("\n\n").append(stringResource(R.string.news_diag_none))
        for (e in entries) {
            append("\n\n").append(stringResource(e.source.diagLabelRes())).append('\n')
            val code = e.code
            // What it gave and what went wrong are both told (some channels can fail while the others answer).
            val status = buildList {
                if (e.items > 0) add(stringResource(R.string.news_diag_ok, e.items))
                if (code != null) add(stringResource(R.string.news_diag_error, code))
                if (isEmpty()) add(stringResource(R.string.news_diag_empty))
            }.joinToString(" · ")
            append(status)
            if (e.total > 0) append('\n').append(stringResource(R.string.news_diag_counts, e.total, e.ok, (e.total - e.ok).coerceAtLeast(0)))
            append('\n').append(stringResource(R.string.news_diag_cat, stringResource(e.category.labelRes())))
        }
    }
    InfoSheet(stringResource(R.string.news_diag_title), text, onClose)
}

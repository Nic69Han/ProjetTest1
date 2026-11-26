package app.grappin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.discover.BooksMessage
import app.grappin.discover.BooksNotice
import app.grappin.discover.CatalogueProgress
import app.grappin.discover.CatalogueState

/**
 * The line above a list that does not come from the live catalogue. In the Explorer ([neutral]) no source is named; the Discover page keeps its own
 * wording for the copies it already had.
 */
fun booksNoticeRes(n: BooksNotice, neutral: Boolean): Int = when (n) {
    BooksNotice.SITE_DOWN_LOCAL -> R.string.books_notice_local
    BooksNotice.SITE_DOWN_SAVED -> if (neutral) R.string.books_notice_saved else R.string.disc_books_down_saved
    BooksNotice.SITE_DOWN_SELECTION -> if (neutral) R.string.books_notice_selection else R.string.disc_books_down
    BooksNotice.OFFLINE_SELECTION -> R.string.disc_books_offline_seed
    BooksNotice.OFFLINE_COPY -> R.string.disc_offline_copy
    BooksNotice.COMPLETE_READY -> R.string.books_cat_ready
}

/** The message of a page that has nothing to show: no connection, or the catalogue (not the connection) is down. [offline] is the screen's own wording for the first case. */
@Composable
fun booksProblemText(message: BooksMessage, offline: Int): String =
    stringResource(if (message == BooksMessage.CATALOGUE_DOWN) R.string.books_catalogue_down else offline)

/** The notice and its "Réessayer", which asks the live catalogue again. */
@Composable
fun BooksNoticeRow(notice: BooksNotice, neutral: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(booksNoticeRes(notice, neutral)), color = g.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        DiscoverButton(stringResource(if (notice == BooksNotice.COMPLETE_READY) R.string.books_cat_refresh else R.string.disc_retry), LibGlyphs.Retry, primary = false, onClick = onRetry)
    }
}

/**
 * The status of the full catalogue while it is made for the first time, from the copy packed in the app (a few seconds, once): one calm line and a bar,
 * or what went wrong with a "Réessayer" button. It sits above a list that is already shown (the selection, the other places): nobody waits behind it.
 * [retry] false: the list already has its own "Réessayer" (which asks for the catalogue too), so this one is not shown twice.
 */
@Composable
fun CatalogueStatus(p: CatalogueProgress, onRetry: () -> Unit, modifier: Modifier = Modifier, retry: Boolean = true) {
    val g = grappin
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            p.state == CatalogueState.UNAVAILABLE -> {
                Text(
                    if (p.failure == app.grappin.discover.CatalogueCodes.NO_SPACE) stringResource(R.string.books_cat_no_space) else stringResource(R.string.books_cat_failed, p.failure ?: "error"), color = g.muted, fontSize = 13.sp, lineHeight = 18.sp,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (retry) DiscoverButton(stringResource(R.string.disc_retry), LibGlyphs.Retry, primary = false, onClick = onRetry)
            }
            else -> {
                val f = p.fraction
                val cd = if (f != null) stringResource(R.string.books_cat_bar_cd, (f * 100).toInt()) else stringResource(R.string.books_cat_bar_cd_wait)
                Text(stringResource(R.string.books_cat_index), color = g.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                val bar = Modifier.fillMaxWidth().clip(RoundedCornerShape(99.dp)).semantics { contentDescription = cd }
                if (f != null) LinearProgressIndicator(progress = { f }, modifier = bar, color = g.amber, trackColor = g.surface2)
                else LinearProgressIndicator(modifier = bar, color = g.amber, trackColor = g.surface2)
            }
        }
    }
}

/** True while the status above has something to say (the copy is being made, or its making failed). */
fun CatalogueProgress.visible(): Boolean = state == CatalogueState.PREPARING || state == CatalogueState.UNAVAILABLE

package app.grappin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.discover.BooksMessage
import app.grappin.discover.BooksNotice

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
        DiscoverButton(stringResource(R.string.disc_retry), LibGlyphs.Retry, primary = false, onClick = onRetry)
    }
}

/** "Préparation du catalogue…": the local copy is being made for the first time (a few seconds). */
@Composable
fun CataloguePreparing(modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DiscoverSpinner()
        Text(stringResource(R.string.books_catalogue_preparing), color = grappin.muted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 24.dp))
    }
}

package app.grappin.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.grappin.R
import app.grappin.discover.BookPhase
import app.grappin.discover.FreeBookState
import app.grappin.util.Format

/**
 * The words under a book (a tile, a row, a pill): "Read ›", where its download is, or why it stopped. A download is never a bare "0 %":
 * it says it is connecting, that it waits for Wi-Fi, that it tries another source, or how much arrived.
 */
@Composable
fun bookLabel(st: FreeBookState): String = when (st) {
    is FreeBookState.Downloading -> when (st.phase) {
        BookPhase.WAITING_WIFI -> stringResource(R.string.disc_book_wifi)
        BookPhase.CONNECTING -> stringResource(R.string.dl_connecting)
        BookPhase.NOTE -> st.note.orEmpty()
        BookPhase.RECEIVING -> stringResource(R.string.disc_book_receiving, Format.size(st.bytes))
        BookPhase.PERCENT -> stringResource(R.string.disc_book_downloading, (st.fraction * 100).toInt())
    }
    is FreeBookState.FailedWith -> stringResource(R.string.disc_book_failed_retry, st.reason)
    FreeBookState.Failed -> stringResource(R.string.disc_retry)
    else -> stringResource(R.string.disc_book_read)
}

/** The veil over a cover while its book is downloading: a ring that fills when the size is known, a spinning one while it is not. */
@Composable
fun BookBusyOverlay(st: FreeBookState.Downloading, amber: Color, modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        if (st.phase == BookPhase.PERCENT) CircularProgressIndicator(progress = { st.fraction.coerceAtLeast(0.03f) }, color = amber, strokeWidth = 3.dp)
        else CircularProgressIndicator(color = amber, strokeWidth = 3.dp)
    }
}

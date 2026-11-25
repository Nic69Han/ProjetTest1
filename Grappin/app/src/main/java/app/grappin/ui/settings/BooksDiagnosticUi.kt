package app.grappin.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import app.grappin.R
import app.grappin.discover.CatalogueDiagnostics

/** "Catalogue des livres": what the last preparation of the full books catalogue did (the number of books or the code of its failure, the bytes, how long). */
@Composable
internal fun BooksDiagnosticSheet(onClose: () -> Unit) {
    val last = remember { CatalogueDiagnostics.last() }
    val text = buildString {
        append(stringResource(R.string.books_diag_intro))
        if (last == null) append("\n\n").append(stringResource(R.string.books_diag_none))
        else {
            append("\n\n").append(if (last.ok) stringResource(R.string.books_diag_ok, last.books) else stringResource(R.string.books_diag_error, last.code.orEmpty()))
            append('\n').append(stringResource(R.string.books_diag_bytes, android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, last.bytes), "%.1f".format(last.ms / 1000.0)))
        }
    }
    InfoSheet(stringResource(R.string.books_diag_title), text, onClose)
}

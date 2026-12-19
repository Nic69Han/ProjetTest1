package app.grappin.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.grappin.R
import app.grappin.discover.BundledCatalogue
import app.grappin.discover.CatalogueDiagnostics
import app.grappin.discover.GutenbergIndex
import app.grappin.discover.LocalCatalogue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Catalogue des livres": where the full books catalogue comes from (the copy included in the app, or an update), how many books it has, and what the
 * last preparation did (the number of books or the code of its failure, the bytes, how long). It stays on the phone and is never sent anywhere.
 */
@Composable
internal fun BooksDiagnosticSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val last = remember { CatalogueDiagnostics.last() }
    // The header of the index file is read off the main thread.
    var info by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    LaunchedEffect(Unit) { info = withContext(Dispatchers.IO) { GutenbergIndex.peek(File(ctx.filesDir, "discover/catalogue/${LocalCatalogue.FILE}")) } }
    val index = info
    val text = buildString {
        append(stringResource(R.string.books_diag_intro))
        if (index != null) {
            val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(index.first))
            append("\n\n").append(stringResource(R.string.books_diag_ok, index.second))
            append('\n').append(stringResource(if (index.first == BundledCatalogue.BUILT_AT) R.string.books_diag_src_bundled else R.string.books_diag_src_refresh, date))
        }
        if (last == null) { if (index == null) append("\n\n").append(stringResource(R.string.books_diag_none)) }
        else {
            append("\n\n").append(if (last.ok) stringResource(R.string.books_diag_ok, last.books) else stringResource(R.string.books_diag_error, last.code.orEmpty()))
            append('\n').append(stringResource(R.string.books_diag_bytes, android.text.format.Formatter.formatShortFileSize(ctx, last.bytes), "%.1f".format(last.ms / 1000.0)))
        }
    }
    InfoSheet(stringResource(R.string.books_diag_title), text, onClose)
}

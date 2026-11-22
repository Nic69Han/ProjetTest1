package app.grappin.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import app.grappin.R
import app.grappin.util.FileNames
import java.io.File

object FileActions {
    /** A content:// location as it is; a path (an earlier install's file in Download/Grappin) through the FileProvider. */
    internal fun toUri(ctx: Context, location: String): Uri =
        if (location.startsWith("content://")) Uri.parse(location)
        else FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", File(location))

    private fun mimeOf(ctx: Context, name: String): String =
        (ctx.applicationContext as app.grappin.GrappinApp).container.fileStore.guessMime(name)

    /** A file whose name tells nothing (no extension, or one without a known type) may still be an EPUB: its stored type is looked at. */
    internal fun needsTypeProbe(fileName: String, guessedMime: String): Boolean =
        guessedMime.equals("application/octet-stream", ignoreCase = true) || FileNames.extension(fileName).isNullOrEmpty()

    private fun openInReader(ctx: Context, location: String) {
        // An EPUB opens in the built-in reader (its own task: music and picture-in-picture are left alone).
        try {
            ctx.startActivity(app.grappin.reader.ReaderActivity.intent(ctx, location).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(ctx, R.string.dl_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openOutside(ctx: Context, location: String, fileName: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW)
                .setDataAndType(toUri(ctx, location), mimeOf(ctx, FileNames.sanitize(fileName)))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(ctx, R.string.dl_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun open(ctx: Context, location: String, fileName: String) {
        if (app.grappin.reader.ReaderLogic.isEpub(fileName, null)) { openInReader(ctx, location); return }
        if (needsTypeProbe(fileName, mimeOf(ctx, FileNames.sanitize(fileName)))) {
            // An EPUB without its extension: the type the system stores for the file tells (a query: never on the main thread).
            val appCtx = ctx.applicationContext
            Thread {
                val type = try { appCtx.contentResolver.getType(toUri(appCtx, location)) } catch (e: Exception) { null }
                val epub = app.grappin.reader.ReaderLogic.isEpub(null, type)
                // Back on the main thread: a failure is told with a Toast, which needs a Looper.
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (epub) openInReader(appCtx, location) else openOutside(appCtx, location, fileName)
                }
            }.start()
            return
        }
        openOutside(ctx, location, fileName)
    }

    fun share(ctx: Context, location: String, fileName: String) {
        try {
            val send = Intent(Intent.ACTION_SEND)
                .setType(mimeOf(ctx, FileNames.sanitize(fileName)))
                .putExtra(Intent.EXTRA_STREAM, toUri(ctx, location))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(send, fileName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            app.grappin.comfort.InviteCenter.get(ctx).shared()
        } catch (e: Exception) {
            Toast.makeText(ctx, R.string.dl_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /** Several files at once: one sharing sheet; a single file is shared as before. */
    fun shareMany(ctx: Context, files: List<Pair<String, String>>) {
        if (files.isEmpty()) return
        if (files.size == 1) { share(ctx, files[0].first, files[0].second); return }
        try {
            val uris = ArrayList<Uri>(files.map { toUri(ctx, it.first) })
            val types = files.map { mimeOf(ctx, FileNames.sanitize(it.second)) }.distinct()
            val send = Intent(Intent.ACTION_SEND_MULTIPLE)
                .setType(types.singleOrNull() ?: "*/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            app.grappin.comfort.InviteCenter.get(ctx).shared()
        } catch (e: Exception) {
            Toast.makeText(ctx, R.string.dl_open_failed, Toast.LENGTH_SHORT).show()
        }
    }
}

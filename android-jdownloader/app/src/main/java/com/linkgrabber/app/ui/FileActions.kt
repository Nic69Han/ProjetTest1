package com.linkgrabber.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import com.linkgrabber.app.R
import com.linkgrabber.app.util.FileNames
import java.io.File

object FileActions {
    private fun toUri(ctx: Context, location: String): Uri =
        if (location.startsWith("content://")) Uri.parse(location)
        else FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", File(location))

    private fun mimeOf(ctx: Context, name: String): String =
        (ctx.applicationContext as com.linkgrabber.app.LinkGrabberApp).container.fileStore.guessMime(name)

    fun open(ctx: Context, location: String, fileName: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW)
                .setDataAndType(toUri(ctx, location), mimeOf(ctx, FileNames.sanitize(fileName)))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(ctx, R.string.dl_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun share(ctx: Context, location: String, fileName: String) {
        try {
            val send = Intent(Intent.ACTION_SEND)
                .setType(mimeOf(ctx, FileNames.sanitize(fileName)))
                .putExtra(Intent.EXTRA_STREAM, toUri(ctx, location))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(send, fileName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(ctx, R.string.dl_open_failed, Toast.LENGTH_SHORT).show()
        }
    }
}

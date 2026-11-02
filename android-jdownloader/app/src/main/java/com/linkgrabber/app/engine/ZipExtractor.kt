package com.linkgrabber.app.engine

import com.linkgrabber.app.util.FileNames
import com.linkgrabber.app.util.ZipPaths
import java.io.File
import java.util.zip.ZipFile

object ZipExtractor {
    /** Extracts [zip] into Downloads/LinkGrabber/[relDir]; returns the number of extracted files. */
    fun extract(zip: File, store: FileStore, relDir: String): Int {
        var count = 0
        ZipFile(zip).use { zf ->
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory) continue
                val safe = ZipPaths.safeEntryPath(e.name) ?: continue
                val dirPart = safe.substringBeforeLast('/', "")
                val name = safe.substringAfterLast('/')
                val target = listOf(relDir, dirPart).filter { it.isNotEmpty() }.joinToString("/")
                val out = store.openOutput(target, name, store.guessMime(name))
                try {
                    zf.getInputStream(e).use { it.copyTo(out.stream, 64 * 1024) }
                } catch (ex: Exception) {
                    out.abort(); throw ex
                }
                out.finish()
                count++
            }
        }
        return count
    }

    fun isZip(name: String, mime: String?): Boolean =
        FileNames.extension(name) == "zip" || mime == "application/zip" || mime == "application/x-zip-compressed"
}

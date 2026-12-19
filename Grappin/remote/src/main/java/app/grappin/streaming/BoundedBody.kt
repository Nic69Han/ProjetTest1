package app.grappin.streaming

import okhttp3.ResponseBody
import java.io.IOException

/** Reads a response body as text without ever holding more than a set size: a larger answer is an error, not a truncated document. */
object BoundedBody {
    /** Largest page, feed or JSON document read for streaming, charts, radio and books (see [BodyLimits]). */
    const val MAX_TEXT = BodyLimits.MAX_TEXT

    /** Largest podcast feed (see [BodyLimits]). */
    const val MAX_FEED = BodyLimits.MAX_FEED

    @Throws(IOException::class)
    fun text(body: ResponseBody?, maxBytes: Long = MAX_TEXT): String {
        val source = body?.source() ?: return ""
        // One byte more than allowed: when it is there, the body is too large (a cut-off JSON would otherwise parse as "nothing").
        source.request(maxBytes + 1)
        if (source.buffer.size > maxBytes) throw IOException("response too large")
        // The charset the server declares (UTF-8 otherwise), without a leading byte-order mark: what the whole-body read did before.
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        return source.buffer.clone().readString(charset).removePrefix("﻿")
    }
}

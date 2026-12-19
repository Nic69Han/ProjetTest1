package app.grappin.engine.newpipe

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException

/**
 * The extractor's HTTP layer, on the app's OkHttp stack. Blocking, like the extractor expects: it is only ever called from
 * [NewPipeEngine] on the IO dispatcher. A "too many requests" answer (429) is a [ReCaptchaException]: the callers then fall back to yt-dlp.
 */
class NewPipeDownloader(private val client: OkHttpClient, private val userAgent: String = USER_AGENT) : Downloader() {

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val method = request.httpMethod()
        val data = request.dataToSend()
        val body = when {
            data != null -> data.toRequestBody(null)
            method.equals("POST", true) || method.equals("PUT", true) -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        val builder = okhttp3.Request.Builder().url(request.url()).method(method, body)
            .header("User-Agent", userAgent)
        // Headers are replaced, not added: a header the extractor sets (user agent, content type, ...) wins over the default.
        for ((name, values) in request.headers()) {
            builder.removeHeader(name)
            for (v in values) builder.addHeader(name, v)
        }
        client.newCall(builder.build()).execute().use { r ->
            if (r.code == 429) throw ReCaptchaException("reCaptcha Challenge requested", request.url())
            val text = app.grappin.streaming.BoundedBody.text(r.body, MAX_BODY)
            return Response(r.code, r.message, r.headers.toMultimap(), text, r.request.url.toString())
        }
    }

    companion object {
        /** A desktop browser, as the NewPipe app sends (the extractor overrides it where a site wants another one). */
        /** The extractor's pages and player answers are far smaller than this; a larger answer is refused instead of filling the memory. */
        const val MAX_BODY = 16L * 1024 * 1024

        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    }
}

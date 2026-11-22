package app.grappin.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import app.grappin.explorer.PodcastEnclosures
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream

/**
 * The player's network source: a podcast episode's file (an address [PodcastEnclosures] knows) is read through [podcast], whose client checks every
 * hop with the podcast guard (https, a public host, the IP actually connected to, at most three redirects); everything else through [default].
 * The player's own HTTP stack follows redirects by itself, also to http, which no check made before playing could cover.
 */
@OptIn(UnstableApi::class)
class PodcastAwareDataSourceFactory(private val default: DataSource.Factory, private val podcast: DataSource.Factory) : DataSource.Factory {
    override fun createDataSource(): DataSource = Routing(default.createDataSource(), podcast.createDataSource())

    private class Routing(private val default: DataSource, private val podcast: DataSource) : DataSource {
        private var current: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            default.addTransferListener(transferListener)
            podcast.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val url = dataSpec.uri.toString().toHttpUrlOrNull()
            val source = if (url != null && PodcastEnclosures.isRegistered(url)) podcast else default
            current = source
            return source.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = checkNotNull(current).read(buffer, offset, length)
        override fun getUri(): Uri? = current?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()
        override fun close() { val c = current; current = null; c?.close() }
    }
}

/** A minimal HTTP source on OkHttp (ranges, the length the server says), so that a podcast file is read through the guarded client. */
@OptIn(UnstableApi::class)
class OkHttpPodcastDataSource(private val client: OkHttpClient) : BaseDataSource(/* isNetwork = */ true) {
    class Factory(private val client: OkHttpClient) : DataSource.Factory {
        override fun createDataSource(): DataSource = OkHttpPodcastDataSource(client)
    }

    private var spec: DataSpec? = null
    private var response: Response? = null
    private var stream: InputStream? = null
    private var remaining: Long = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        transferInitializing(dataSpec)
        val pos = dataSpec.position
        val len = dataSpec.length
        val b = Request.Builder().url(dataSpec.uri.toString()).header("Accept-Encoding", "identity")
        dataSpec.httpRequestHeaders.forEach { (k, v) -> b.header(k, v) }
        if (pos != 0L || len != C.LENGTH_UNSET.toLong()) b.header("Range", if (len == C.LENGTH_UNSET.toLong()) "bytes=$pos-" else "bytes=$pos-${pos + len - 1}")
        val r = try {
            client.newCall(b.build()).execute()
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException(e, dataSpec, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, HttpDataSource.HttpDataSourceException.TYPE_OPEN)
        }
        response = r
        if (!r.isSuccessful) {
            val code = r.code
            val headers = r.headers.toMultimap()
            r.close(); response = null
            if (code == 416) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            throw HttpDataSource.InvalidResponseCodeException(code, r.message, null, headers, dataSpec, ByteArray(0))
        }
        val body = r.body ?: run { r.close(); response = null; throw HttpDataSource.HttpDataSourceException(dataSpec, PlaybackException.ERROR_CODE_IO_UNSPECIFIED, HttpDataSource.HttpDataSourceException.TYPE_OPEN) }
        val s = body.byteStream()
        stream = s
        // A server that ignores the range answers the whole file: its start is skipped.
        val skip = if (r.code == 200 && pos != 0L) pos else 0L
        try { skipFully(s, skip) } catch (e: IOException) { close(); throw e }
        remaining = when {
            len != C.LENGTH_UNSET.toLong() -> len
            body.contentLength() >= 0 -> body.contentLength() - skip
            else -> C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    private fun skipFully(s: InputStream, n: Long) {
        var left = n
        val buf = ByteArray(8 * 1024)
        while (left > 0) {
            val r = s.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (r < 0) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            left -= r
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        var want = length
        if (remaining != C.LENGTH_UNSET.toLong()) {
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            want = minOf(want.toLong(), remaining).toInt()
        }
        val n = try {
            checkNotNull(stream).read(buffer, offset, want)
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException(e, checkNotNull(spec), PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, HttpDataSource.HttpDataSourceException.TYPE_READ)
        }
        if (n < 0) return C.RESULT_END_OF_INPUT
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = response?.request?.url?.toString()?.let(Uri::parse)
    override fun getResponseHeaders(): Map<String, List<String>> = response?.headers?.toMultimap() ?: emptyMap()

    override fun close() {
        val wasOpen = opened
        opened = false
        stream = null
        response?.close()
        response = null
        if (wasOpen) transferEnded()
    }
}

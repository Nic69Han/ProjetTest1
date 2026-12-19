@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.grappin.player

import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * The network source streamed items are read from: HTTP with the headers the site asked for, and a podcast episode's file through the guarded client.
 * One definition for the player's service and for the preloading, so that what is warmed in the stream cache is fetched the very same way as when it plays.
 */
object StreamUpstream {
    fun create(plainClient: OkHttpClient): DataSource.Factory {
        val upstream = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000)
        val withHeaders = ResolvingDataSource.Factory(upstream, object : ResolvingDataSource.Resolver {
            override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
                val h = StreamHeaders.forUrl(dataSpec.uri.toString())
                return if (h.isEmpty()) dataSpec else dataSpec.withAdditionalHeaders(h)
            }
        })
        // A podcast episode's file is read through the guarded client instead: every redirect and the address connected to are checked (see PodcastGuard).
        val podcastClient = plainClient.newBuilder()
            .addNetworkInterceptor(app.grappin.explorer.PodcastGuard { true }).followRedirects(true).followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
        return PodcastAwareDataSourceFactory(withHeaders, OkHttpPodcastDataSource.Factory(podcastClient))
    }
}

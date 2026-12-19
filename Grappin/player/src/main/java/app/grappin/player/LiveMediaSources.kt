@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.grappin.player

import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Chooses how an item is read: a live stream (a radio) goes straight to the network, anything else through the temporary stream cache.
 * A live stream never ends, so caching it would only fill the cache with audio nobody replays.
 */
class LiveAwareMediaSourceFactory(private val cached: MediaSource.Factory, private val direct: MediaSource.Factory) : MediaSource.Factory {
    override fun setDrmSessionManagerProvider(p: DrmSessionManagerProvider): MediaSource.Factory {
        cached.setDrmSessionManagerProvider(p); direct.setDrmSessionManagerProvider(p); return this
    }

    override fun setLoadErrorHandlingPolicy(p: LoadErrorHandlingPolicy): MediaSource.Factory {
        cached.setLoadErrorHandlingPolicy(p); direct.setLoadErrorHandlingPolicy(p); return this
    }

    override fun getSupportedTypes(): IntArray = cached.supportedTypes

    override fun createMediaSource(item: MediaItem): MediaSource =
        (if (isLive(item)) direct else cached).createMediaSource(item)

    companion object {
        fun isLive(item: MediaItem): Boolean = item.mediaMetadata.extras?.getBoolean(PlayerMediaItems.EXTRA_LIVE, false) == true
    }
}

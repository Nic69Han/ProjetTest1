package app.grappin.player

import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/**
 * The player of the media session: the same ExoPlayer, whose metadata can carry more than the player knows (a picture made from the file, the
 * song a live radio plays). The app extends it for what only it can compute.
 */
open class SessionFacadePlayer(player: ExoPlayer) : ForwardingPlayer(player) {
    private val raw = ArrayList<Player.Listener>()

    /** A picture made from the file of the current item (media id, JPEG bytes), for an item that has none: notification and lock screen. */
    @Volatile var localArt: Pair<String, ByteArray>? = null

    /**
     * What the live station of the current item says it plays (media id, its ICY title). The player itself never shows it: the item's own
     * title (the station's name) always wins its metadata merge. Set from the service; only ever for a live item.
     */
    @Volatile var liveTitle: Pair<String, String>? = null

    override fun getMediaMetadata(): MediaMetadata {
        var md = super.getMediaMetadata()
        val art = localArt
        if (art != null && md.artworkData == null && currentMediaItem?.mediaId == art.first) {
            md = md.buildUpon().setArtworkData(art.second, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
        }
        return md
    }

    override fun addListener(listener: Player.Listener) { raw.add(listener); super.addListener(listener) }
    override fun removeListener(listener: Player.Listener) { raw.remove(listener); super.removeListener(listener) }

    /** Tells the session (and through it the notification and the app) that the metadata changed. Main thread. */
    fun metadataChanged() {
        val md = mediaMetadata
        val events = Player.Events(FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build())
        for (l in raw.toList()) { l.onMediaMetadataChanged(md); l.onEvents(this, events) }
    }
}

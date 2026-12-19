package app.grappin.player

import app.grappin.data.DownloadKind

/** The media is protected: it is never streamed (nor downloaded). */
class ProtectedStreamException : Exception("protected media")

/** What it takes to turn a streamed item into the normal download of that item (same tags, cover and format as the flow it came from). */
data class KeepTemplate(
    val dlKind: DownloadKind,
    val packageName: String,
    val fileName: String,
    val ytdlpOptions: String? = null,
    val headers: String? = null,
    val mimeType: String? = null,
    val thumbnailUrl: String? = null,
    /** A podcast episode kept as a plain file: its "podcast:" key, so that the file is filed in Podcasts/<Show> (see [app.grappin.library.PodcastKeys]). */
    val podcastKey: String? = null,
    /** When the title was published, when the source said (see the publishedAt column of a download); the kept file carries it. */
    val publishedAt: Long? = null,
    val publishedPrecision: Int = 0,
)

/** Where a stream item plays from. [direct] = the address is the media itself; else the engine finds the address. */
data class StreamSpec(
    val url: String,
    val direct: Boolean,
    val headers: Map<String, String> = emptyMap(),
    /** An address already found while the link was being analysed (used while it is still fresh). */
    val prefetched: ResolvedStream? = null,
    val keep: KeepTemplate? = null,
    /** A live stream (a radio): it has no end, is never cached, kept, counted as "played to the end" nor downloaded. */
    val live: Boolean = false,
)

/** Port: finds the playable address of a stream item (the app's resolver is the adapter); [fresh] asks for a new address even when a remembered one is still valid. */
interface StreamAddressResolver {
    suspend fun resolve(spec: StreamSpec, audioOnly: Boolean, fresh: Boolean = false): ResolvedStream
}

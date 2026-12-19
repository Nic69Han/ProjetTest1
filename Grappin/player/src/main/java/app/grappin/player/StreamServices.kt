package app.grappin.player

/** Everything the player needs to play from the network, as ports: addresses, keeping, the connection and the downloads it follows. */
class StreamServices(
    val resolver: StreamAddressResolver,
    val keeper: StreamKeepPort,
    val network: NetworkState,
    val downloads: DownloadLinkPort,
    /** Warms the start of the next streamed item in the stream cache (null: no preloading, as in tests). */
    val preload: StreamPreloadLoader? = null,
)

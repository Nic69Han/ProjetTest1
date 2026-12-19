package app.grappin.player

import app.grappin.explorer.PodcastEnclosures

/** The adapter of the session's [EnclosureRegistry] port: the podcast guard of the network layer. */
object PodcastEnclosureRegistry : EnclosureRegistry {
    override fun register(url: String) = PodcastEnclosures.register(url)
}

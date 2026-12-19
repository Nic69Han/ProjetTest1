package app.grappin.player

import java.io.File

/**
 * The file that holds the session: written whole to a temporary file then renamed over the old one (a crash or a kill never leaves half of it),
 * read tolerantly. Lives in the app's private folder; never given a backup, never read by anything else. Not for the private section: nothing of it
 * plays through the player that writes here.
 */
class SessionStore(private val dir: File, name: String = "session.json") : SessionFileStore {
    private val file = File(dir, name)
    private val tmp = File(dir, "$name.tmp")

    /** Writes [s]; false when the disk refused. Blocking: call off the main thread. */
    @Synchronized
    override fun write(s: SavedSession): Boolean = try {
        dir.mkdirs()
        tmp.writeText(SessionCodec.encode(s))
        // Some file systems refuse to rename over an existing file.
        tmp.renameTo(file) || run { file.delete(); tmp.renameTo(file) }
    } catch (e: Exception) {
        false
    }

    /** The saved session, or null when there is none or it cannot be read. Blocking. */
    @Synchronized
    override fun read(): SavedSession? = try {
        if (!file.isFile || file.length() > SessionCodec.MAX_BYTES) null else SessionCodec.decode(file.readText())
    } catch (e: Exception) {
        null
    }

    /** Forgets the saved session. */
    @Synchronized
    override fun clear() {
        runCatching { file.delete() }
        runCatching { tmp.delete() }
    }

    override val exists: Boolean get() = file.isFile
}

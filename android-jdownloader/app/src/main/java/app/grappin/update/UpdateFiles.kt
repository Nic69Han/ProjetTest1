package app.grappin.update

import java.io.File

/** The folder of downloaded update files (cacheDir/updates). */
object UpdateFiles {
    /** Names to delete: everything that is not in [keep]. */
    fun stale(names: List<String>, keep: Set<String>): List<String> = names.filter { it !in keep }

    /** Deletes the leftovers of earlier updates (a installed one, a failed one, a partial one); returns how many entries went. */
    fun sweep(dir: File, keep: Set<String>): Int = stale(dir.list()?.toList().orEmpty(), keep).count { File(dir, it).deleteRecursively() }
}

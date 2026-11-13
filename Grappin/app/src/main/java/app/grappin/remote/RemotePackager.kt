package app.grappin.remote

/** A file found under a remote directory: [relativePath] is relative to the directory that was asked for ("sub/dir/a.bin"). */
data class RemoteFile(val relativePath: String, val remotePath: String, val size: Long) {
    val name: String get() = relativePath.substringAfterLast('/')
    /** Folder part of [relativePath] ("sub/dir"), "" at the top. */
    val relativeDir: String get() = if (relativePath.contains('/')) relativePath.substringBeforeLast('/') else ""
}

/** What [RemotePackager.walk] found. [truncated]: the entry limit stopped it; [depthLimited]: folders below the depth limit were not entered. */
data class RemoteTree(val files: List<RemoteFile>, val truncated: Boolean, val depthLimited: Boolean)

/**
 * Turns a remote directory into the files of a package. Pure: the listing is a function, so it is unit-tested with a
 * fake tree. Folders are visited depth first, in name order; unresolved symbolic links are skipped (they could point to a
 * folder above and loop); a folder is never entered twice.
 */
object RemotePackager {
    const val MAX_DEPTH = 5
    const val MAX_ENTRIES = 2000

    suspend fun walk(
        root: String,
        includeSubfolders: Boolean,
        maxDepth: Int = MAX_DEPTH,
        maxEntries: Int = MAX_ENTRIES,
        list: suspend (String) -> List<RemoteEntry>,
    ): RemoteTree {
        val files = ArrayList<RemoteFile>()
        var truncated = false
        var depthLimited = false
        val seen = HashSet<String>()
        val base = normalize(root)

        suspend fun visit(dir: String, rel: String, depth: Int) {
            if (truncated || !seen.add(dir)) return
            val entries = list(dir).filter { it.name.isNotEmpty() && it.name != "." && it.name != ".." && !it.name.contains('/') && !it.isLink }
                .sortedWith(compareBy({ it.name.lowercase() }, { it.name }))
            for (e in entries.filter { !it.isDir }) {
                if (files.size >= maxEntries) { truncated = true; return }
                files += RemoteFile(rel + e.name, join(dir, e.name), e.size)
            }
            if (!includeSubfolders) return
            for (d in entries.filter { it.isDir }) {
                if (truncated) return
                if (depth >= maxDepth) { depthLimited = true; continue }
                visit(join(dir, d.name), rel + d.name + "/", depth + 1)
            }
        }
        visit(base, "", 0)
        return RemoteTree(files, truncated, depthLimited)
    }

    private fun normalize(p: String): String = if (p.isEmpty()) "/" else if (p.length > 1) p.trimEnd('/').ifEmpty { "/" } else p

    private fun join(dir: String, name: String) = if (dir.endsWith("/")) dir + name else "$dir/$name"
}

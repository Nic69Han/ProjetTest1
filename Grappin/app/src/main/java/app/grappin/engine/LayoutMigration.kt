package app.grappin.engine

import app.grappin.engine.media.LayoutHint
import app.grappin.library.FileClassifier
import app.grappin.library.LibraryType
import app.grappin.player.MediaKinds
import app.grappin.player.MediaTags
import app.grappin.util.ArchiveSets
import app.grappin.util.FileNames

/*
 * The one-time move of the files this install already saved into the layout by kind and group (see DownloadLayout). Only the planning
 * is here (pure, unit-tested); LayoutMigrator applies it to MediaStore.
 *
 * A move only changes the file's RELATIVE_PATH in MediaStore: its content URI and _ID stay the same, so everything that stores a location
 * (the downloads' savedUri, playback positions, favourites, playlists, the books' positions, bookmarks and shelves, the caches keyed by
 * location) keeps working without being rewritten. Nothing is ever deleted or renamed.
 */

/** One file of Downloads/Grappin as MediaStore lists it. [key] identifies it (its _ID); [below] is its folder below Download/Grappin. */
data class MigFile(
    val key: String,
    val name: String,
    val mime: String?,
    val below: String,
    /** Created by this install: the only files it may move. */
    val owned: Boolean,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
)

/** The completed download that owns a file (its [key] is the file's). */
data class MigRow(
    val key: String,
    val fileName: String,
    val packageName: String,
    /** The user or an automatic rule chose a folder for it: it stays where it is. */
    val explicitFolder: Boolean,
    val podcast: Boolean = false,
    val hint: LayoutHint? = null,
    /** True once Grappin extracted this archive (its extracted files are then moved with it). */
    val extracted: Boolean = false,
)

data class MigMove(val key: String, val name: String, val fromDir: String, val toDir: String)

/** [moves] in the order to apply them; [collisions] = files left where they are because the target already has a file of that name. */
data class MigPlan(val moves: List<MigMove>, val collisions: Int = 0)

object LayoutMigrationPlanner {
    private fun typeOf(name: String, mime: String?, podcast: Boolean) = FileClassifier.classify(name, mime, podcast = podcast)

    /** The old package folder: the first folder, unless it is itself a type folder or the file is at the top. */
    private fun groupName(dir: String): String? =
        dir.substringBefore('/').takeIf { it.isNotBlank() && !LayoutFolders.isTypeFolder(it) }

    private fun stem(name: String) = name.substringBeforeLast('.', name)

    /**
     * What to move. [busy]: keys of files that must not be touched now (an archive being extracted...). Files that are not [MigFile.owned],
     * that no completed download describes (except their side-car files and the files extracted from their archive), whose folder was
     * chosen by the user or by a rule, or that are already in the layout are left alone.
     */
    fun plan(files: List<MigFile>, rows: List<MigRow>, busy: Set<String> = emptySet()): MigPlan {
        val rowByKey = rows.associateBy { it.key }
        val candidates = files.filter { f ->
            f.owned && f.key !in busy && !f.name.startsWith(".") && rowByKey[f.key]?.let { !it.explicitFolder } == true && !alreadyLaidOut(f.below)
        }

        // What the old folders hold: a folder with several tracks that are not one album is a playlist; several videos or pictures, a series / gallery.
        data class Group(var tracks: Int = 0, var videos: Int = 0, var images: Int = 0, val albums: MutableList<String?> = ArrayList())
        val groups = HashMap<String, Group>()
        for (f in candidates) {
            val row = rowByKey.getValue(f.key)
            val g = groups.getOrPut(f.below) { Group() }
            when (typeOf(f.name, f.mime, row.podcast)) {
                LibraryType.MUSIC -> { g.tracks++; g.albums += MediaTags.clean(f.album)?.lowercase() ?: row.hint?.album?.let { MediaTags.clean(it) }?.lowercase() }
                LibraryType.VIDEOS -> g.videos++
                LibraryType.PHOTOS -> g.images++
                else -> Unit
            }
        }
        fun isPlaylistLike(dir: String): Boolean {
            val g = groups[dir] ?: return false
            if (g.tracks < 2) return false
            val first = g.albums.firstOrNull()
            return !(first != null && g.albums.all { it == first })
        }

        val planned = LinkedHashMap<String, MigMove>()
        // A side-car or an extracted file -> the file it belongs to: it only moves if its owner does, and before it (see the end).
        val ownerOf = HashMap<String, String>()
        val mediaTarget = HashMap<String, MutableList<Triple<String, String, String>>>() // old dir -> (media stem, target dir, media key)
        for (f in candidates) {
            val row = rowByKey.getValue(f.key)
            val hint = row.hint
            val type = typeOf(f.name, f.mime, row.podcast)
            val group = groupName(f.below)
            val tags = MediaTags.of(f.artist, f.album, f.albumArtist)
            val info = LayoutInfo(
                fileName = f.name, mime = f.mime, podcast = row.podcast,
                artist = tags.artist ?: hint?.artist, album = tags.album ?: hint?.album, albumArtist = tags.albumArtist ?: hint?.albumArtist,
                channel = hint?.channel,
                list = when (type) {
                    LibraryType.MUSIC -> hint?.list ?: if (isPlaylistLike(f.below)) group else null
                    LibraryType.VIDEOS -> hint?.list ?: if (hint?.channel == null && (groups[f.below]?.videos ?: 0) >= 2) group else null
                    LibraryType.PODCASTS -> group ?: row.packageName.takeIf { it.isNotBlank() }
                    LibraryType.PHOTOS -> if ((groups[f.below]?.images ?: 0) >= 2) group else null
                    else -> null
                },
            )
            val to = DownloadLayout.relDir(type, info)
            if (type == LibraryType.MUSIC || type == LibraryType.VIDEOS || type == LibraryType.PODCASTS) {
                mediaTarget.getOrPut(f.below) { ArrayList() } += Triple(stem(f.name), to, f.key)
            }
            if (to != f.below) planned[f.key] = MigMove(f.key, f.name, f.below, to)
        }

        // Side-car files (subtitles, lyrics, extra files of a media download) follow their media: same folder, "<media name>.<anything>".
        for (f in files) {
            if (!f.owned || f.key in busy || f.key in rowByKey || f.key in planned || f.name.startsWith(".") || alreadyLaidOut(f.below)) continue
            if (MediaKinds.of(f.name, f.mime) != null) continue // another media file, not a side-car
            val owner = mediaTarget[f.below]?.filter { (s, _) -> f.name.startsWith("$s.") }?.maxByOrNull { it.first.length } ?: continue
            if (owner.second != f.below) { planned[f.key] = MigMove(f.key, f.name, f.below, owner.second); ownerOf[f.key] = owner.third }
        }

        // What Grappin extracted from an archive moves with the archive, keeping its own structure below Archives/<archive name>.
        for (f in candidates) {
            val row = rowByKey.getValue(f.key)
            val set = ArchiveSets.parse(f.name)
            if (!row.extracted || set == null) continue
            val archiveDir = planned[f.key]?.toDir ?: f.below
            val oldRoot = listOf(f.below, FileNames.sanitize(set.base)).filter { it.isNotEmpty() }.joinToString("/")
            val newRoot = DownloadLayout.extractionDir(archiveDir, set.base)
            if (oldRoot == newRoot) continue
            for (x in files) {
                if (!x.owned || x.key in busy || x.key in rowByKey || x.key in planned || x.name.startsWith(".")) continue
                if (x.below != oldRoot && !x.below.startsWith("$oldRoot/")) continue
                planned[x.key] = MigMove(x.key, x.name, x.below, newRoot + x.below.removePrefix(oldRoot))
                if (f.key in planned) ownerOf[x.key] = f.key
            }
        }

        // A target that already holds a file of that name (or that two moves want) keeps the file where it is: nothing is renamed or replaced.
        // Every current place counts as taken (also those of files that move: a file that ends up staying keeps its place). A side-car
        // or an extracted file whose owner stays, stays with it.
        val taken = HashSet<String>()
        for (f in files) taken += occupied(f.below, f.name)
        val moves = ArrayList<MigMove>()
        val stays = HashSet<String>()
        var collisions = 0
        for (m in planned.values) {
            val owner = ownerOf[m.key]
            if ((owner != null && owner in stays) || !taken.add(occupied(m.toDir, m.name))) { collisions++; stays += m.key; continue }
            moves += m
        }
        // The side-cars and extracted files move before their owner: a run interrupted half-way leaves the owner in its old folder, so the
        // next run still finds what belongs to it (an owner already in the layout is no longer looked at).
        return MigPlan(moves.sortedBy { if (it.key in ownerOf) 0 else 1 }, collisions)
    }

    private fun occupied(dir: String, name: String) = dir.lowercase() + "|" + name.lowercase()

    /** In the new layout already: below a type folder (a file directly in "Music" is an earlier package of that name, and is looked at). */
    private fun alreadyLaidOut(below: String): Boolean {
        val segs = below.split('/').filter { it.isNotBlank() }
        return segs.size >= 2 && LayoutFolders.isTypeFolder(segs[0])
    }
}

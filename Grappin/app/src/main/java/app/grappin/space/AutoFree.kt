package app.grappin.space

/** One file auto mode may take, with whether the app can trash it without asking the user. */
data class AutoCandidate(val candidate: Candidate, val owned: Boolean)

/** What auto mode decided. [skipped] = suggested files it could not take because Android would ask the user first. */
data class AutoPlan(val ids: List<Long>, val bytes: Long, val skipped: Int)

object AutoFree {
    /** Only these reasons are automatic; "Not opened for 3 months" is a suggestion for the user, never done by itself. */
    val AUTOMATIC = setOf(SuggestionKind.WATCHED, SuggestionKind.EXTRACTED, SuggestionKind.DUPLICATE)

    /**
     * "Watched" is automatic for videos and podcast episodes only: a song played to the end is a song the person likes to keep, so
     * music stays a suggestion the user accepts by hand. Every other reason follows [AUTOMATIC].
     */
    fun isAutomatic(c: Candidate): Boolean = c.kinds.any { k ->
        k in AUTOMATIC && (k != SuggestionKind.WATCHED || watchedIsAutomatic(c.file))
    }

    fun watchedIsAutomatic(f: SpaceFile): Boolean =
        f.category == app.grappin.engine.FileCategory.VIDEO || (f.category == app.grappin.engine.FileCategory.AUDIO && app.grappin.library.PodcastKeys.isPodcast(f.mediaKey))

    /** Auto mode starts when the free space is under the threshold, or under what the biggest waiting download needs ([waitingTarget], 0 = none). */
    fun needed(free: Long, threshold: Long, waitingTarget: Long = 0): Boolean = free < threshold || free < waitingTarget

    /**
     * Oldest first (by the last time the file was used, else by its completion date) until the free space is back above
     * max(threshold + headroom, [waitingTarget]). Pinned, favourite and playing files are not in [candidates] (see [SuggestionBuilder]); files not
     * owned by the app are not taken (counted in [AutoPlan.skipped]).
     */
    fun plan(candidates: List<AutoCandidate>, free: Long, threshold: Long, headroom: Long = GuardLimits.AUTO_HEADROOM, waitingTarget: Long = 0): AutoPlan {
        if (!needed(free, threshold, waitingTarget)) return AutoPlan(emptyList(), 0, 0)
        val automatic = candidates.filter { c -> isAutomatic(c.candidate) }
        val (own, others) = automatic.partition { it.owned }
        // Back above threshold + 1 GB, or above what the biggest waiting download needs, whichever is more.
        val target = maxOf(threshold + headroom, waitingTarget)
        var freed = 0L
        val ids = ArrayList<Long>()
        val ordered = own.sortedWith(compareBy<AutoCandidate>({ age(it.candidate.file) }, { it.candidate.file.id }))
        for (c in ordered) {
            if (free + freed >= target) break
            ids += c.candidate.file.id
            freed += c.candidate.file.sizeBytes
        }
        // Skipped files only matter when the owned ones did not get the phone back above the target.
        val skipped = if (free + freed >= target) 0 else others.size
        return AutoPlan(ids, freed, skipped)
    }

    private fun age(f: SpaceFile): Long = maxOf(f.lastActivity ?: 0L, f.completedAt)
}

/** What an automatic or manual removal did, for the notification and the snackbar. */
data class FreedResult(val ids: List<Long>, val bytes: Long, val skipped: Int = 0)

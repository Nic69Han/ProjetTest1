package app.grappin.library

import app.grappin.phone.Origin

/** The two steps of a deletion, in this order. */
enum class DeleteStep {
    /** "Supprimer N éléments ?": the files Grappin saved, deleted for good. */
    GRAPPIN,
    /** "N éléments du téléphone": taken out of Grappin, or (explicit opt-in) deleted from the phone. */
    PHONE,
}

/** What the person chose for the files of the phone. */
enum class PhoneChoice { HIDE, DELETE }

/** Why a file could not be deleted (what the message says when it is known). */
enum class DeleteCause { CONSENT_REFUSED, NOT_FOUND, NOT_ALLOWED, UNKNOWN }

/** What a selection becomes when it is deleted: the files of Grappin and the files of the phone, kept apart. */
data class DeletePlan(
    val grappin: List<DeleteTarget>,
    val phone: List<DeleteTarget>,
    /** Ids that are not a file of the library (a streamed title, a file that is gone): nothing to delete for them. */
    val skipped: Int = 0,
    /** The selected file that is playing now (its title is named in the warning), null when none is. */
    val playing: DeleteTarget? = null,
) {
    val isEmpty: Boolean get() = grappin.isEmpty() && phone.isEmpty()
    val isMixed: Boolean get() = grappin.isNotEmpty() && phone.isNotEmpty()

    /** The steps to go through, in order: Grappin's files are confirmed first, then the phone sheet. */
    val steps: List<DeleteStep> get() = buildList {
        if (grappin.isNotEmpty()) add(DeleteStep.GRAPPIN)
        if (phone.isNotEmpty()) add(DeleteStep.PHONE)
    }

    /** Space the Grappin files give back (the sizes that are known). */
    val grappinBytes: Long get() = grappin.sumOf { it.sizeBytes.coerceAtLeast(0) }
    val phoneBytes: Long get() = phone.sumOf { it.sizeBytes.coerceAtLeast(0) }

    /** Whether the playing file is among the files of [step]. */
    fun playingIn(step: DeleteStep): Boolean {
        val p = playing ?: return false
        return when (step) { DeleteStep.GRAPPIN -> grappin.any { it.location == p.location }; DeleteStep.PHONE -> phone.any { it.location == p.location } }
    }
}

/** The result line: "N supprimés", or "N supprimés, M impossibles". */
data class DeleteOutcome(val done: Int, val failed: Int, val cause: DeleteCause? = null) {
    val allDone: Boolean get() = failed == 0 && done > 0
    val nothing: Boolean get() = done == 0 && failed == 0
}

/** The rules of the multi-selection delete (the part of "Supprimer" that does not touch the phone). Pure, unit-tested. */
object BatchDelete {
    /**
     * Sorts the selected [locations] by origin. [resolve] finds the file behind a location (null: not a file of the library). A file of
     * the phone is never mixed into the Grappin step: it can only be hidden, or deleted after its own opt-in.
     */
    fun plan(locations: Collection<String>, resolve: (String) -> DeleteTarget?, playingLocation: String? = null): DeletePlan {
        val grappin = ArrayList<DeleteTarget>()
        val phone = ArrayList<DeleteTarget>()
        var skipped = 0
        for (loc in locations.distinct()) {
            val t = resolve(loc)
            when {
                t == null || t.location.isBlank() -> skipped++
                t.origin == Origin.PHONE -> phone += t
                else -> grappin += t
            }
        }
        val playing = playingLocation?.let { p -> (grappin + phone).firstOrNull { it.location == p } }
        return DeletePlan(grappin, phone, skipped, playing)
    }

    /** The step after [done] (null when the plan is over). */
    fun next(plan: DeletePlan, done: DeleteStep?): DeleteStep? {
        val steps = plan.steps
        return if (done == null) steps.firstOrNull() else steps.getOrNull(steps.indexOf(done) + 1)
    }

    /**
     * Whether a phone choice may go ahead. Hiding always may; deleting from the phone only when the person ticked the box
     * ("Je veux aussi supprimer ces N fichiers du téléphone"): the red button is disabled until then.
     */
    fun phoneAllowed(choice: PhoneChoice, optedIn: Boolean): Boolean = choice == PhoneChoice.HIDE || optedIn

    /** The side-car files (subtitles, lyrics) that go with the files of [targets], once each, never a file that is itself selected. */
    fun sidecars(targets: List<LibraryDelete.FileRef>, candidates: List<LibraryDelete.FileRef>): List<String> {
        val own = targets.mapTo(HashSet()) { it.location }
        return targets.flatMap { LibraryDelete.sidecars(it, candidates) }.distinct().filter { it !in own }
    }

    /** The outcome of a run: the files deleted and the ones that could not be, with the cause when it is the same for all. */
    fun outcome(deleted: Int, failures: List<DeleteCause>): DeleteOutcome =
        DeleteOutcome(deleted, failures.size, failures.distinct().singleOrNull())

    /** The ids of the selection that still lead to something after a step: the files that were not deleted stay ticked. */
    fun remaining(selected: Set<String>, goneLocations: Set<String>): Set<String> = selected.filterTo(LinkedHashSet()) { it !in goneLocations }
}

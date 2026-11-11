package app.grappin.update

enum class UpdateVerdict { NEWER, SAME, OLDER, PRERELEASE_IGNORED }

/** The pure rules of the update check. */
object UpdateLogic {
    /** Whether a release is newer than the installed version; pre-releases only count when [beta] is on. */
    fun decide(current: Version, candidate: Version, candidatePrerelease: Boolean, beta: Boolean): UpdateVerdict = when {
        (candidatePrerelease || candidate.isPrerelease) && !beta -> UpdateVerdict.PRERELEASE_IGNORED
        candidate > current -> UpdateVerdict.NEWER
        candidate == current -> UpdateVerdict.SAME
        else -> UpdateVerdict.OLDER
    }

    /**
     * Channel rules. The user's explicit choice (key [BETA_CHOICE_KEY], written only when the switch is toggled; the legacy "betaUpdates"
     * key was written by every settings save and says nothing about intent, so it is ignored) wins. A build that is itself a pre-release
     * records "beta on" the first time it runs without a choice ([initialBetaChoice]), which makes the choice sticky: installing the
     * following stable release keeps the tester on the beta channel until they turn it off. A beta user is still offered a newer STABLE
     * release (1.1.0 over 1.1.0-rc.2): [decide] only drops pre-releases when [beta] is off, and the stable one sorts higher.
     */
    const val BETA_CHOICE_KEY = "betaUpdatesChoice"

    /** The explicit choice found in a SharedPreferences dump (old-format dumps without the key give null). */
    fun storedBetaChoice(prefs: Map<String, *>): Boolean? = prefs[BETA_CHOICE_KEY] as? Boolean

    /** A pre-release build with no choice records "beta" once; anything else records nothing. */
    fun initialBetaChoice(stored: Boolean?, installed: Version?): Boolean? = if (stored == null && installed?.isPrerelease == true) true else null

    /** The beta setting in force: the stored choice, else off. */
    fun effectiveBeta(stored: Boolean?): Boolean = stored ?: false

    /** What a settings save must write for the choice: the new value when the switch changed, nothing otherwise. */
    fun betaChoiceToStore(previous: Boolean, new: Boolean): Boolean? = if (new != previous) new else null

    /** The update sheet of a stable release tells a beta-channel user that they stay on the beta channel. */
    fun staysOnBetaNote(candidatePrerelease: Boolean, beta: Boolean): Boolean = beta && !candidatePrerelease

    /** The newest release that [decide] calls NEWER, or null. */
    fun pick(releases: List<Release>, current: Version, beta: Boolean): Release? =
        releases.filter { decide(current, it.version, it.prerelease, beta) == UpdateVerdict.NEWER }.maxByOrNull { it.version }

    /** At most one automatic check per [intervalMs]; a clock set back counts as "due" so that checks never stall. */
    fun shouldCheck(nowMs: Long, lastCheckMs: Long, intervalMs: Long = DAY_MS): Boolean =
        lastCheckMs <= 0L || nowMs < lastCheckMs || nowMs - lastCheckMs >= intervalMs

    /** A signed APK may replace the installed app only when both are signed by exactly the same certificates. */
    fun sameSigner(installed: Set<String>, candidate: Set<String>): Boolean = installed.isNotEmpty() && installed == candidate

    const val DAY_MS = 24L * 3600 * 1000
}

/** Release notes (markdown) as plain text: bullets become "•", headings and emphasis lose their markers, links keep their text. */
object ReleaseNotes {
    fun plain(markdown: String): String {
        val out = ArrayList<String>()
        for (raw in markdown.replace("\r\n", "\n").replace('\r', '\n').lines()) {
            var l = raw.trimEnd()
            val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$").matchEntire(l)
            l = when {
                bullet != null -> (if (bullet.groupValues[1].length >= 2) "    " else "") + "• " + bullet.groupValues[2]
                l.trimStart().startsWith("#") -> l.trimStart().trimStart('#').trim()
                else -> l.trim()
            }
            l = l.replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
                .replace(Regex("(\\*\\*|__)(.+?)\\1"), "$2")
                .replace("`", "")
            out += l
        }
        // At most one blank line in a row, none at the ends.
        val squeezed = ArrayList<String>()
        for (l in out) if (l.isNotEmpty() || squeezed.lastOrNull()?.isNotEmpty() == true) squeezed += l
        return squeezed.joinToString("\n").trim()
    }
}

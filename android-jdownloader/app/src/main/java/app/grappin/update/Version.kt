package app.grappin.update

/** The kind of build a version names: no pre-release part, alpha/beta/rc (the project's scheme), or any other pre-release tag. */
enum class ReleaseStage { STABLE, ALPHA, BETA, RC, OTHER }

/**
 * A semantic version (X.Y.Z with an optional -pre-release part). Build metadata after "+" is ignored.
 * Pre-releases sort below the release they precede (1.2.0-beta.1 < 1.2.0), as in semver.org.
 */
data class Version(val major: Int, val minor: Int, val patch: Int, val pre: String? = null) : Comparable<Version> {
    val isPrerelease: Boolean get() = pre != null

    val stage: ReleaseStage
        get() = when (pre?.substringBefore('.')?.lowercase()) {
            null -> ReleaseStage.STABLE
            "alpha" -> ReleaseStage.ALPHA
            "beta" -> ReleaseStage.BETA
            "rc" -> ReleaseStage.RC
            else -> ReleaseStage.OTHER
        }

    override fun compareTo(other: Version): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        return when {
            pre == other.pre -> 0
            pre == null -> 1
            other.pre == null -> -1
            else -> comparePre(pre, other.pre)
        }
    }

    override fun toString(): String = "$major.$minor.$patch" + (pre?.let { "-$it" } ?: "")

    companion object {
        private val pattern = Regex("^[vV]?(\\d{1,6})\\.(\\d{1,6})(?:\\.(\\d{1,6}))?(?:-([0-9A-Za-z][0-9A-Za-z.-]*))?(?:\\+[0-9A-Za-z.-]+)?$")

        /** "v1.2.3", "1.2", "1.2.3-beta.1"... or null when [text] is not a version. */
        fun parse(text: String?): Version? {
            val m = pattern.matchEntire(text?.trim().orEmpty()) ?: return null
            return Version(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].ifEmpty { "0" }.toInt(), m.groupValues[4].ifEmpty { null })
        }

        /** Dot-separated identifiers: numbers compare as numbers and sort below words; a longer list wins a tie. */
        private fun comparePre(a: String, b: String): Int {
            val x = a.split('.')
            val y = b.split('.')
            for (i in 0 until minOf(x.size, y.size)) {
                val nx = x[i].toLongOrNull()
                val ny = y[i].toLongOrNull()
                val c = when {
                    nx != null && ny != null -> nx.compareTo(ny)
                    nx != null -> -1
                    ny != null -> 1
                    else -> x[i].compareTo(y[i])
                }
                if (c != 0) return c
            }
            return x.size.compareTo(y.size)
        }
    }
}

package app.grappin.buildlogic

/**
 * The one implementation of the version rules (SemVer 2.0.0 subset) and of the versionCode derived from it.
 * It is used by app/build.gradle.kts (buildSrc) and by the unit tests (the app's test source set includes this folder),
 * and the release workflow gets its numbers from `./gradlew -q printVersion`, so there is no second copy to keep in sync.
 *
 * Allowed versions: X.Y.Z, X.Y.Z-alpha.N, X.Y.Z-beta.N, X.Y.Z-rc.N (N >= 1, no leading zeros). No build metadata here:
 * "+debug.<sha>" is only added by the debug build type.
 *
 * versionCode = major * 1_000_000 + minor * 10_000 + patch * 100 + stage
 *   alpha.N -> 10 + N (N 1..29)   beta.N -> 40 + N (N 1..29)   rc.N -> 70 + N (N 1..28)   release -> 99
 * so that the code grows in SemVer precedence order: 1.1.0-alpha.1 < 1.1.0-beta.1 < 1.1.0-rc.1 < 1.1.0 < 1.1.1-beta.1.
 * (rc is limited to 28 because rc.29 would be 99, the code of the release itself.)
 */
object AppVersioning {
    const val MAX_MAJOR = 999
    const val MAX_MINOR = 99
    const val MAX_PATCH = 99
    const val RELEASE_STAGE = 99

    enum class Channel(val label: String, val base: Int, val maxN: Int) {
        ALPHA("alpha", 10, 29), BETA("beta", 40, 29), RC("rc", 70, 28);

        companion object {
            fun of(label: String): Channel? = values().firstOrNull { it.label == label }
        }
    }

    data class Parsed(val major: Int, val minor: Int, val patch: Int, val channel: Channel?, val n: Int) {
        val isPrerelease: Boolean get() = channel != null
        override fun toString(): String = "$major.$minor.$patch" + (channel?.let { "-${it.label}.$n" } ?: "")
    }

    const val ALLOWED = "X.Y.Z, X.Y.Z-alpha.N, X.Y.Z-beta.N or X.Y.Z-rc.N (for example 1.0.0 or 1.1.0-beta.2; N starts at 1)"

    private val pattern = Regex("^(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:-(alpha|beta|rc)\\.([1-9][0-9]*))?$")

    /** The parsed version, or an IllegalArgumentException whose message says what is wrong and what is allowed. */
    fun parse(text: String): Parsed {
        val t = text.trim()
        if (t.contains('+')) throw IllegalArgumentException("Invalid version '$t': build metadata (+...) is not allowed in the version. Allowed: $ALLOWED.")
        val m = pattern.matchEntire(t) ?: throw IllegalArgumentException("Invalid version '$t'. Allowed: $ALLOWED.")
        val g = m.groupValues
        fun num(s: String, what: String, max: Int): Int {
            val v = s.toLongOrNull()
            if (v == null || v > max) throw IllegalArgumentException("Invalid version '$t': $what must be at most $max.")
            return v.toInt()
        }
        val major = num(g[1], "major", MAX_MAJOR)
        val minor = num(g[2], "minor", MAX_MINOR)
        val patch = num(g[3], "patch", MAX_PATCH)
        val channel = if (g[4].isEmpty()) null else Channel.of(g[4])
        val n = if (channel == null) 0 else num(g[5], "the pre-release number after '${channel.label}.'", channel.maxN)
        return Parsed(major, minor, patch, channel, n)
    }

    fun versionCode(v: Parsed): Int {
        val stage = if (v.channel == null) RELEASE_STAGE else v.channel.base + v.n
        return v.major * 1_000_000 + v.minor * 10_000 + v.patch * 100 + stage
    }

    fun versionCode(text: String): Int = versionCode(parse(text))
}

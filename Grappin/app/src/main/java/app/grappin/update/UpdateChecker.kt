package app.grappin.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** What one look at the releases found. */
sealed interface CheckOutcome {
    data class Available(val release: Release) : CheckOutcome
    /** Nothing newer, or nothing published yet (404). */
    data object UpToDate : CheckOutcome
    /** Rate limit (403 / 429), server error or no network: nothing is said about it unless the user asked. */
    data object Unavailable : CheckOutcome
}

/**
 * Looks for a newer release in the public repository. Anonymous requests only: no token is shipped in the app.
 * [beta] off asks for "latest" (GitHub never returns pre-releases or drafts there); on, it reads the recent list and takes the best.
 */
class UpdateChecker(
    private val client: OkHttpClient,
    private val currentVersion: String,
    private val repoApi: String = "https://api.github.com/repos/Nic69Han/Grappin",
) {
    suspend fun check(beta: Boolean): CheckOutcome = withContext(Dispatchers.IO) {
        val url = if (beta) "$repoApi/releases?per_page=15" else "$repoApi/releases/latest"
        val req = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Grappin/$currentVersion")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        try {
            client.newCall(req).execute().use { r -> interpret(r.code, if (r.isSuccessful) r.body?.string().orEmpty() else "", currentVersion, beta) }
        } catch (_: IOException) {
            CheckOutcome.Unavailable
        }
    }

    companion object {
        /** Maps an HTTP answer to an outcome (pure: this is what the tests exercise). */
        fun interpret(code: Int, body: String, currentVersion: String, beta: Boolean): CheckOutcome {
            val current = Version.parse(currentVersion) ?: return CheckOutcome.Unavailable
            return when {
                code == 404 -> CheckOutcome.UpToDate
                code !in 200..299 -> CheckOutcome.Unavailable
                else -> {
                    val releases = if (body.trimStart().startsWith("[")) ReleaseParser.parseList(body) else listOfNotNull(ReleaseParser.parse(body))
                    UpdateLogic.pick(releases, current, beta)?.let { CheckOutcome.Available(it) } ?: CheckOutcome.UpToDate
                }
            }
        }
    }
}

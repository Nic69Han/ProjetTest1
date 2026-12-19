package app.grappin.update

import org.json.JSONArray
import org.json.JSONObject

data class ReleaseAsset(val name: String, val url: String, val size: Long)

/** A published release that carries an APK: what the Update sheet shows and what gets downloaded. */
data class Release(
    val tag: String,
    val version: Version,
    val prerelease: Boolean,
    /** Markdown body of the release. */
    val notes: String,
    val apk: ReleaseAsset,
    /** The "<apk>.sha256" asset; without it the update is refused (nothing to verify the download against). */
    val sha256: ReleaseAsset?,
    val pageUrl: String = "",
)

/** Reads the JSON of the GitHub releases API ("latest" returns one object, the list endpoint an array). */
object ReleaseParser {
    /** The release in [json], or null for a draft, a tag that is not a version, a release without APK, or invalid JSON. */
    fun parse(json: String): Release? = runCatching { fromObject(JSONObject(json)) }.getOrNull()

    /** Every usable release of a list response, in the order of the response. */
    fun parseList(json: String): List<Release> = runCatching {
        val a = JSONArray(json)
        (0 until a.length()).mapNotNull { runCatching { fromObject(a.getJSONObject(it)) }.getOrNull() }
    }.getOrDefault(emptyList())

    /** The same shape as the API's, so that [parse] reads it back (the stored "update available"). */
    fun toJson(r: Release): String {
        fun asset(a: ReleaseAsset) = JSONObject().put("name", a.name).put("browser_download_url", a.url).put("size", a.size)
        val assets = JSONArray().put(asset(r.apk))
        r.sha256?.let { assets.put(asset(it)) }
        return JSONObject().put("tag_name", r.tag).put("prerelease", r.prerelease).put("body", r.notes).put("html_url", r.pageUrl).put("assets", assets).toString()
    }

    private fun fromObject(o: JSONObject): Release? {
        if (o.optBoolean("draft", false)) return null
        val tag = o.optString("tag_name", "")
        val version = Version.parse(tag) ?: return null
        val assets = o.optJSONArray("assets") ?: return null
        val list = (0 until assets.length()).mapNotNull { i ->
            val a = assets.optJSONObject(i) ?: return@mapNotNull null
            val name = a.optString("name", ""); val url = a.optString("browser_download_url", "")
            if (name.isEmpty() || !url.startsWith("https://")) null else ReleaseAsset(name, url, a.optLong("size", 0L).coerceAtLeast(0L))
        }
        val (apk, sha) = selectAssets(list, version) ?: return null
        return Release(tag, version, o.optBoolean("prerelease", false) || version.isPrerelease, o.optString("body", "").orEmpty(), apk, sha, o.optString("html_url", ""))
    }

    /**
     * The APK asset ("Grappin-X.Y.Z.apk", else the only .apk) and its checksum asset ("<apk name>.sha256", else any .sha256
     * whose name starts with the APK's name), or null when there is no APK.
     */
    fun selectAssets(assets: List<ReleaseAsset>, version: Version): Pair<ReleaseAsset, ReleaseAsset?>? {
        val expected = "Grappin-$version.apk"
        val apk = assets.firstOrNull { it.name == expected }
            ?: assets.filter { it.name.endsWith(".apk", ignoreCase = true) }.singleOrNull()
            ?: return null
        val sha = assets.firstOrNull { it.name == apk.name + ".sha256" }
            ?: assets.firstOrNull { it.name.endsWith(".sha256", ignoreCase = true) && it.name.startsWith(apk.name.removeSuffix(".apk")) }
        return apk to sha
    }
}

/** The "sha256sum" format: "<64 hex digits>  <file name>" (a "*" marks binary mode), or just the digest. */
object Sha256File {
    private val line = Regex("^([0-9a-fA-F]{64})(?:\\s+\\*?(.+?))?\\s*$")

    /** The lower-case digest for [fileName] (or the first valid line when no line names it); null when none is valid. */
    fun parse(text: String, fileName: String? = null): String? {
        val entries = text.lineSequence().mapNotNull { line.matchEntire(it.trim().removePrefix("﻿")) }
            .map { it.groupValues[1].lowercase() to it.groupValues[2] }.toList()
        if (entries.isEmpty()) return null
        if (fileName != null) entries.firstOrNull { it.second == fileName }?.let { return it.first }
        return entries.first().first
    }
}

package dev.likha.ide

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Metadata for the newest published GitHub Release of Likha. */
data class UpdateInfo(
    val tag: String,
    val version: String,
    val title: String,
    val notes: String,
    val releaseUrl: String,
    val apkUrl: String?,
    val apkName: String?,
    val apkSize: Long,
    val publishedAt: String,
    val prerelease: Boolean,
)

/**
 * Talks to the public GitHub Releases API so the app can announce new versions and link straight
 * to the release-signed APK asset. All network work must happen off the main thread.
 */
object UpdateChecker {

    const val REPO = "gabcodes19-qpp/likha-ide"
    const val API_URL = "https://api.github.com/repos/$REPO/releases/latest"
    const val RELEASES_URL = "https://github.com/$REPO/releases"

    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 15_000

    /**
     * Compares dotted numeric versions after stripping a leading `v` and any `-prerelease` / `+build`
     * suffix. Missing trailing components count as zero (`1.1` == `1.1.0`).
     */
    fun isNewer(candidate: String, current: String): Boolean {
        val left = versionParts(candidate)
        val right = versionParts(current)
        val size = maxOf(left.size, right.size)
        for (index in 0 until size) {
            val a = left.getOrElse(index) { 0 }
            val b = right.getOrElse(index) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    fun versionParts(raw: String): List<Int> {
        val core = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (core.isEmpty()) return listOf(0)
        return core.split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
    }

    /** Fetches the latest release. Throws on network or API errors; wrap in [Result]. */
    fun fetchLatest(currentVersion: String): Result<UpdateInfo> = runCatching {
        val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Likha/$currentVersion (+https://github.com/$REPO)")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            val code = connection.responseCode
            if (code == 404) throw IllegalStateException("No release has been published yet")
            if (code !in 200..299) throw IllegalStateException("GitHub returned HTTP $code")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parse(JSONObject(body))
        } finally {
            connection.disconnect()
        }
    }

    fun parse(json: JSONObject): UpdateInfo {
        val tag = json.optString("tag_name").trim().ifBlank { json.optString("name", "").trim() }
        val version = tag.removePrefix("v").removePrefix("V").ifBlank { "0.0.0" }
        val fallbackUrl = if (tag.isNotBlank()) "https://github.com/$REPO/releases/tag/$tag" else RELEASES_URL

        var apkUrl: String? = null
        var apkName: String? = null
        var apkSize = 0L
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (index in 0 until assets.length()) {
                val asset = assets.optJSONObject(index) ?: continue
                val name = asset.optString("name", "")
                val url = asset.optString("browser_download_url", "")
                if (!name.endsWith(".apk", ignoreCase = true) || url.isBlank()) continue
                // Debug builds use a different signing key and can never update a release install.
                if (name.contains("debug", ignoreCase = true)) continue
                if (apkUrl == null || name.contains("release", ignoreCase = true)) {
                    apkUrl = url
                    apkName = name
                    apkSize = asset.optLong("size", 0L)
                }
            }
        }

        return UpdateInfo(
            tag = tag,
            version = version,
            title = json.optString("name", "").trim().ifBlank { "v$version" },
            notes = json.optString("body", "").trim(),
            releaseUrl = json.optString("html_url", "").trim().ifBlank { fallbackUrl },
            apkUrl = apkUrl,
            apkName = apkName,
            apkSize = apkSize,
            publishedAt = json.optString("published_at", "").trim(),
            prerelease = json.optBoolean("prerelease", false),
        )
    }
}

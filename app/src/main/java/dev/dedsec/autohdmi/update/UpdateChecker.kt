package dev.dedsec.autohdmi.update

import android.content.Context
import dev.dedsec.autohdmi.BuildConfig
import dev.dedsec.autohdmi.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A published GitHub release that ships an APK. */
data class ReleaseInfo(
    val tag: String,
    val version: String,
    val notes: String,
    val pageUrl: String,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long
)

sealed interface UpdateCheck {
    data class UpToDate(val latestVersion: String) : UpdateCheck
    data class Available(val release: ReleaseInfo) : UpdateCheck
    data class Failed(val message: String) : UpdateCheck
}

/**
 * Reads the public release feed of the project's GitHub repository.
 *
 * The app is not signed in to GitHub, so this uses the unauthenticated REST API
 * (60 requests per hour per IP). A check happens at most once a day by default,
 * so that is plenty.
 */
object UpdateChecker {

    private const val API_URL = "https://api.github.com/repos/%s/releases?per_page=20"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    suspend fun check(context: Context): UpdateCheck = withContext(Dispatchers.IO) {
        try {
            val releases = fetchReleases()
            if (releases.isEmpty()) {
                return@withContext UpdateCheck.Failed(
                    "No published release with an APK was found."
                )
            }
            val latest = releases.maxWithOrNull { a, b ->
                compareVersions(a.version, b.version)
            } ?: return@withContext UpdateCheck.Failed("No published release was found.")
            if (compareVersions(latest.version, BuildConfig.VERSION_NAME) > 0) {
                UpdateCheck.Available(latest)
            } else {
                UpdateCheck.UpToDate(latest.version)
            }
        } catch (t: Throwable) {
            AppLog.w("Update check failed", t)
            UpdateCheck.Failed(describe(t))
        }
    }

    private fun fetchReleases(): List<ReleaseInfo> {
        val connection = URL(
            String.format(API_URL, BuildConfig.GITHUB_REPO)
        ).openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "HDMISwitch/${BuildConfig.VERSION_NAME}")

        try {
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()
                ?.use { it.readText() }
                .orEmpty()
            if (code !in 200..299) {
                throw IOException(errorFor(code))
            }
            return parseReleases(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun errorFor(code: Int): String = when (code) {
        401, 403, 429 -> "GitHub rate limit reached. Try again later."
        404 -> "The GitHub release feed was not found."
        else -> "GitHub returned HTTP $code."
    }

    private fun parseReleases(json: String): List<ReleaseInfo> {
        val array = JSONArray(json)
        val releases = mutableListOf<ReleaseInfo>()
        for (index in 0 until array.length()) {
            val release = array.optJSONObject(index) ?: continue
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) continue

            val tag = release.optString("tag_name").trim()
            if (tag.isEmpty()) continue

            val asset = pickApkAsset(release.optJSONArray("assets")) ?: continue
            val url = asset.optString("browser_download_url")
            if (url.isBlank()) continue

            releases += ReleaseInfo(
                tag = tag,
                version = normaliseVersion(tag),
                notes = release.optString("body").orEmpty(),
                pageUrl = release.optString("html_url").orEmpty(),
                apkUrl = url,
                apkName = asset.optString("name").ifBlank { "HDMISwitch-$tag.apk" },
                apkSize = asset.optLong("size", 0L)
            )
        }
        return releases
    }

    /** Prefers the signed release APK over a workflow's debug fallback. */
    private fun pickApkAsset(assets: JSONArray?): JSONObject? {
        if (assets == null) return null
        var debug: JSONObject? = null
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optString("name")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (name.contains("debug", ignoreCase = true)) {
                if (debug == null) debug = asset
            } else {
                return asset
            }
        }
        return debug
    }

    private fun describe(t: Throwable): String = when (t) {
        is IOException -> t.message?.takeIf { it.isNotBlank() }
            ?: "Could not reach GitHub."
        else -> t.message?.takeIf { it.isNotBlank() } ?: "Could not reach GitHub."
    }

    // ----------------------------------------------------------- version compare

    fun normaliseVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    /**
     * Semantic-ish comparison: missing components count as zero, and any
     * pre-release/build suffix is ignored. Returns a negative number when
     * [left] is older than [right].
     */
    fun compareVersions(left: String, right: String): Int {
        val a = numericParts(left)
        val b = numericParts(right)
        if (a == null || b == null) return 0
        val size = maxOf(a.size, b.size)
        for (index in 0 until size) {
            val l = a.getOrElse(index) { 0 }
            val r = b.getOrElse(index) { 0 }
            if (l != r) return l.compareTo(r)
        }
        return 0
    }

    fun isNewer(candidate: String, current: String): Boolean =
        compareVersions(candidate, current) > 0

    private fun numericParts(raw: String): List<Int>? {
        val numeric = normaliseVersion(raw)
            .substringBefore('-')
            .substringBefore('+')
            .trim()
        if (numeric.isEmpty()) return null
        return numeric.split('.').map { part ->
            part.toIntOrNull() ?: return null
        }
    }
}

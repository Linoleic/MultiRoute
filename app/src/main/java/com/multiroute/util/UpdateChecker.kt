package com.multiroute.util

import com.multiroute.BuildConfig
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object UpdateChecker {
    const val UPDATE_JSON_URL =
        "https://raw.githubusercontent.com/Linoleic/MultiRoute/master/xposed_update.json"

    private val RAW_GITHUB_URL_REGEX =
        Regex("""^https://raw\.githubusercontent\.com/([^/]+)/([^/]+)/([^/]+)/(.+)$""")
    private const val CONNECT_TIMEOUT_MS = 8000
    private const val READ_TIMEOUT_MS = 8000
    private const val MAX_RESPONSE_BYTES = 64 * 1024

    enum class FailureReason {
        NETWORK,
        TIMEOUT,
        HTTP,
        INVALID_MANIFEST
    }

    data class UpdateManifest(
        val version: String,
        val versionCode: Int,
        val downloadUrl: String,
        val changelogUrl: String
    )

    sealed interface UpdateCheckResult {
        data class UpdateAvailable(val manifest: UpdateManifest) : UpdateCheckResult
        data class UpToDate(val currentVersion: String, val remoteVersion: String) : UpdateCheckResult
        data class Failed(val reason: FailureReason, val detail: String = "") : UpdateCheckResult
    }

    /**
     * Rewrites raw.githubusercontent.com markdown links to rendered github.com blob pages so
     * opening the changelog from the update dialog displays formatted Markdown in a browser.
     */
    fun toReadableChangelogUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://")) return ""
        val match = RAW_GITHUB_URL_REGEX.matchEntire(trimmed) ?: return trimmed
        val (owner, repo, branch, path) = match.destructured
        return "https://github.com/$owner/$repo/blob/$branch/$path"
    }

    fun parseAndCompare(
        rawJson: String,
        currentVersionCode: Int,
        currentVersionName: String
    ): UpdateCheckResult {
        return try {
            val obj = JSONObject(rawJson)
            val version = obj.optString("version", "").trim()
            val versionCode = obj.optInt("versionCode", -1)
            val downloadUrl = obj.optString("zipUrl", "")
                .ifBlank { obj.optString("apkUrl", "") }
                .trim()
            val changelogUrl = obj.optString("changelog", "").trim()

            if (versionCode <= 0 || version.isEmpty()) {
                return UpdateCheckResult.Failed(FailureReason.INVALID_MANIFEST, "Invalid update manifest version")
            }
            if (!downloadUrl.startsWith("https://")) {
                return UpdateCheckResult.Failed(FailureReason.INVALID_MANIFEST, "Invalid download URL scheme")
            }
            val safeChangelog = toReadableChangelogUrl(changelogUrl)

            if (versionCode > currentVersionCode) {
                UpdateCheckResult.UpdateAvailable(
                    UpdateManifest(
                        version = version,
                        versionCode = versionCode,
                        downloadUrl = downloadUrl,
                        changelogUrl = safeChangelog
                    )
                )
            } else {
                UpdateCheckResult.UpToDate(
                    currentVersion = currentVersionName,
                    remoteVersion = version
                )
            }
        } catch (t: Throwable) {
            UpdateCheckResult.Failed(FailureReason.INVALID_MANIFEST, t.message ?: "Failed to parse update manifest")
        }
    }

    suspend fun checkLatest(
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        currentVersionName: String = BuildConfig.VERSION_NAME
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(UPDATE_JSON_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Failed(FailureReason.HTTP, code.toString())
            }
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            conn.inputStream.use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_RESPONSE_BYTES) {
                        return@withContext UpdateCheckResult.Failed(FailureReason.INVALID_MANIFEST, "Response too large")
                    }
                    out.write(buf, 0, n)
                }
            }
            val raw = out.toString(Charsets.UTF_8.name())
            parseAndCompare(raw, currentVersionCode, currentVersionName)
        } catch (t: SocketTimeoutException) {
            UpdateCheckResult.Failed(FailureReason.TIMEOUT, t.message.orEmpty())
        } catch (t: IOException) {
            UpdateCheckResult.Failed(FailureReason.NETWORK, t.message.orEmpty())
        } catch (t: Throwable) {
            UpdateCheckResult.Failed(FailureReason.INVALID_MANIFEST, t.message.orEmpty())
        } finally {
            conn?.disconnect()
        }
    }
}

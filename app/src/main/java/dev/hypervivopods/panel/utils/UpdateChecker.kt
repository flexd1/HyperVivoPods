package dev.hypervivopods.panel.utils

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** GitHub 项目地址与版本检查。只在用户点击「检查更新」时联网。 */
object UpdateChecker {
    const val PROJECT_URL = "https://github.com/flexd1/HyperVivoPods"
    const val RELEASES_URL = "$PROJECT_URL/releases"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/flexd1/HyperVivoPods/releases/latest"

    sealed interface Result {
        /** 当前已是最新（或 GitHub 上的版本不高于本地）。 */
        data class UpToDate(val version: String) : Result

        /** 发现更高版本，url 为 release 页面。 */
        data class UpdateAvailable(val version: String, val url: String) : Result

        /** 仓库尚未发布任何 release。 */
        data object NoRelease : Result

        /** 网络错误或响应异常。 */
        data object Failed : Result
    }

    fun check(currentVersion: String): Result {
        return try {
            val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "HyperVivoPods-Android")
            }
            try {
                val code = connection.responseCode
                when {
                    code == 404 -> return Result.NoRelease
                    code != 200 -> return Result.Failed
                }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name").trim()
                if (tag.isEmpty()) return Result.Failed
                val url = json.optString("html_url").trim().ifEmpty { RELEASES_URL }
                if (isNewer(tag, currentVersion)) {
                    Result.UpdateAvailable(tag, url)
                } else {
                    Result.UpToDate(tag)
                }
            } finally {
                connection.disconnect()
            }
        } catch (_: Throwable) {
            Result.Failed
        }
    }

    /** 比较 "v1.0.0" / "1.0" 这类版本号；仅比较前导数字段。 */
    internal fun isNewer(candidate: String, current: String): Boolean {
        val a = parseVersion(candidate)
        val b = parseVersion(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun parseVersion(value: String): List<Int> {
        val head = value.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
            .substringBefore(' ')
        return head.split('.').map { part -> part.toIntOrNull() ?: 0 }
    }
}

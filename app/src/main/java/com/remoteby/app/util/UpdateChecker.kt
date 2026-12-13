package com.remoteby.app.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/** Releases API 返回的最新 release（GitHub / Gitee 字段兼容，只取需要的部分）。 */
@Serializable
data class GithubRelease(
    val tag_name: String = "",
    val html_url: String = "",
    val name: String = "",
    val body: String = "",
    val description: String = ""   // Gitee 用 description 作为 release notes
)

sealed interface UpdateResult {
    data class Available(val version: String, val url: String, val notes: String, val source: String) : UpdateResult
    data object UpToDate : UpdateResult
    data class Failed(val reason: String) : UpdateResult
}

/** 更新源定义。 */
enum class UpdateSource(val id: String, val label: String) {
    GITHUB("github", "GitHub"),
    GITEE("gitee", "Gitee");

    companion object {
        fun of(id: String): UpdateSource = entries.find { it.id == id } ?: GITHUB
    }
}

/**
 * 检查是否有新版本，支持 GitHub / Gitee 两个更新源切换。
 * 使用 HttpURLConnection + kotlinx.serialization，无额外依赖。
 */
object UpdateChecker {
    private const val TIMEOUT = 10_000
    private val json = Json { ignoreUnknownKeys = true }

    private const val GH_API = "https://api.github.com/repos/hdiw666/RemoteBy/releases/latest"
    private const val GITEE_API = "https://gitee.com/api/v5/repos/hdiw666/RemoteBy/releases/latest"
    private const val GH_FALLBACK = "https://github.com/hdiw666/RemoteBy/releases"
    private const val GITEE_FALLBACK = "https://gitee.com/hdiw666/RemoteBy/releases"

    suspend fun check(currentVersion: String, sourceId: String = "github"): UpdateResult {
        val source = UpdateSource.of(sourceId)
        val api = if (source == UpdateSource.GITEE) GITEE_API else GH_API
        val fallbackUrl = if (source == UpdateSource.GITEE) GITEE_FALLBACK else GH_FALLBACK
        AppLogger.i("更新", "检查更新 current=$currentVersion source=${source.label}")

        return withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(api).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = TIMEOUT
                    readTimeout = TIMEOUT
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "RemoteBy-Android")
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream.bufferedReader().use { it.readText() }
                if (code !in 200..299) {
                    return@withContext UpdateResult.Failed("HTTP $code")
                }
                val release = json.decodeFromString<GithubRelease>(text)
                val latest = normalize(release.tag_name)
                if (latest.isEmpty()) {
                    return@withContext UpdateResult.Failed(L10n.pick("未找到版本信息", "No version information found"))
                }
                if (isNewer(latest, currentVersion)) {
                    val url = release.html_url.ifBlank {
                        "$fallbackUrl/tag/${release.tag_name.ifBlank { "v$latest" }}"
                    }
                    val notes = release.body.ifBlank { release.description }
                    AppLogger.i("更新", "发现新版本 $latest")
                    UpdateResult.Available(latest, url, notes, source.label)
                } else {
                    AppLogger.i("更新", "已是最新版本 $latest")
                    UpdateResult.UpToDate
                }
            } catch (e: Exception) {
                AppLogger.e("更新", "检查失败", e)
                UpdateResult.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun normalize(v: String): String =
        v.trim().removePrefix("v").removePrefix("V")

    private fun parse(v: String): List<Int> =
        normalize(v).split(".", "-", "+").mapNotNull { it.toIntOrNull() }

    /** 语义化版本比较：latest 是否新于 current。 */
    fun isNewer(latest: String, current: String): Boolean {
        val l = parse(latest)
        val c = parse(current)
        val n = maxOf(l.size, c.size)
        for (i in 0 until n) {
            val lv = l.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (lv > cv) return true
            if (lv < cv) return false
        }
        return false
    }
}

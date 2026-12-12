package com.remoteby.app.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/** GitHub Releases API 返回的最新 release（只取需要的字段）。 */
@Serializable
data class GithubRelease(
    val tag_name: String = "",
    val html_url: String = "",
    val name: String = "",
    val body: String = ""
)

sealed interface UpdateResult {
    data class Available(val version: String, val url: String, val notes: String) : UpdateResult
    data object UpToDate : UpdateResult
    data class Failed(val reason: String) : UpdateResult
}

/** 检查 GitHub 上是否有新版本。使用 HttpURLConnection + kotlinx.serialization，无额外依赖。 */
object UpdateChecker {
    private const val API = "https://api.github.com/repos/hdiw666/RemoteBy/releases/latest"
    private const val TIMEOUT = 10_000
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun check(currentVersion: String): UpdateResult = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT
                readTimeout = TIMEOUT
                setRequestProperty("Accept", "application/vnd.github+json")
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
            if (isNewer(latest, currentVersion)) {
                UpdateResult.Available(latest, release.html_url, release.body)
            } else {
                UpdateResult.UpToDate
            }
        } catch (e: Exception) {
            UpdateResult.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            conn?.disconnect()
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

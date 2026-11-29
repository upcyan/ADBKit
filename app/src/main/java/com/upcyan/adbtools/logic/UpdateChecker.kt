package com.upcyan.adbtools.logic

import com.upcyan.adbtools.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 检测到的新版本 */
data class UpdateInfo(
    val version: String,
    val releaseUrl: String,
    val notes: String,
)

/**
 * 用 GitHub 的 Releases API 比对版本。
 *
 * 匿名调用有每小时 60 次的上限，手动点一次检查远够用；不引第三方库，
 * 直接用 HttpURLConnection + 系统自带的 org.json。
 */
object UpdateChecker {

    private const val TAG = "UpdateChecker"
    private const val API_LATEST = "https://api.github.com/repos/upcyan/ADBKit/releases/latest"
    private const val FALLBACK_URL = "https://github.com/upcyan/ADBKit/releases"
    private const val TIMEOUT_MS = 10_000

    /**
     * @return null 表示已经是最新版本
     * @throws IOException 网络或接口异常，由调用方决定怎么提示
     */
    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        val json = JSONObject(fetch(API_LATEST))
        val tag = json.optString("tag_name").trim()
        if (tag.isEmpty()) throw IOException("接口没有返回 tag_name")

        val latest = tag.trimStart('v', 'V')
        // 线上版本不比本地新就不提示，等于或更旧都算"已是最新"
        if (compareVersion(latest, BuildConfig.VERSION_NAME) <= 0) return@withContext null

        UpdateInfo(
            version = latest,
            releaseUrl = json.optString("html_url").takeIf { it.isNotBlank() } ?: FALLBACK_URL,
            notes = json.optString("body").trim(),
        )
    }

    private fun fetch(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "ADBKit-Android")
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("GitHub 返回 HTTP $code")
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * 逐段按数字比较，避免字符串比较把 1.0.10 判成小于 1.0.9。
     * 预发布后缀（-beta）不参与比较，按主版本号算。
     */
    fun compareVersion(a: String, b: String): Int {
        val left = segments(a)
        val right = segments(b)
        for (i in 0 until maxOf(left.size, right.size)) {
            val l = left.getOrElse(i) { 0 }
            val r = right.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }
        return 0
    }

    private fun segments(version: String): List<Int> =
        version.trimStart('v', 'V')
            .split('.', '-', '+')
            .mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }

    val currentVersion: String get() = BuildConfig.VERSION_NAME
}

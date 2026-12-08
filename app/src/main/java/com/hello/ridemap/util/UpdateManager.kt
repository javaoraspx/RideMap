package com.hello.ridemap.util

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.io.File

private const val RELEASES_API = "https://api.github.com/repos/javaoraspx/RideMap/releases/latest"
// 私有仓库需在 App 内配置读取权限的令牌；留空则匿名访问（仅公开仓库有效）
private const val GITHUB_TOKEN = ""

data class AppUpdate(
    val tag: String,
    val versionName: String,
    val downloadUrl: String,
    val notes: String
)

/** 检查更新：仅请求 GitHub Releases API（几 KB），不下载 APK */
suspend fun checkForUpdate(): AppUpdate? = withContext(Dispatchers.IO) {
    var connection: HttpURLConnection? = null
    try {
        connection = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "RideMap-Android")
            if (GITHUB_TOKEN.isNotBlank()) setRequestProperty("Authorization", "Bearer $GITHUB_TOKEN")
        }
        if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
        val body = connection.inputStream.use { stream ->
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        }
        val json = JSONObject(body)
        val tag = json.optString("tag_name", "")
        if (tag.isBlank()) return@withContext null

        var downloadUrl = ""
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name", "")
                if (name.endsWith(".apk")) {
                    downloadUrl = asset.optString("browser_download_url", "")
                    break
                }
            }
        }
        if (downloadUrl.isBlank()) return@withContext null

        AppUpdate(
            tag = tag,
            versionName = tag.removePrefix("v"),
            downloadUrl = downloadUrl,
            notes = json.optString("body", "")
        )
    } catch (_: Exception) {
        null
    } finally {
        connection?.disconnect()
    }
}

/** 比较版本号：返回 true 表示远端版本比当前新 */
fun isNewerVersion(remote: String, current: String): Boolean {
    val r = parseVersion(remote)
    val c = parseVersion(current)
    for (i in 0 until maxOf(r.size, c.size)) {
        val rv = r.getOrElse(i) { 0 }
        val cv = c.getOrElse(i) { 0 }
        if (rv > cv) return true
        if (rv < cv) return false
    }
    return false
}

private fun parseVersion(v: String): List<Int> =
    v.removePrefix("v")
        .split(".", "-")
        .mapNotNull { it.toIntOrNull() }

/** 用系统 DownloadManager 下载 APK，下载完成后由系统通知栏点击安装 */
fun downloadApk(context: Context, update: AppUpdate) {
    val fileName = "ridemap-${update.tag}.apk"
    val request = DownloadManager.Request(Uri.parse(update.downloadUrl)).apply {
        setTitle("RideMap 更新")
        setDescription("正在下载 ${update.tag}")
        setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        setAllowedOverMetered(true)
        setAllowedOverRoaming(true)
    }
    val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    try {
        manager.enqueue(request)
        Toast.makeText(context, "已开始下载，完成后点击通知安装", Toast.LENGTH_LONG).show()
    } catch (e: Exception) {
        Toast.makeText(context, "下载失败：${e.message}", Toast.LENGTH_LONG).show()
    }
}

/** 安装指定 APK（用于下载完成后手动触发，需 FileProvider 授权） */
fun installApk(context: Context, apkName: String) {
    val file = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), apkName)
    if (!file.exists()) return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

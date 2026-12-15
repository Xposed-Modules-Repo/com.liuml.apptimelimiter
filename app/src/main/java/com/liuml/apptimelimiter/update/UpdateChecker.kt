package com.liuml.apptimelimiter.update

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.localization.AppLocaleController
import com.liuml.apptimelimiter.localization.SupportedLanguage
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object UpdateChecker {
    private fun runner(name: String) = UpdateCheckRunner<UpdateCheckResult>(
        launch = { work -> thread(name = name, isDaemon = true) { work() }; Unit },
        dispatch = { work -> check(Handler(Looper.getMainLooper()).post { work() }) { "update_dispatch_failed" } },
        failure = { UpdateCheckResult.Error(it.message ?: "更新检查失败，请重试") },
    )
    private val requests = runner("github-update-check")
    private val migrationRequests = runner("github-modern-upgrade-check")
    fun isChecking(): Boolean = requests.isRunning()
    fun check(context: Context, callback: (UpdateCheckResult) -> Unit) {
        requests.check(operation = { requestLatestRelease(isEnglish(context)) }, callback = callback)
    }

    fun checkModernUpgrade(context: Context, callback: (UpdateCheckResult) -> Unit) {
        migrationRequests.check(operation = { requestModernMigrationRelease(isEnglish(context)) }, callback = callback)
    }

    fun download(context: Context, release: ReleaseInfo): Long {
        val english = isEnglish(context)
        require(isTrustedReleaseAssetUrl(release.apkDownloadUrl)) {
            if (english) {
                "The update download URL is not from the official GitHub repository"
            } else {
                "更新下载地址不是官方 GitHub 仓库"
            }
        }
        val safeName = release.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?.let { File(it, safeName) }
            ?.takeIf(File::exists)
            ?.delete()
        val request = DownloadManager.Request(Uri.parse(release.apkDownloadUrl))
            .setTitle("${if (english) "Time Stop" else "时停"} ${release.version}")
            .setDescription(if (english) "Downloading update from GitHub" else "正在从 GitHub 下载更新")
            .setMimeType(APK_MIME_TYPE)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, safeName)
        val manager = context.getSystemService(DownloadManager::class.java)
            ?: error(if (english) "System download manager is unavailable" else "系统下载管理器不可用")
        return manager.enqueue(request)
    }

    private fun requestLatestRelease(english: Boolean): UpdateCheckResult {
        val connection = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "AppTimeLimiter/${BuildConfig.VERSION_NAME}")
        }
        return try {
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) error(
                if (english) "GitHub returned HTTP $responseCode" else "GitHub 返回 HTTP $responseCode",
            )
            val releases = JSONArray(readBoundedText(connection, MAX_RELEASE_RESPONSE_BYTES))
            val release = (0 until releases.length())
                .asSequence()
                .map(releases::getJSONObject)
                .firstOrNull {
                    isStableRelease(
                        draft = it.optBoolean("draft", false),
                        prerelease = it.optBoolean("prerelease", false),
                    )
                }
                ?: return UpdateCheckResult.Error(
                    if (english) "No GitHub release is currently available" else "GitHub 中暂时没有可用版本",
                )
            val assets = release.optJSONArray("assets") ?: JSONArray()
            val apkAsset = (0 until assets.length())
                .asSequence()
                .map(assets::getJSONObject)
                .firstOrNull {
                    isPublishableApkAsset(it.optString("name")) &&
                        isTrustedReleaseAssetUrl(it.optString("browser_download_url"))
                }
                ?: return UpdateCheckResult.Error(
                    if (english) "The latest release does not include an APK" else "最新版本没有附带 APK",
                )
            val info = ReleaseInfo(
                version = release.optString("tag_name").ifBlank { release.optString("name") },
                pageUrl = release.optString("html_url", REPOSITORY_URL),
                notes = release.optString("body"),
                apkName = apkAsset.getString("name"),
                apkDownloadUrl = apkAsset.getString("browser_download_url"),
            )
            if (isVersionNewer(info.version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)) {
                UpdateCheckResult.Available(info)
            } else {
                UpdateCheckResult.UpToDate(info.version)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun requestModernMigrationRelease(english: Boolean): UpdateCheckResult {
        val connection = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "AppTimeLimiter/${BuildConfig.VERSION_NAME}")
        }
        return try {
            if (connection.responseCode !in 200..299) error("GitHub HTTP ${connection.responseCode}")
            val releases = JSONArray(readBoundedText(connection, MAX_RELEASE_RESPONSE_BYTES))
            selectModernMigrationRelease(releases, english)
        } finally {
            connection.disconnect()
        }
    }

    const val REPOSITORY_URL = OFFICIAL_REPOSITORY_URL
    private const val RELEASES_API =
        "https://api.github.com/repos/Xposed-Modules-Repo/com.liuml.apptimelimiter/releases?per_page=10"
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    private fun isEnglish(context: Context): Boolean = AppLocaleController.resolvedLanguage(
        context,
        RuleRepository(context).getGlobalSettings().languageMode,
    ) == SupportedLanguage.ENGLISH

    private fun readBoundedText(connection: HttpURLConnection, maxBytes: Int): String {
        val output = StringBuilder()
        connection.inputStream.bufferedReader().use { reader ->
            val buffer = CharArray(8 * 1024)
            var total = 0
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "release_response_too_large" }
                output.append(buffer, 0, count)
            }
        }
        return output.toString()
    }

    private const val MAX_RELEASE_RESPONSE_BYTES = 512 * 1024
}

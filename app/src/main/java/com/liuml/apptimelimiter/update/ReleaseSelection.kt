package com.liuml.apptimelimiter.update

import java.net.URI
import org.json.JSONArray

internal const val OFFICIAL_REPOSITORY_URL = "https://github.com/Xposed-Modules-Repo/com.liuml.apptimelimiter"

data class ReleaseInfo(
    val version: String,
    val pageUrl: String,
    val notes: String,
    val apkName: String,
    val apkDownloadUrl: String,
)

sealed interface UpdateCheckResult {
    data class Available(val release: ReleaseInfo) : UpdateCheckResult
    data class UpToDate(val latestVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}


internal fun isStableRelease(draft: Boolean, prerelease: Boolean): Boolean = !draft && !prerelease

internal fun isPublishableApkAsset(name: String): Boolean {
    val normalized = name.trim().lowercase()
    return normalized.endsWith(".apk") &&
        "debug" !in normalized &&
        "unsigned" !in normalized
}

internal fun isTrustedReleaseAssetUrl(value: String): Boolean {
    val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) &&
        uri.host.equals("github.com", ignoreCase = true) &&
        uri.userInfo == null &&
        uri.port in setOf(-1, 443) &&
        uri.path.orEmpty().startsWith(OFFICIAL_RELEASE_DOWNLOAD_PREFIX)
}

internal fun isVersionNewer(candidate: String, current: String, currentCode: Int? = null): Boolean {
    val candidateCode = candidate.substringBefore('-', "").toIntOrNull()
    if (currentCode != null && candidateCode != null) return candidateCode > currentCode
    val candidateParts = versionParts(candidate)
    val currentParts = versionParts(current)
    val size = maxOf(candidateParts.size, currentParts.size)
    repeat(size) { index ->
        val candidatePart = candidateParts.getOrElse(index) { 0 }
        val currentPart = currentParts.getOrElse(index) { 0 }
        if (candidatePart != currentPart) return candidatePart > currentPart
    }
    return false
}

private const val OFFICIAL_RELEASE_DOWNLOAD_PREFIX =
    "/Xposed-Modules-Repo/com.liuml.apptimelimiter/releases/download/"

private fun versionParts(value: String): List<Int> {
    val normalized = value.trim().removePrefix("v").removePrefix("V")
    val releaseName = normalized.substringAfter('-', missingDelimiterValue = normalized)
        .takeIf { normalized.substringBefore('-').all(Char::isDigit) }
        ?: normalized
    return releaseName
        .substringBefore('-')
        .split('.')
        .map { part -> part.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
}

/** The migration build (52) hands off to a stable Modern APK, never to another migration APK. */
internal fun selectModernMigrationRelease(releases: JSONArray, english: Boolean): UpdateCheckResult {
    val candidates = (0 until releases.length()).mapNotNull { releases.optJSONObject(it) }
        .filter { isStableRelease(it.optBoolean("draft"), it.optBoolean("prerelease")) }
        .filter { (it.optString("tag_name").substringBefore('-').toIntOrNull() ?: 0) > 52 }
        .sortedByDescending { it.optString("tag_name").substringBefore('-').toIntOrNull() ?: 0 }
    for (release in candidates) {
        val assets = release.optJSONArray("assets") ?: continue
        val asset = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }.firstOrNull {
            val name = it.optString("name").lowercase()
            isPublishableApkAsset(name) && "migration" !in name && "legacy" !in name &&
                isTrustedReleaseAssetUrl(it.optString("browser_download_url"))
        } ?: continue
        return UpdateCheckResult.Available(ReleaseInfo(
            version = release.getString("tag_name"),
            pageUrl = release.optString("html_url", OFFICIAL_REPOSITORY_URL),
            notes = release.optString("body"),
            apkName = asset.getString("name"),
            apkDownloadUrl = asset.getString("browser_download_url"),
        ))
    }
    return UpdateCheckResult.Error(if (english) "No compatible stable Modern APK is available" else "暂未找到兼容的 Modern 正式版安装包，请稍后重试")
}

package com.liuml.apptimelimiter.update

import java.net.URI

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

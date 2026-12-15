package com.liuml.apptimelimiter.backup

import android.content.Context
import android.util.Base64
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.migration.PrivateRecoveryJournal
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.io.ByteArrayOutputStream
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class WebDavConfig(
    val endpoint: String,
    val username: String,
    val password: String,
    val syncPassword: CharArray,
)

sealed interface WebDavResult {
    data class Success(val remoteCreatedAtMillis: Long? = null) : WebDavResult
    data class Conflict(val local: PortableBackupV1, val remote: PortableBackupV1) : WebDavResult
    data class Failure(val reason: String) : WebDavResult
}

/** Network work is intentionally explicit and must be called off the UI thread. */
class WebDavRepository(context: Context) {
    private val appContext = context.applicationContext
    private val rules by lazy { RuleRepository(appContext) }
    private val baselinePrefs by lazy { appContext.getSharedPreferences("webdav_sync_baseline", Context.MODE_PRIVATE) }

    fun upload(config: WebDavConfig): WebDavResult = synchronized(UPLOAD_LOCK) {
        runCatching {
            val backup = rules.withAuthoritativeWriteLock {
                check(!PrivateRecoveryJournal(appContext, PrivateRecoveryJournal.MIGRATION).exists()) { "recovery_required" }
                PortableBackupRepository.recoverPendingImport(appContext)
                rules.exportPortableBackup(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
            }
            val plaintext = PortableBackupCodec.encode(backup)
            val encrypted = WebDavCrypto.encrypt(plaintext, config.syncPassword)
                .toByteArray(StandardCharsets.UTF_8)
            val local = PortableBackupDiffPolicy.fingerprint(backup)
            val remote = readRemote(config)
            when (val decision = WebDavWritePolicy.decide(local, remote?.version, baseline(config))) {
                is WebDavWritePolicy.Decision.Reject -> error(decision.reason)
                WebDavWritePolicy.Decision.Unchanged -> saveBaseline(config, checkNotNull(remote).version)
                is WebDavWritePolicy.Decision.Put -> {
                    putPayload(config, encrypted, decision)
                    // A successful status alone is insufficient (e.g. async acceptance or a proxy).
                    val verified = readRemote(config) ?: error("webdav_verify_failed")
                    check(verified.version.fingerprint == local) { "webdav_conflict" }
                    check(WebDavWritePolicy.strongEtag(verified.version.etag) != null) { "webdav_strong_etag_required" }
                    saveBaseline(config, verified.version)
                }
            }
            WebDavResult.Success(backup.createdAtMillis)
        }.getOrElse { WebDavResult.Failure(safeFailure(it, "webdav_upload_failed")) }
    }

    private fun putPayload(config: WebDavConfig, payload: ByteArray, condition: WebDavWritePolicy.Decision.Put) {
        val connection = open(config, config.endpoint, "PUT")
        try {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.setRequestProperty(condition.header, condition.value)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            WebDavWritePolicy.requireWriteSuccess(connection.responseCode)
        } finally {
            connection.disconnect()
        }
    }

    fun download(config: WebDavConfig): Result<PortableBackupV1> = runCatching {
        // Merely previewing a download must not authorize overwriting that remote revision.
        readRemote(config)?.backup ?: error("webdav_http_404")
    }.recoverCatching { throw IllegalStateException(safeFailure(it, "webdav_download_failed")) }

    private data class Remote(val backup: PortableBackupV1, val version: WebDavWritePolicy.Version)

    private fun readRemote(config: WebDavConfig): Remote? {
        val connection = open(config, config.endpoint, "GET")
        try {
            if (connection.responseCode == 404) return null
            check(connection.responseCode == 200) { "webdav_http_${connection.responseCode}" }
            val text = connection.inputStream.use { input ->
                val maxBytes = WebDavCrypto.MAX_PLAINTEXT_BYTES * 2
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= maxBytes) { "backup_too_large" }
                    bytes.write(buffer, 0, read)
                }
                String(bytes.toByteArray(), StandardCharsets.UTF_8)
            }
            val decoded = PortableBackupCodec.decode(WebDavCrypto.decrypt(text, config.syncPassword))
            when (val validation = PortableBackupPolicy.validate(decoded, appContext.packageName)) {
                is PortableBackupValidationResult.Valid -> return Remote(validation.backup,
                    WebDavWritePolicy.Version(connection.getHeaderField("ETag").orEmpty(),
                        PortableBackupDiffPolicy.fingerprint(validation.backup)))
                is PortableBackupValidationResult.Invalid -> error(validation.reason)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(config: WebDavConfig, endpoint: String, method: String): HttpURLConnection {
        val uri = URI(endpoint.trim())
        require(uri.scheme.equals("https", true)) { "webdav_https_required" }
        require(uri.userInfo == null && uri.rawFragment == null && uri.host.isNullOrBlank().not()) { "invalid_webdav_url" }
        return (URL(uri.toString()).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = TimeUnit.SECONDS.toMillis(10).toInt()
            readTimeout = TimeUnit.SECONDS.toMillis(20).toInt()
            useCaches = false
            // Credentials belong only to the explicitly configured endpoint.
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "TimeStop/${BuildConfig.VERSION_NAME}")
            val credentials = "${config.username}:${config.password}"
                .toByteArray(StandardCharsets.UTF_8)
            setRequestProperty("Authorization", "Basic ${Base64.encodeToString(credentials, Base64.NO_WRAP)}")
        }
    }

    private fun endpointKey(config: WebDavConfig) = webDavDigest(config.endpoint.trim() + "\n" + config.username)

    private fun baseline(config: WebDavConfig): WebDavWritePolicy.Version? = runCatching {
        val value = JSONObject(baselinePrefs.getString("last_verified", null) ?: return null)
        if (value.getString("endpoint") != endpointKey(config)) return null
        WebDavWritePolicy.Version(value.getString("etag"), value.getString("fingerprint"))
    }.getOrNull()

    private fun saveBaseline(config: WebDavConfig, version: WebDavWritePolicy.Version) {
        // One slot, even when the user changes endpoints; no credentials or endpoint URLs stored.
        check(baselinePrefs.edit().putString("last_verified", JSONObject()
            .put("endpoint", endpointKey(config)).put("etag", version.etag)
            .put("fingerprint", version.fingerprint).toString()).commit()) { "webdav_baseline_persist_failed" }
    }

    private fun safeFailure(error: Throwable, fallback: String): String {
        val code = error.message.orEmpty()
        return code.takeIf { it.matches(Regex("webdav_http_[0-9]{3}")) || it in setOf(
            "webdav_conflict", "webdav_strong_etag_required", "webdav_verify_failed", "webdav_https_required",
            "webdav_baseline_persist_failed", "webdav_backup_auth_failed", "invalid_webdav_url",
            "invalid_webdav_backup", "empty_sync_password", "backup_too_large", "integrity_mismatch",
            "unsupported_format", "unsupported_schema", "recovery_required") }
            ?: fallback
    }

    private companion object {
        val UPLOAD_LOCK = Any()
    }
}

internal fun webDavDigest(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(StandardCharsets.UTF_8))
    .joinToString("") { "%02x".format(it.toInt() and 0xff) }

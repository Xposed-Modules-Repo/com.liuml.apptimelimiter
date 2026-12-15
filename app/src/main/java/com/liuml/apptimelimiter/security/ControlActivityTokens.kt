package com.liuml.apptimelimiter.security

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * T-SEC-1：管控页的一次性进入令牌。
 *
 * 令牌用于“调用方不在已配置规则里、但仍需要拉起管控页”的跨进程场景。令牌绑定：
 * 调用 uid、目标包、`elapsedRealtime` 截止时间，并且**只能用一次**（消费即失效）。
 *
 * 密钥与已签发令牌都只保存在模块私有的 SharedPreferences 里（MODE_PRIVATE），
 * 不写入世界可读镜像、不写诊断、不进备份。签发端目前还没有接上 Provider 通道，
 * 接入方式是：`ipc/RuleProvider.kt` 增加一个只允许已管控 uid 调用的 METHOD，
 * 内部调用 [issue] 并把结果作为 `EXTRA_TOKEN` 附给要拉起的 Intent。
 */
object ControlActivityTokens {

    /** Intent extra 名；六个管控页都从它读取令牌。 */
    const val EXTRA_TOKEN = "control_entry_token"

    private const val TAG = "ControlActivityTokens"
    private const val PREFS_NAME = "control_entry_tokens"
    private const val KEY_SECRET = "token_secret"
    private const val KEY_ISSUED = "token_"
    private const val VERSION = "v1"
    const val DEFAULT_TTL_MILLIS: Long = 60_000L

    fun issue(
        context: Context,
        callerUid: Int,
        targetPackage: String?,
        ttlMillis: Long = DEFAULT_TTL_MILLIS,
        nowElapsedMillis: Long = SystemClock.elapsedRealtime(),
    ): String {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
            .let { Base64.encodeToString(it, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING) }
        val deadline = nowElapsedMillis + ttlMillis.coerceAtLeast(1L)
        val payload = listOf(VERSION, callerUid.toString(), targetPackage ?: "-", deadline.toString(), nonce)
            .joinToString(".")
        prefs(context).edit().putLong(KEY_ISSUED + nonce, deadline).apply()
        return "$payload.${signature(context, payload)}"
    }

    /**
     * 解析并消费令牌。返回 null 表示“验签失败或格式不对”，调用方按“没有令牌”处理；
     * 返回 [ControlActivityEntryPolicy.Token] 且 `consumed=true` 表示令牌合法但已被用过。
     */
    fun consume(
        context: Context,
        raw: String?,
        callerUid: Int,
        targetPackage: String?,
        nowElapsedMillis: Long = SystemClock.elapsedRealtime(),
    ): ControlActivityEntryPolicy.Token? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split('.')
        if (parts.size != 6 || parts[0] != VERSION) return null
        val payload = parts.subList(0, 5).joinToString(".")
        if (!constantTimeEquals(parts[5], signature(context, payload))) return null
        val tokenUid = parts[1].toIntOrNull() ?: return null
        val tokenTarget = parts[2].takeIf { it != "-" }
        val deadline = parts[3].toLongOrNull() ?: return null
        val nonce = parts[4]
        val preferences = prefs(context)
        val issued = preferences.getLong(KEY_ISSUED + nonce, -1L)
        val consumed = issued < 0
        if (!consumed) preferences.edit().remove(KEY_ISSUED + nonce).apply()
        return ControlActivityEntryPolicy.Token(
            callerUid = tokenUid,
            targetPackage = tokenTarget,
            deadlineElapsedMillis = deadline,
            consumed = consumed || deadline < nowElapsedMillis,
        )
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun signature(context: Context, payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret(context), "HmacSHA256"))
        return Base64.encodeToString(
            mac.doFinal(payload.toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING,
        )
    }

    /**
     * 取（必要时生成）HMAC 密钥。
     *
     * 密钥是凭据类数据：丢失会让“已签发但尚未消费”的令牌全部验签失败，因此生成时
     * 同步 `commit()` 并检查返回值。落盘失败**不阻断本进程**——继续用内存里的新密钥
     * 签发与验签；但重启后密钥会重新生成，此前签发的令牌全部失效，表现为页面被拒
     * （fail-closed，不会放行）。
     */
    private fun secret(context: Context): ByteArray {
        val preferences = prefs(context)
        val stored = preferences.getString(KEY_SECRET, null)
        if (stored != null) {
            val decoded = runCatching {
                Base64.decode(stored, Base64.NO_WRAP or Base64.URL_SAFE)
            }.getOrNull()
            if (decoded != null && decoded.size >= 32) return decoded
        }
        val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
        // 密钥属于“丢失即产生错误状态”的凭据，必须同步落盘并检查返回值：
        // 写入失败时本进程继续用内存里的新密钥签发与验签，但重启后密钥会重新生成，
        // 此前签发的一次性令牌全部验签失败 → fail-closed（页面被拒，不会被放行）。
        val persisted = preferences.edit()
            .putString(KEY_SECRET, Base64.encodeToString(fresh, Base64.NO_WRAP or Base64.URL_SAFE))
            .commit()
        if (!persisted) Log.w(TAG, "control_entry_secret_unpersisted")
        return fresh
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (index in a.indices) diff = diff or (a[index].code xor b[index].code)
        return diff == 0
    }
}

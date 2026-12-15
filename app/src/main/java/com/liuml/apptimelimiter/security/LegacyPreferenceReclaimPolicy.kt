package com.liuml.apptimelimiter.security

import java.security.MessageDigest

/**
 * A4 §7：`ManagerControlDatabase` 迁移完成后回收旧 SharedPreferences 的判定。
 *
 * 背景：`ManagerControlDatabase` 首次打开时把 `control_runtime_private_v1` 与
 * `parent_auth_runtime` 两个 SP 全量灌进 SQLite，但从不清理旧文件。旧 SP 停在迁移日，
 * 一旦有代码回退去读它、或用户降级安装旧 APK，就会读到与 DB 分叉的过期计数。
 *
 * 清理必须**先证明迁走的字节确实进了 DB**，再删文件：
 * 1. 迁移时对每个 namespace 存一份内容指纹（排序后带类型标签的 SHA-256）；
 * 2. 清理时重新计算指纹，并与 DB 里该 namespace 的内容逐键比对；
 * 3. 两者都一致才 `clear()` + `deleteSharedPreferences`。
 *
 * 任何不确定的情况都**不删**，只诊断——丢配额计数比留下过期文件更糟。
 * 本类只做判定与指纹计算，不碰 Android API，便于 JVM 单测。
 */
object LegacyPreferenceReclaimPolicy {

    /** 迁移不完整（指纹缺失或不匹配），旧 SP 保留。 */
    const val EVENT_MIGRATION_INCOMPLETE: String = "CONTROL_SP_MIGRATION_INCOMPLETE"

    /** 清理动作本身失败（IO 异常、`commit()` 返回 false 等），下次启动重试。 */
    const val EVENT_CLEANUP_FAILED: String = "LEGACY_PREFS_CLEANUP_FAILED"

    /** 清理成功。 */
    const val EVENT_RECLAIMED: String = "LEGACY_PREFS_RECLAIMED"

    /** 判定结果。 */
    enum class Decision {
        /** 旧 SP 已经空了（或不存在）：无事可做，不发诊断。 */
        NOTHING_TO_DO,

        /** 指纹一致且 DB 内容一致：可以清空并删除旧 SP。 */
        RECLAIM,

        /** 迁移时没写指纹（旧版本升级上来）：写入指纹，本次不删，下次启动再校验。 */
        DIGEST_MISSING,

        /** 指纹或内容对不上：保留旧文件并诊断，绝不删。 */
        DIGEST_MISMATCH,

        /** DB 里这个 namespace 是空的而 SP 还有数据：视为迁移未完成，保留旧文件。 */
        DATABASE_EMPTY,
    }

    /**
     * 把 SP 内容规范化成 `key → "类型:值"`，用于指纹与逐键比对。
     *
     * `Set` 先排序，避免迭代顺序不同导致假“不一致”。未知类型退化为 `toString()`，
     * 这类键在实际存储里不存在（值只有 Boolean/Int/Long/Float/String/Set）。
     */
    fun fingerprint(values: Map<String, *>): Map<String, String> {
        val out = linkedMapOf<String, String>()
        values.toSortedMap().forEach { (key, value) ->
            out[key] = when (value) {
                is Boolean -> "boolean:$value"
                is Int -> "int:$value"
                is Long -> "long:$value"
                is Float -> "float:$value"
                is String -> "string:$value"
                is Set<*> -> "set:" + value.filterIsInstance<String>().sorted().joinToString("\u0001")
                else -> "other:" + value.toString()
            }
        }
        return out
    }

    /** 内容指纹：`fingerprint` 的排序拼接后取 SHA-256（十六进制小写）。 */
    fun digest(values: Map<String, *>): String {
        val canonical = fingerprint(values).entries.joinToString("\u0000") { (key, value) -> "$key=$value" }
        val bytes = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { byte -> "%02x".format(byte) }
    }

    /** DB 是否真的含有旧 SP 的全部键值（逐键、按类型比较）。 */
    fun contentMatches(database: Map<String, *>, legacy: Map<String, *>): Boolean {
        if (legacy.isEmpty()) return false
        val db = fingerprint(database)
        val sp = fingerprint(legacy)
        return sp.all { (key, value) -> db[key] == value }
    }

    /**
     * 决定要不要删除旧 SP。
     *
     * 判定顺序（前面的优先）：旧 SP 为空 → DB 为空 → 内容不一致 → 指纹缺失 → 指纹不一致 → 删。
     */
    fun decide(
        storedDigest: String?,
        currentDigest: String,
        legacyEmpty: Boolean,
        databaseEmpty: Boolean,
        contentMatches: Boolean,
    ): Decision {
        if (legacyEmpty) return Decision.NOTHING_TO_DO
        if (databaseEmpty) return Decision.DATABASE_EMPTY
        if (!contentMatches) return Decision.DIGEST_MISMATCH
        if (storedDigest.isNullOrBlank()) return Decision.DIGEST_MISSING
        if (storedDigest != currentDigest) return Decision.DIGEST_MISMATCH
        return Decision.RECLAIM
    }

    /** 诊断消息（不含任何键值内容，只带 namespace 与原因）。 */
    fun diagnosticMessage(namespace: String, reason: String): String =
        "namespace=$namespace reason=$reason action=keep_legacy_prefs"
}

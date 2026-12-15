package com.liuml.apptimelimiter.security

import android.content.Context

/**
 * SEC-2：管控页入口令牌的签发端。
 *
 * 六个管控 Activity 都是 `exported=true`（Hook 要从**目标应用进程**拉起它们，
 * 不能改成 `exported=false`，也不能挂 signature 权限）。入口闸门
 * [ControlActivityGuard] 因此认三种证明：本进程、已配置管理的调用方、一次性令牌。
 * 在签发端接上之前令牌分支不可达——本文件就是那条分支的起点。
 *
 * 签发口径：
 * - **本进程**不需要令牌（闸门直接判 `SELF`），这里直接拒绝，避免“自己给自己发牌”；
 * - 只有 [managedPackages]（＝已配置规则/分组成员）里的调用方才能签发，
 *   否则任何应用都能给自己发一张进管控页的牌，等于把闸门拆了；
 * - 目标包名可空（＝就是调用方自己），给了就必须也在管理集合里，免得拿 A 的令牌开 B 的页；
 * - 令牌只证明“管理端在本次这一刻为该 uid + 目标包签发过”，一次性、60 秒过期，
 *   密钥材料留在模块私有存储（[ControlActivityTokens]）。
 *
 * 纯判定在 [decide]，可 JVM 测；[issue] 才碰 `SharedPreferences`。
 */
object ControlEntryTokenIssuer {

    /** 拒绝原因；`wire` 是进诊断与回执的稳定字符串，别改。 */
    enum class Rejection(val wire: String) {
        NONE("ok"),
        SELF_CALLER("self_caller"),
        UNKNOWN_CALLER("unknown_caller"),
        UNMANAGED_CALLER("unmanaged_caller"),
        INVALID_TARGET("invalid_target"),
        ISSUE_FAILED("issue_failed"),
    }

    data class Decision(val rejection: Rejection) {
        val mayIssue: Boolean get() = rejection == Rejection.NONE
    }

    data class Verdict(
        val rejection: Rejection,
        val issued: String? = null,
        val deadlineElapsedMillis: Long = 0L,
    ) {
        val accepted: Boolean get() = rejection == Rejection.NONE && !issued.isNullOrBlank()
    }

    /** 纯判定：能不能给这个调用方签发令牌。不做 I/O。 */
    fun decide(
        callerUid: Int,
        callerPackages: Set<String>,
        managedPackages: Set<String>,
        targetPackage: String?,
        selfUid: Int,
    ): Decision {
        if (callerUid == selfUid) return Decision(Rejection.SELF_CALLER)
        if (callerUid < 0 || callerPackages.isEmpty()) return Decision(Rejection.UNKNOWN_CALLER)
        if (callerPackages.none { it in managedPackages }) return Decision(Rejection.UNMANAGED_CALLER)
        val target = targetPackage?.takeIf { it.isNotBlank() }
        if (target != null && target !in managedPackages) return Decision(Rejection.INVALID_TARGET)
        return Decision(Rejection.NONE)
    }

    /** 判定通过才真正签发；任何异常都折算成 [Rejection.ISSUE_FAILED]（fail-closed）。 */
    fun issue(
        context: Context,
        callerUid: Int,
        callerPackages: Set<String>,
        managedPackages: Set<String>,
        targetPackage: String?,
        selfUid: Int,
        nowElapsedMillis: Long,
        ttlMillis: Long = ControlActivityTokens.DEFAULT_TTL_MILLIS,
    ): Verdict {
        val decision = decide(callerUid, callerPackages, managedPackages, targetPackage, selfUid)
        if (!decision.mayIssue) return Verdict(decision.rejection)
        val target = targetPackage?.takeIf { it.isNotBlank() }
        val token = runCatching {
            ControlActivityTokens.issue(context, callerUid, target, ttlMillis, nowElapsedMillis)
        }.getOrNull() ?: return Verdict(Rejection.ISSUE_FAILED)
        return Verdict(
            rejection = Rejection.NONE,
            issued = token,
            deadlineElapsedMillis = nowElapsedMillis + ttlMillis.coerceAtLeast(0L),
        )
    }
}

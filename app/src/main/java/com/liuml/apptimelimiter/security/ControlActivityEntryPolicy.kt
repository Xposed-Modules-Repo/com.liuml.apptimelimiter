package com.liuml.apptimelimiter.security

/**
 * T-SEC-1：管控页（限制页 / 决策页 / 专注页 / 计划页 / 家长解锁页 / 家长验证 bootstrap）的入参判定。
 *
 * 这些页面必须保持 `exported=true`：Hook 在**被管控目标应用的进程里**（uid 是目标应用）
 * 用 `startActivity` 拉起它们，改成 `exported=false` 或加 signature 级权限会当场打死整条链路。
 * 代价是任何应用都能拉起家长验证页（钓鱼面），因此这里做调用方判定：
 *
 *  - 本进程（uid 相同）→ 允许：管理端/无障碍服务自己拉起；
 *  - 已配置规则的应用（managed caller）→ 允许：Hook 在目标应用进程里拉起；
 *  - 携带 Provider 签发的一次性令牌 → 允许（令牌绑定调用 uid + 目标包 + elapsed 截止 + 一次性消费）；
 *  - 其它 → 拒绝，调用方立刻 `finish()`，不渲染任何内容。
 *
 * 纯函数，无 Android 依赖，可 JVM 测试。
 */
object ControlActivityEntryPolicy {

    /** The framework's result recipient must be the configured target of this page. */
    fun allowsTaskResultCaller(caller: String?, target: String?, manager: String, configured: Set<String>): Boolean =
        !caller.isNullOrBlank() && caller == target && caller != manager && caller in configured

    const val EVENT_REJECTED = "CONTROL_ACTIVITY_REJECTED"

    /** 判定结果；`wire` 是写进诊断的稳定串，不要本地化。 */
    enum class Reason(val wire: String) {
        SELF("self"),
        TOKEN("token"),
        MANAGED_CALLER("managed_caller"),
        NO_TOKEN("no_token"),
        EXPIRED("expired"),
        CONSUMED("consumed"),
        PACKAGE_MISMATCH("pkg_mismatch"),
        UNKNOWN_CALLER("unknown_caller"),

        /**
         * 进程被系统回收后按保存态重建（外部应用无法构造 `savedInstanceState`）。
         *
         * **允许“恢复既有的会话/会话 id”，禁止“产生新的授权”**：重建后可以接回已授予的
         * 限制 UI 会话与解锁会话；但新令牌、新解锁、新规则写入、新的启动次数计数都必须
         * 重新走正常入参判定，不能借重建分支发生。
         */
        RESTORED("restored"),
    }

    /**
     * 已解出的令牌内容。[consumed] 为真表示令牌合法但已被使用；
     * 无法验签的令牌由调用方判为“没有令牌”，不进入本结构。
     */
    data class Token(
        val callerUid: Int,
        val targetPackage: String?,
        val deadlineElapsedMillis: Long,
        val consumed: Boolean,
    )

    data class Request(
        val selfUid: Int,
        val callerUid: Int,
        val callerPackages: Set<String> = emptySet(),
        val managedPackages: Set<String> = emptySet(),
        val intentTargetPackage: String? = null,
        val token: Token? = null,
        val nowElapsedMillis: Long = 0L,
        /** Activity 正在从保存态重建：系统可能不再提供调用 uid，此时不应误杀。 */
        val restoring: Boolean = false,
    )

    fun decide(request: Request): Reason {
        if (request.callerUid >= 0 && request.callerUid == request.selfUid) return Reason.SELF

        val token = request.token
        if (token != null) {
            if (token.consumed) return Reason.CONSUMED
            if (token.deadlineElapsedMillis < request.nowElapsedMillis) return Reason.EXPIRED
            if (request.callerUid >= 0 && token.callerUid != request.callerUid) {
                return Reason.PACKAGE_MISMATCH
            }
            val target = request.intentTargetPackage
            if (target != null && token.targetPackage != null && target != token.targetPackage) {
                return Reason.PACKAGE_MISMATCH
            }
            return Reason.TOKEN
        }

        if (request.callerUid < 0) {
            // 保存态重建 / 系统接管时拿不到调用 uid：放行但记为不明来源。
            return if (request.restoring) Reason.RESTORED else Reason.UNKNOWN_CALLER
        }
        if (request.callerPackages.isEmpty()) return Reason.UNKNOWN_CALLER

        val managed = request.callerPackages.any { it in request.managedPackages }
        val target = request.intentTargetPackage
        if (managed) {
            return if (target == null || target in request.callerPackages) {
                Reason.MANAGED_CALLER
            } else {
                // 已管控应用不能替另一个包拉起管控页。
                Reason.PACKAGE_MISMATCH
            }
        }
        return Reason.NO_TOKEN
    }

    /**
     * 判定结果是否放行进入页面。
     *
     * [Reason.RESTORED] 允许“恢复既有的会话/会话 id”，禁止“产生新的授权”：新令牌、
     * 新解锁、新规则写入、新的启动次数计数都必须重新通过正常入参判定。
     */
    fun isAllowed(reason: Reason): Boolean =
        reason == Reason.SELF ||
            reason == Reason.RESTORED ||
            reason == Reason.TOKEN ||
            reason == Reason.MANAGED_CALLER

    /** 诊断消息；只含包名与 uid，不含令牌原文。 */
    fun diagnosticMessage(
        activity: String,
        reason: Reason,
        callerUid: Int,
        callerPackages: Set<String>,
    ): String {
        val packages = if (callerPackages.isEmpty()) "-" else callerPackages.sorted().joinToString(",")
        return "activity=$activity reason=${reason.wire} caller=$callerUid packages=$packages"
    }
}

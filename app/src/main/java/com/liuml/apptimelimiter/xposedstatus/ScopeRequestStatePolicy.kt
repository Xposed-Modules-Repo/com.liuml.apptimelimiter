package com.liuml.apptimelimiter.xposedstatus

/**
 * T-SCOPE：作用域申请在界面上的三态。
 *
 * 唯一真源是 `ScopeSyncSnapshot.requestState`；`null` 表示“眼下没有等待作用域的目标应用”，
 * 与“有目标应用但一次都没申请过”是两件事，不要用空集合表达后者。
 */
enum class ScopeRequestState {
    /** 有目标应用还没进作用域，但本代次从未发出过申请。 */
    NOT_REQUESTED,

    /** 申请已交给 LSPosed，等待用户在框架通知里点“允许”。 */
    AWAITING_APPROVAL,

    /** 申请失败或只批了一部分，`ScopeSyncSnapshot.lastError` 带原因。 */
    FAILED,
}

/**
 * 由快照事实推导三态。纯函数、无 Android 依赖，可 JVM 测试。
 *
 * 不变式：
 * - `pendingCount <= 0 && failedCount <= 0` → `null`（界面走“已同步”分支）；
 * - 有失败应用或带 `lastError` → `FAILED`，**优先级高于** `AWAITING_APPROVAL`，
 *   否则用户会一直等一个已经失败的申请；
 * - 只有一次申请都没发过（`lastRequestAtMillis <= 0`）才是 `NOT_REQUESTED`。
 */
object ScopeRequestStatePolicy {
    fun resolve(
        pendingCount: Int,
        failedCount: Int,
        lastError: String?,
        lastRequestAtMillis: Long,
    ): ScopeRequestState? = when {
        pendingCount <= 0 && failedCount <= 0 -> null
        failedCount > 0 || !lastError.isNullOrBlank() -> ScopeRequestState.FAILED
        lastRequestAtMillis > 0L -> ScopeRequestState.AWAITING_APPROVAL
        else -> ScopeRequestState.NOT_REQUESTED
    }
}

/**
 * 什么时候可以把“本代次已自动申请过”落盘。
 *
 * 不变式：**只有全部批准且无错误才消耗代次**。任何未批准（用户没点通知、只批了一部分、
 * 框架报错）都不落盘，下一次自动同步会重试——这正是“作用域加法不落地、且永不自愈”
 * 的修复点。手动申请（`automatic == false`）永不消耗代次。
 */
object ScopeAutoRequestPolicy {
    private const val RETRY_COOLDOWN_MILLIS = 10L * 60L * 1_000L

    /** Only requests issued for this configuration can suppress its automatic retry. */
    fun isInRetryWindow(
        generation: String,
        requestedGeneration: String?,
        requestedAtMillis: Long,
        nowMillis: Long,
    ): Boolean = requestedGeneration == generation && requestedAtMillis > 0L &&
        nowMillis >= requestedAtMillis && nowMillis - requestedAtMillis < RETRY_COOLDOWN_MILLIS

    fun shouldConsumeGeneration(
        automatic: Boolean,
        approvedCount: Int,
        pendingCount: Int,
        errorMessage: String?,
    ): Boolean = automatic && approvedCount > 0 && pendingCount <= 0 && errorMessage == null

    /** A previously granted package missing from a fresh scope needs an explicit user request. */
    fun revokedPackages(
        desired: Set<String>,
        actual: Set<String>,
        previouslyInScope: Set<String>,
        frameworkReadable: Boolean,
    ): Set<String> = if (frameworkReadable) desired.intersect(previouslyInScope) - actual else emptySet()

    /** A refresh or auto-retry can offer first-time requests. Only deliberate reauthorization can offer revoked grants. */
    fun requestPackages(
        missingPackages: Set<String>,
        revokedPackages: Set<String>,
        autoRequestSuppressed: Boolean,
        allowRevoked: Boolean,
    ): Set<String> = when {
        autoRequestSuppressed -> emptySet()
        allowRevoked -> missingPackages
        else -> missingPackages - revokedPackages
    }
}

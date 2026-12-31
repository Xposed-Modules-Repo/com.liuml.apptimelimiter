package com.liuml.apptimelimiter.xposedstatus

enum class HookTargetState {
    UP_TO_DATE,
    STALE,
    RELOADING,
    FAILED,
    UNKNOWN,
}

data class XposedRunningTarget(
    val processName: String,
    val loadedVersionCode: Long,
    val state: HookTargetState,
)

data class XposedFrameworkSnapshot(
    val connected: Boolean = false,
    val frameworkName: String? = null,
    val frameworkVersion: String? = null,
    val apiVersion: Int = 0,
    val scopePackages: Set<String> = emptySet(),
    val runningTargets: List<XposedRunningTarget> = emptyList(),
    val capturedAtMillis: Long = 0L,
    val stale: Boolean = false,
    val errorMessage: String? = null,
    val revision: Long = 0L,
)

enum class ScopeSyncPackageState {
    SYNCED,
    WAITING_CONFIRMATION,
    FAILED,
    FRAMEWORK_UNREADABLE,
}

data class ScopeSyncSnapshot(
    val connected: Boolean = false,
    val stale: Boolean = false,
    val syncing: Boolean = false,
    val desiredPackages: Set<String> = emptySet(),
    val actualPackages: Set<String> = emptySet(),
    val pendingPackages: Set<String> = emptySet(),
    val failedPackages: Set<String> = emptySet(),
    val lastError: String? = null,

    /**
     * T-SCOPE：作用域申请的三态（未申请过 / 待批准 / 申请失败）。
     *
     * `null` 表示眼下没有等待作用域的目标应用（已同步或无可同步项），界面据此走“已同步”分支。
     * 由 `ScopeRequestStatePolicy.resolve` 统一推导，不要在界面里自己判。
     */
    val requestState: ScopeRequestState? = null,
    val targetGeneration: String = "",
    val updatedAtMillis: Long = 0L,
    /** Previously observed in scope, still configured, and absent from a readable scope. */
    val revokedPackages: Set<String> = emptySet(),
) {
    fun stateFor(packageName: String): ScopeSyncPackageState = when {
        !connected || stale -> ScopeSyncPackageState.FRAMEWORK_UNREADABLE
        packageName in actualPackages -> ScopeSyncPackageState.SYNCED
        packageName in failedPackages -> ScopeSyncPackageState.FAILED
        else -> ScopeSyncPackageState.WAITING_CONFIRMATION
    }
}

enum class ManagedAppHookState {
    NOT_IN_SCOPE,
    IN_SCOPE_IDLE,
    RUNNING_CURRENT,
    RUNNING_STALE,
    RUNNING_FAILED,
    LEGACY_VERIFIED,
    COMPATIBILITY_PENDING,
}

object XposedStatusPolicy {
    fun resolve(
        packageName: String,
        snapshot: XposedFrameworkSnapshot,
        legacyHookVersionCode: Int,
        currentVersionCode: Int,
    ): ManagedAppHookState {
        val targets = snapshot.runningTargets.filter {
            processBelongsToPackage(it.processName, packageName)
        }
        if (!snapshot.connected || snapshot.stale) {
            val previouslyObserved = legacyHookVersionCode > 0 || targets.any {
                it.state == HookTargetState.UP_TO_DATE && it.loadedVersionCode >= currentVersionCode
            }
            return if (previouslyObserved) {
                ManagedAppHookState.LEGACY_VERIFIED
            } else {
                ManagedAppHookState.COMPATIBILITY_PENDING
            }
        }
        if (packageName !in snapshot.scopePackages) {
            return ManagedAppHookState.NOT_IN_SCOPE
        }
        if (targets.isEmpty()) {
            return if (legacyHookVersionCode > 0) {
                ManagedAppHookState.LEGACY_VERIFIED
            } else {
                ManagedAppHookState.IN_SCOPE_IDLE
            }
        }
        if (targets.any { it.state == HookTargetState.FAILED }) {
            return ManagedAppHookState.RUNNING_FAILED
        }
        if (
            targets.any {
                it.state == HookTargetState.STALE ||
                    (it.loadedVersionCode > 0 && it.loadedVersionCode < currentVersionCode)
            }
        ) {
            return ManagedAppHookState.RUNNING_STALE
        }
        if (targets.any { it.state != HookTargetState.UP_TO_DATE || it.loadedVersionCode <= 0 }) {
            return if (legacyHookVersionCode > 0) {
                ManagedAppHookState.LEGACY_VERIFIED
            } else {
                ManagedAppHookState.COMPATIBILITY_PENDING
            }
        }
        return ManagedAppHookState.RUNNING_CURRENT
    }

    fun isScopeReady(state: ManagedAppHookState): Boolean =
        state == ManagedAppHookState.IN_SCOPE_IDLE ||
            state == ManagedAppHookState.RUNNING_CURRENT

    internal fun processBelongsToPackage(processName: String, packageName: String): Boolean =
        processName == packageName || processName.startsWith("$packageName:")
}

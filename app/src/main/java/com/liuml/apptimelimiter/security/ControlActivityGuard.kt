package com.liuml.apptimelimiter.security

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Process
import android.os.SystemClock
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository

/**
 * T-SEC-1：六个 exported 管控页的统一入口闸门。
 *
 * 判定逻辑在纯函数 [ControlActivityEntryPolicy] 里，这里只负责取 Android 侧事实
 * （调用 uid、调用方包名、已配置规则的包、Intent 目标包、一次性令牌）并写诊断。
 *
 * 用法：在 `onCreate` 里 `super.onCreate` 之后、**任何内容渲染之前**调用
 * `if (!ControlActivityGuard.admit(this, savedInstanceState != null)) return`。
 */
object ControlActivityGuard {

    internal fun verifiedParentAuthTaskCaller(activity: Activity): ParentAuthTaskEntryPolicy.Caller? {
        val forwarded = activity.intent.flags and Intent.FLAG_ACTIVITY_FORWARD_RESULT != 0
        val caller = activity.callingPackage.takeUnless { forwarded }
        val installedUid = caller?.let {
            runCatching { activity.packageManager.getPackageUid(it, 0) }.getOrDefault(-1)
        } ?: -1
        val supportsSharedUid = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        val launchedUid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { activity.launchedFromUid }.getOrDefault(-1)
        } else -1
        val proof = ParentAuthTaskEntryPolicy.verifiedCaller(
            caller, installedUid, launchedUid, Process.myUid(), requireLaunchUid = supportsSharedUid,
        )
        if (proof == null) runCatching {
            DiagnosticsRepository(activity.applicationContext).appendRateLimited(
                level = "WARN",
                packageName = activity.packageName,
                event = ControlActivityEntryPolicy.EVENT_REJECTED,
                stateSignature = "ParentUnlockActivity|task_entry_caller_invalid",
                message = "activity=ParentUnlockActivity reason=task_entry_caller_invalid",
            )
        }
        return proof
    }

    internal fun admitTaskCaller(activity: Activity, targetPackage: String?): Boolean {
        val caller = activity.callingPackage
        val configured = runCatching { RuleRepository(activity.applicationContext).configuredPackages() }
            .getOrDefault(emptySet())
        val admitted = ControlActivityEntryPolicy.allowsTaskResultCaller(caller, targetPackage, activity.packageName, configured)
        android.util.Log.i("TimeStop", "TASK_CONTROL_CALLER task=${activity.taskId}; " +
            "page=${activity.javaClass.simpleName}; resultCaller=$caller; admitted=$admitted")
        return admitted
    }

    /** 各页可能携带“这是给哪个包看的”的 extra 名，按顺序取第一个非空值。 */
    private val TARGET_PACKAGE_EXTRAS = listOf("package", "target_package", "extra_package")

    fun admit(
        activity: Activity,
        restoring: Boolean = false,
        requireResultCaller: Boolean = false,
    ): Boolean {
        if (requireResultCaller) {
            // Android supplies callingPackage only for a launch with a result. The bootstrap
            // checks the configured-package allowlist again before granting any access.
            val caller = activity.callingPackage
            return !caller.isNullOrBlank() && caller != activity.packageName &&
                caller == targetPackageOf(activity)
        }
        val decision = evaluate(activity, restoring)
        if (ControlActivityEntryPolicy.isAllowed(decision.reason)) return true
        runCatching {
            DiagnosticsRepository(activity.applicationContext).appendRateLimited(
                level = "WARN",
                packageName = activity.applicationContext.packageName,
                event = ControlActivityEntryPolicy.EVENT_REJECTED,
                stateSignature = "${activity.javaClass.simpleName}|${decision.reason.wire}|${decision.callerUid}",
                message = decision.message,
            )
        }
        return false
    }

    data class Decision(
        val reason: ControlActivityEntryPolicy.Reason,
        val callerUid: Int,
        val callerPackages: Set<String>,
        val message: String,
    )

    private fun evaluate(activity: Activity, restoring: Boolean): Decision {
        val context = activity.applicationContext
        val callerUid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { activity.launchedFromUid }.getOrDefault(-1)
        } else {
            -1
        }
        val callerPackages = if (callerUid >= 0) {
            runCatching {
                activity.packageManager.getPackagesForUid(callerUid)?.toSet().orEmpty()
            }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val managedPackages = runCatching {
            RuleRepository(context).configuredPackages()
        }.getOrDefault(emptySet())
        val targetPackage = targetPackageOf(activity)
        val token = runCatching {
            ControlActivityTokens.consume(
                context = context,
                raw = activity.intent?.getStringExtra(ControlActivityTokens.EXTRA_TOKEN),
                callerUid = callerUid,
                targetPackage = targetPackage,
            )
        }.getOrNull()
        val reason = ControlActivityEntryPolicy.decide(
            ControlActivityEntryPolicy.Request(
                selfUid = Process.myUid(),
                callerUid = callerUid,
                callerPackages = callerPackages,
                managedPackages = managedPackages,
                intentTargetPackage = targetPackage,
                token = token,
                nowElapsedMillis = SystemClock.elapsedRealtime(),
                restoring = restoring,
            ),
        )
        return Decision(
            reason = reason,
            callerUid = callerUid,
            callerPackages = callerPackages,
            message = ControlActivityEntryPolicy.diagnosticMessage(
                activity = activity.javaClass.simpleName,
                reason = reason,
                callerUid = callerUid,
                callerPackages = callerPackages,
            ),
        )
    }

    private fun targetPackageOf(activity: Activity): String? {
        val intent = activity.intent ?: return null
        return TARGET_PACKAGE_EXTRAS.firstNotNullOfOrNull { key ->
            runCatching { intent.getStringExtra(key) }.getOrNull()?.takeIf { it.isNotBlank() }
        }
    }
}

package com.liuml.apptimelimiter.core

/**
 * Whether a local (in-process) session-plan dialog may be shown right now.
 *
 * The dialog is used by two very different callers:
 * - `REPLAN`: the user changed the plan while the app is in front; the host is a live activity.
 * - `INITIAL`: the provider gate could not hand out a ticket and the hook degraded to the local
 *   dialog ([com.liuml.apptimelimiter.xposed.AppTimeLimitHook.degradeToLocalDialog]). It runs in the
 *   target process, which may see no manager at all.
 *
 * Both are legitimate, so `mode` must *not* gate visibility on its own — an earlier guard
 * (`mode != REPLAN`) silently disabled the degraded path and produced `dialog_returned_null`
 * retry storms. Only the activity lifecycle may block: a finishing/destroyed host cannot own a
 * window, and the next resume will re-prompt through the normal path.
 */
object SessionPlanDialogGatePolicy {
    fun shouldShow(activityFinishing: Boolean, activityDestroyed: Boolean): Boolean =
        !activityFinishing && !activityDestroyed

    /** Convenience overload that also documents the mode, which does not affect the verdict. */
    fun shouldShow(mode: Any?, activityFinishing: Boolean, activityDestroyed: Boolean): Boolean =
        shouldShow(activityFinishing, activityDestroyed)
}

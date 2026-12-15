package com.liuml.apptimelimiter.xposed

import android.app.Activity
import android.util.Log
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.data.RuleRepository
import de.robv.android.xposed.XSharedPreferences

/**
 * Resolves the module's uid inside a target process without assuming package visibility.
 *
 * Android 11+ may hide the module package from the hooked app, so `getApplicationInfo` throws
 * `NameNotFoundException`. The manager publishes its uid into the world-readable mirror
 * (`device.manager_uid`), which is authoritative for binder checks and needs no query. A lookup
 * failure must never block a page or a gate: callers treat `-1` as "unknown" and skip the uid
 * check, because the surrounding checks (bound task, package, session token) still apply.
 */
internal object ModuleUid {
    private const val MODULE_PACKAGE = "com.liuml.apptimelimiter"
    private const val KEY_MANAGER_UID = "device.manager_uid"

    @Volatile
    private var cachedUid: Int = Int.MIN_VALUE

    @Volatile
    private var failureLogged: Boolean = false

    fun resolve(activity: Activity?): Int {
        val cached = cachedUid
        if (cached > 0) return cached
        val fromMirror = runCatching {
            XSharedPreferences(
                MODULE_PACKAGE,
                RuleRepository.PREFS_NAME,
            ).getInt(KEY_MANAGER_UID, -1)
        }.getOrDefault(-1)
        if (fromMirror > 0) {
            cachedUid = fromMirror
            return fromMirror
        }
        val context = activity?.applicationContext ?: return -1
        val resolved = runCatching {
            context.packageManager.getApplicationInfo(BuildConfig.APPLICATION_ID, 0).uid
        }.getOrElse { failure ->
            if (!failureLogged) {
                failureLogged = true
                Log.w("AppTimeLimiter", "MODULE_UID_UNAVAILABLE cause=${failure.javaClass.simpleName}")
            }
            -1
        }
        if (resolved > 0) cachedUid = resolved
        return resolved
    }
}

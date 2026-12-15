package com.liuml.apptimelimiter.data

import android.content.Context
import com.liuml.apptimelimiter.core.ControlPresentation
import com.liuml.apptimelimiter.core.PackageNamePolicy

/** Device-local presentation only. Never part of rule mirrors or portable backups. */
class ControlPresentationPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "control_presentation_private", Context.MODE_PRIVATE,
    )

    fun get(packageName: String): ControlPresentation {
        if (!PackageNamePolicy.isValid(packageName)) return ControlPresentation.EXTERNAL_COMPAT
        return runCatching {
            ControlPresentation.valueOf(
                preferences.getString("presentation.$packageName", null)
                    ?: ControlPresentation.EXTERNAL_COMPAT.name,
            )
        }.getOrDefault(ControlPresentation.EXTERNAL_COMPAT)
    }

    /** Synchronous disk result; callers should write on an IO dispatcher. */
    fun set(packageName: String, presentation: ControlPresentation): Boolean {
        if (!PackageNamePolicy.isValid(packageName)) return false
        return runCatching {
            val editor = preferences.edit()
            if (presentation == ControlPresentation.EXTERNAL_COMPAT) {
                editor.remove("presentation.$packageName")
            } else {
                editor.putString("presentation.$packageName", presentation.name)
            }
            editor.commit()
        }.getOrDefault(false)
    }
}

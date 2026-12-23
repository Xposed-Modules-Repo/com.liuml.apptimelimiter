package com.liuml.apptimelimiter.xposedstatus

import android.content.SharedPreferences
import java.util.LinkedHashSet

// libxposed sends the concrete Set through a Bundle. The framework may lack Kotlin collection classes.
internal fun remotePreferenceStringSet(values: Set<*>): Set<String> =
    values.filterIsInstanceTo(LinkedHashSet<String>())

internal fun replaceRemoteRulePreferences(editor: SharedPreferences.Editor, values: Map<String, *>) {
    val replacement = editor.clear()
    values.forEach { (key, value) ->
        when (value) {
            is Boolean -> replacement.putBoolean(key, value)
            is Float -> replacement.putFloat(key, value)
            is Int -> replacement.putInt(key, value)
            is Long -> replacement.putLong(key, value)
            is String -> replacement.putString(key, value)
            is Set<*> -> replacement.putStringSet(key, remotePreferenceStringSet(value))
            null -> replacement.remove(key)
        }
    }
    check(replacement.commit()) { "Remote preferences commit failed" }
}

internal data class RemoteRuleSubmission(val entries: Int, val rulesetGeneration: Long?)

internal data class RemoteRuleSubmissionDiagnostic(
    val level: String,
    val event: String,
    val message: String,
    val stateSignature: String = event,
)

internal fun Result<RemoteRuleSubmission>.toRemoteRuleSubmissionDiagnostic(
    errorSummary: (Throwable) -> String,
): RemoteRuleSubmissionDiagnostic = fold(
    onSuccess = {
        RemoteRuleSubmissionDiagnostic(
            level = "INFO",
            event = "XPOSED_REMOTE_RULES_SUBMITTED",
            message = "entries=${it.entries}, rulesetGeneration=${it.rulesetGeneration}, " +
                "clientCommit=true, remoteReadback=unverified",
            stateSignature = "${it.entries}:${it.rulesetGeneration}",
        )
    },
    onFailure = {
        RemoteRuleSubmissionDiagnostic("ERROR", "XPOSED_REMOTE_RULES_SYNC_FAILED", errorSummary(it))
    },
)

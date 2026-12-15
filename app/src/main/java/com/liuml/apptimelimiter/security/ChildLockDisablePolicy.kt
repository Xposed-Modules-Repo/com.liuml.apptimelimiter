package com.liuml.apptimelimiter.security

/**
 * Ordering and failure contract for "disable Control Lock" (A-35).
 *
 * The old flow wrote `childLockEnabled = false` first and only then cleared the private authority.
 * Two failure modes followed from that order:
 *  - `ParentAuthStore.initialize()` throws `IllegalStateException("parent_auth_restore_failed")`
 *    inside `Dispatchers.IO`, was not wrapped in `runCatching`, and crashed the manager.
 *  - If it had been survived, the device would sit in "public says disabled, private authority
 *    still usable": the public flag is read by the hook and the mirror, so the visible state and
 *    the authoritative PIN store disagreed.
 *
 * The contract below is the fix: **private first, public last**. Any private failure leaves the
 * public setting untouched (still "enabled" = fail closed) and produces a diagnostic instead of a
 * crash. [ORDER] is the executable documentation of that sequence; the caller drives it and
 * reports the outcome through [finish].
 */
object ChildLockDisablePolicy {
    enum class Step {
        /** `ParentAuthStore.initialize()` + `clear()`: the step that may throw and must run first. */
        CLEAR_PARENT_AUTH,
        /** `ChildLockRepository.disableAfterAuthentication()`. */
        CLEAR_PIN,
        /** `BiometricRecoveryManager.deleteRecoveryKey()`: best effort, never blocks the disable. */
        DELETE_BIOMETRIC_KEY,
        /** `saveGlobalSettings(childLockEnabled = false)`: only reached when all of the above worked. */
        WRITE_PUBLIC_DISABLED,
    }

    val ORDER: List<Step> = listOf(
        Step.CLEAR_PARENT_AUTH,
        Step.CLEAR_PIN,
        Step.DELETE_BIOMETRIC_KEY,
        Step.WRITE_PUBLIC_DISABLED,
    )

    enum class Failure {
        NONE,
        PARENT_AUTH_RESTORE_FAILED,
        PIN_CLEAR_FAILED,
        SETTINGS_SAVE_FAILED,
    }

    /** What the UI and the diagnostics need to know after one attempt. */
    data class Decision(
        val failure: Failure,
        val publicSettingUnchanged: Boolean,
        val diagnosticEvent: String,
        val diagnosticMessage: String,
    ) {
        val succeeded: Boolean get() = failure == Failure.NONE
    }

    const val EVENT_DISABLED: String = "CHILD_LOCK_DISABLED"
    const val EVENT_DISABLE_FAILED: String = "CHILD_LOCK_DISABLE_FAILED"

    private const val MAX_REASON_LENGTH = 120

    /**
     * @param parentAuthError the throwable raised by the private authority cleanup, or `null`.
     * @param pinCleared result of `ChildLockRepository.disableAfterAuthentication()`.
     * @param settingsSaved result of writing `childLockEnabled = false` (only attempted when the
     *   private steps succeeded; pass `false` when it was skipped).
     */
    fun finish(
        parentAuthError: Throwable?,
        pinCleared: Boolean,
        settingsSaved: Boolean,
    ): Decision = when {
        parentAuthError != null -> Decision(
            failure = Failure.PARENT_AUTH_RESTORE_FAILED,
            publicSettingUnchanged = true,
            diagnosticEvent = EVENT_DISABLE_FAILED,
            diagnosticMessage = "stage=parent_auth reason=${reason(parentAuthError)} result=fail_closed",
        )

        !pinCleared -> Decision(
            failure = Failure.PIN_CLEAR_FAILED,
            publicSettingUnchanged = true,
            diagnosticEvent = EVENT_DISABLE_FAILED,
            diagnosticMessage = "stage=pin_clear reason=pin_not_cleared result=fail_closed",
        )

        !settingsSaved -> Decision(
            failure = Failure.SETTINGS_SAVE_FAILED,
            publicSettingUnchanged = true,
            diagnosticEvent = EVENT_DISABLE_FAILED,
            diagnosticMessage = "stage=settings reason=save_rejected result=fail_closed",
        )

        else -> Decision(
            failure = Failure.NONE,
            publicSettingUnchanged = false,
            diagnosticEvent = EVENT_DISABLED,
            diagnosticMessage = "source=settings",
        )
    }

    /** True when the caller may start the public write at all. */
    fun mayWritePublicSetting(parentAuthError: Throwable?, pinCleared: Boolean): Boolean =
        parentAuthError == null && pinCleared

    /** Stable, bounded reason text: never a stack trace, never multi-line. */
    fun reason(error: Throwable?): String {
        val raw = error?.message?.takeIf { it.isNotBlank() }
            ?: error?.javaClass?.simpleName
            ?: "unknown"
        return raw.replace('\n', ' ').replace('\r', ' ').trim().take(MAX_REASON_LENGTH)
    }
}

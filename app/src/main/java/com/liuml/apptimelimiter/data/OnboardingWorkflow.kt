package com.liuml.apptimelimiter.data

import com.liuml.apptimelimiter.core.OnboardingEntryMode
import com.liuml.apptimelimiter.core.OnboardingPhase
import com.liuml.apptimelimiter.core.OnboardingStep
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** The MODE transaction used by the screen; publishes the next step only after durable save. */
internal class OnboardingModeSave {
    private val running = AtomicBoolean()
    suspend fun persist(
        state: OnboardingState,
        readSettings: suspend () -> GlobalSettings,
        saveDraft: suspend (OnboardingState) -> Boolean,
        busy: (Boolean) -> Unit,
    ): OnboardingState? {
        if (!running.compareAndSet(false, true)) return null
        busy(true)
        try {
            val mode = if (state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION) readSettings().protectionMode
                else state.selectedMode ?: error("protection_mode_not_selected")
            val next = state.copy(selectedMode = mode, step = OnboardingStep.PERMISSION,
                completedPhases = state.completedPhases + OnboardingPhase.MODE_SELECTED, recentErrorSummary = null)
            check(saveDraft(next)) { "onboarding_draft_save_failed" }
            return next
        } finally {
            running.set(false)
            busy(false)
        }
    }
}

/** Stale/cancelled reads cannot leave loading stuck or clear a newer read's loading state. */
internal class OnboardingTargetLoad {
    private val revision = AtomicLong()
    suspend fun load(packageName: String?, read: suspend (String) -> Pair<AppRule, AppGroup?>,
                     publish: (Pair<AppRule, AppGroup?>?) -> Unit, loading: (Boolean) -> Unit) {
        val request = revision.incrementAndGet()
        loading(packageName != null)
        try {
            val result = packageName?.let { read(it) }
            if (revision.get() == request) publish(result)
        } finally {
            if (revision.get() == request) loading(false)
        }
    }
}

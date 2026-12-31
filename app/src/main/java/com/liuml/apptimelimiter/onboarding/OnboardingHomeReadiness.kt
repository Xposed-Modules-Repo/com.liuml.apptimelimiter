package com.liuml.apptimelimiter.onboarding

import kotlinx.coroutines.CancellationException

internal enum class OnboardingHomeReadiness {
    READY,
    NOT_READY,
    CHECK_UNAVAILABLE,
}

/**
 * Only a positive protection check can complete setup. Rule persistence is independent
 * of whether the check confirms protection or has an available result.
 */
internal suspend fun checkOnboardingHomeReadiness(
    verify: suspend () -> Boolean,
): OnboardingHomeReadiness = try {
    if (verify()) OnboardingHomeReadiness.READY else OnboardingHomeReadiness.NOT_READY
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    OnboardingHomeReadiness.CHECK_UNAVAILABLE
}

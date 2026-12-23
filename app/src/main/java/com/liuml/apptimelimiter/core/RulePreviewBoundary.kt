package com.liuml.apptimelimiter.core

/**
 * Waits only for the next boundary supplied by the rule evaluator. If wall time moved backwards
 * during the delay, use the remaining time to that same boundary.
 */
internal suspend fun awaitRulePreviewBoundary(
    boundaryMillis: Long,
    nowMillis: () -> Long,
    waitMillis: suspend (Long) -> Unit,
) {
    var remaining = boundaryMillis - nowMillis()
    while (remaining > 0L) {
        waitMillis(remaining)
        remaining = boundaryMillis - nowMillis()
    }
}

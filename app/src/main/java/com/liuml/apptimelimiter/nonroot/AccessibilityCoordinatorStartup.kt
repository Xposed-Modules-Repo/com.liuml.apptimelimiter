package com.liuml.apptimelimiter.nonroot

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** One authority wait per live service binding. Call start and stop on the service dispatcher. */
internal class AccessibilityCoordinatorStartup(
    private val scope: CoroutineScope,
    private val authorityReady: StateFlow<Boolean>,
    private val connect: () -> Unit,
) {
    private var pending: Job? = null

    fun start() {
        stop()
        pending = scope.launch {
            authorityReady.first { it }
            connect()
        }
    }

    fun stop() {
        pending?.cancel()
        pending = null
    }
}

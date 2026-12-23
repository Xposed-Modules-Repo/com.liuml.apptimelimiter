package com.liuml.apptimelimiter.ipc

import com.liuml.apptimelimiter.data.ProtectionMode
import java.time.LocalDate

/** A fully scoped independent launch request after the normal Provider validation. */
internal data class DailyLaunchTransportScope(
    val packageName: String,
    val mode: ProtectionMode,
    val day: LocalDate,
    val ruleVersion: Long,
    val modeGeneration: Long,
    val rulesetGeneration: Long,
    val requestId: String,
    val deadlineElapsed: Long,
)

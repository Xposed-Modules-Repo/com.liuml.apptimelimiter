package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ForceStopEnhancement
import com.liuml.apptimelimiter.data.ProtectionMode

object ProtectionExecutionPolicy {
    fun hookMayExecute(mode: ProtectionMode): Boolean = mode == ProtectionMode.XPOSED

    fun nonRootMayExecute(mode: ProtectionMode): Boolean = mode.usesNonRoot

    /**
     * A manager close action needs a target task identified by the chosen executor. The
     * selection of an enhancement alone does not prove that the target can be closed.
     * The action must still revalidate the bound task and report the real executor result.
     */
    fun canOfferManagedTaskClose(
        mode: ProtectionMode,
        enhancement: ForceStopEnhancement,
        hasBoundTask: Boolean,
        shizukuReady: Boolean,
    ): Boolean = nonRootMayExecute(mode) && hasBoundTask && when (enhancement) {
        ForceStopEnhancement.NONE -> false
        ForceStopEnhancement.ROOT -> true
        ForceStopEnhancement.SHIZUKU -> shizukuReady
    }

    fun ruleSnapshotMayExecute(
        mode: ProtectionMode,
        trustedNonRootRequest: Boolean,
    ): Boolean = if (trustedNonRootRequest) {
        nonRootMayExecute(mode)
    } else {
        hookMayExecute(mode)
    }

    fun acceptHookSideEffect(mode: ProtectionMode): Boolean = hookMayExecute(mode)

    /**
     * Usage reports arriving through the exported provider are external Hook side effects unless
     * they come from Time Stop's own UID. Legacy Hook builds may omit their version metadata, so
     * that field must never be used to bypass the selected protection mode.
     */
    fun acceptUsageReport(
        mode: ProtectionMode,
        trustedManagerRequest: Boolean,
    ): Boolean = trustedManagerRequest || acceptHookSideEffect(mode)
}

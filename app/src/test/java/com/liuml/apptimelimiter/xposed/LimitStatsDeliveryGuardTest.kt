package com.liuml.apptimelimiter.xposed

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitStatsDeliveryGuardTest {
    private val source = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .map { File(it, "app/src/main/java/com/liuml/apptimelimiter/xposed/AppTimeLimitHook.kt") }
        .first { it.isFile }.readText()

    @Test fun windowQuotaSettlementUsesTheClaimedIncident() {
        val block = source.substringAfter("private fun blockForQuota(")
            .substringBefore("private fun reportDuplicateQuotaIncident(")
        val stats = block.substringAfter("if (incidentClaim.isNewIncident) {")
            .substringBefore("if (incidentClaim.isNewIncident) {")
        assertTrue("The window path must pass the full claim ID to the durable outbox",
            "limitHitIncrement = 1" in stats && "incidentId = incidentClaim.incidentId" in stats)
    }

    @Test fun queuedQuotaCanConnectWithoutWarningClient() {
        val connect = source.substringAfter("private fun connectStatsProvider(")
            .substringBefore("private fun callStatsProvider(")
        assertTrue("Cold statistics connection must be independent of warning settings",
            "providerBootstrapIo.execute" in connect && "acquireUnstableContentProviderClient" in connect)
        val flush = source.substringAfter("private fun flushUsageEvents(")
            .substringBefore("private fun hasPendingUsageIncrements(")
        val send = flush.indexOf("callStatsProvider(")
        val ack = flush.indexOf("if (!persisted)", send)
        val remove = flush.indexOf("pendingLimitHitsByIncident.remove(incidentId)", ack)
        assertTrue("An acknowledged transport call is required before removing an event",
            send >= 0 && ack > send && remove > ack)
    }

    @Test fun mirrorOnlyStatisticsTransportCanReportLiveStatusOnConnection() {
        val status = source.substringAfter("private fun reportHookStatus(")
            .substringBefore("private fun loadStatsOutbox(")
        assertTrue("Live heartbeat must use the transport available to the statistics sender",
            "callStatsProvider(" in status && "method = RuleContract.METHOD_REPORT_HOOK_STATUS" in status)
        val connect = source.substringAfter("private fun connectStatsProvider(")
            .substringBefore("private fun callStatsProvider(")
        val report = connect.substringAfter("flushUsageEvents(context)")
        assertTrue("Either client can win the asynchronous connection race and finish the missed report",
            "currentResumedActivity()" in report && "reportHookStatus(activity, liveRule)" in report &&
                "existingRuleClient == null" !in report)
        assertTrue("Only a still-resumed Activity on a real rule snapshot may report current health",
            "currentResumedActivity() === activity" in status && "rule.isDegradedSnapshot()" in status &&
                "exitScheduled = exitScheduled" in status && "rule.protectionMode == ProtectionMode.XPOSED" in status)
        assertTrue("The legacy success boolean must be distinguished from a verified generation",
            "KEY_HOOK_STATUS_ACK_PROTOCOL" in status &&
                "containsKey(RuleContract.KEY_HOOK_MODE_GENERATION)" in status &&
                "SystemClock.elapsedRealtime(), generation, heartbeatConnection" in status)
        val elapsedBatch = source.substringAfter("private fun flushOrdinaryUsageDay(")
            .substringBefore("private fun hasPendingUsageIncrements(")
        assertTrue("A historical batch cannot carry any heartbeat",
            "METHOD_REPORT_HOOK_STATUS" !in elapsedBatch && "KEY_HOOK_MODE_GENERATION" !in elapsedBatch)
    }
}

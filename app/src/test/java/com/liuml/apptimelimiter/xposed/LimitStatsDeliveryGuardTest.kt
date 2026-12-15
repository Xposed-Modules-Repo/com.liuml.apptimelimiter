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
}

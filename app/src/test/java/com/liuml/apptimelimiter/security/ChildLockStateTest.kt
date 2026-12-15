package com.liuml.apptimelimiter.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T07：管控锁状态不一致时不得静默关闭；重建 PIN 必须先通过设备凭据。
 */
class ChildLockStateTest {
    @Test
    fun `inconsistentDoesNotSilentlyDisable`() {
        // 全局意图为开启、私有 PIN 记录缺失 —— 这就是清数据/还原/迁移异常后的组合。
        assertTrue(ChildLockIntegrity.isInconsistent(persistedIntentEnabled = true, lockConfigured = false))

        // 判定只产出“保持开启 + 记录诊断”的结论，不存在把意图改写成 false 的分支。
        val signature = ChildLockIntegrity.diagnosticSignature(
            persistedIntentEnabled = true,
            lockConfigured = false,
        )
        assertEquals("intent=true,configured=false", signature)
        assertTrue(ChildLockIntegrity.shouldReport(lastReportedSignature = null, signature = signature))
        assertFalse(
            "同一签名不应重复写诊断日志",
            ChildLockIntegrity.shouldReport(lastReportedSignature = signature, signature = signature),
        )
        assertTrue(
            "签名变化（例如重建后又丢失）应重新记录",
            ChildLockIntegrity.shouldReport(lastReportedSignature = "intent=true,configured=true", signature = signature),
        )
    }

    @Test
    fun `configuredLockIsConsistent`() {
        assertFalse(ChildLockIntegrity.isInconsistent(persistedIntentEnabled = true, lockConfigured = true))
    }

    @Test
    fun `absentLockIsConsistent`() {
        assertFalse(ChildLockIntegrity.isInconsistent(persistedIntentEnabled = false, lockConfigured = false))
        // 私有记录存在但全局意图为关闭：以意图为准，也属于一致状态。
        assertFalse(ChildLockIntegrity.isInconsistent(persistedIntentEnabled = false, lockConfigured = true))
    }

    @Test
    fun `rebuildWithoutDeviceCredentialIsDenied`() {
        assertEquals(
            ChildLockRebuildPolicy.Decision.DENIED_NO_CREDENTIAL,
            ChildLockRebuildPolicy.decide(DeviceCredentialResult.Unavailable),
        )
    }

    @Test
    fun `rebuildAfterDeviceCredentialSuccessIsAllowed`() {
        assertEquals(
            ChildLockRebuildPolicy.Decision.ALLOWED,
            ChildLockRebuildPolicy.decide(DeviceCredentialResult.Success),
        )
    }

    @Test
    fun `rebuildAfterCancelIsDenied`() {
        assertEquals(
            ChildLockRebuildPolicy.Decision.DENIED_CANCELLED,
            ChildLockRebuildPolicy.decide(DeviceCredentialResult.Cancelled),
        )
        assertEquals(
            "未收到任何验证结果时同样不得放行",
            ChildLockRebuildPolicy.Decision.DENIED_CANCELLED,
            ChildLockRebuildPolicy.decide(null),
        )
    }

    @Test
    fun `rebuildAfterFailureIsDenied`() {
        assertEquals(
            ChildLockRebuildPolicy.Decision.DENIED_FAILED,
            ChildLockRebuildPolicy.decide(DeviceCredentialResult.Failed("code=7")),
        )
    }
}

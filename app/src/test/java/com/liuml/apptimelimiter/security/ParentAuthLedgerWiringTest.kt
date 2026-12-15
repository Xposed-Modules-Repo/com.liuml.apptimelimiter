package com.liuml.apptimelimiter.security

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 账本接线守卫：策略类本身是纯函数（`ParentAuthLedgerPolicyTest` 覆盖窗口语义），
 * 这里只钉住三件“删掉就会静默退化成 0”的接线，防止以后重构把记录点或持久化悄悄拿掉。
 */
class ParentAuthLedgerWiringTest {

    private fun store(): String = listOf(
        File("src/main/java/com/liuml/apptimelimiter/security/ParentAuthStore.kt"),
        File("app/src/main/java/com/liuml/apptimelimiter/security/ParentAuthStore.kt"),
    ).first { it.exists() }.readText()

    @Test
    fun everyChallengeRecordsAnUnlockRequest() {
        val source = store()
        assertTrue(
            "ParentAuthStore 必须在签发挑战时记账（recordUnlockRequest(dayAt(nowMillis))）",
            source.contains("recordUnlockRequest(dayAt(nowMillis))"),
        )
        assertTrue("账本起点必须记录，否则界面只能永远显示未知", source.contains("requestsStartDay"))
    }

    @Test
    fun theLedgerIsPersistedAndRestored() {
        val source = store()
        assertTrue(source.contains("KEY_REQUEST_DAYS"))
        assertTrue(source.contains("KEY_REQUEST_START_DAY"))
        assertTrue("读回路径必须存在，否则重启后统计归零", source.contains("restoreRequestLedger()"))
    }

    @Test
    fun aFailedTransactionRollsTheLedgerBack() {
        val source = store()
        assertTrue(
            "回滚必须同时还原账本，否则失败的重试会重复计数",
            source.contains("requestsByDay.clear(); requestsByDay.putAll(oldRequests)"),
        )
        assertTrue(source.contains("requestsStartDay = oldRequestStart"))
    }
}

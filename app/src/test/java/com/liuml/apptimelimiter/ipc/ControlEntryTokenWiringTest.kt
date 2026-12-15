package com.liuml.apptimelimiter.ipc

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SEC-2 接线守卫：令牌签发端必须留在 Provider 里，且必须走“已管控调用方”口径。
 *
 * 纯判定由 [com.liuml.apptimelimiter.security.ControlEntryTokenIssuerTest] 覆盖；
 * 这里钉住的是“接线没被改掉”——方法名、调用 uid 来源、管理集合来源、响应字段。
 */
class ControlEntryTokenWiringTest {

    private fun sourceRoot(): File {
        val local = File("src/main/java")
        return if (local.isDirectory) local else File("app/src/main/java")
    }

    private fun provider(): String =
        File(sourceRoot(), "com/liuml/apptimelimiter/ipc/RuleProvider.kt").readText()

    private fun issuer(): String =
        File(sourceRoot(), "com/liuml/apptimelimiter/security/ControlEntryTokenIssuer.kt").readText()

    @Test
    fun theProviderStillDispatchesTheIssueMethod() {
        val text = provider()
        val branch = text.indexOf("RuleContract.METHOD_ISSUE_CONTROL_ENTRY_TOKEN ->")
        assertTrue("RuleProvider 必须保留令牌签发分支", branch >= 0)
        val block = text.substring(branch, minOf(text.length, branch + 1200))
        assertTrue("必须用 Binder 的调用 uid，不能信任入参", block.contains("Binder.getCallingUid()"))
        assertTrue("管理集合必须来自 RuleRepository", block.contains("ruleRepository.configuredPackages()"))
        assertTrue("必须回传令牌体", block.contains("RuleContract.KEY_CONTROL_ENTRY_TOKEN"))
        assertTrue("必须回传截止时刻", block.contains("RuleContract.KEY_CONTROL_ENTRY_DEADLINE_ELAPSED"))
        assertTrue("拒绝原因要能进诊断", block.contains("verdict.rejection.wire"))
    }

    @Test
    fun theContractStringsAreTheOnesTheGateConsumes() {
        assertEquals("issue_control_entry_token", RuleContract.METHOD_ISSUE_CONTROL_ENTRY_TOKEN)
        assertEquals("control_entry_token", RuleContract.KEY_CONTROL_ENTRY_TOKEN)
        assertEquals("control_entry_deadline_elapsed", RuleContract.KEY_CONTROL_ENTRY_DEADLINE_ELAPSED)
    }

    @Test
    fun issuanceStaysRestrictedToManagedCallers() {
        val text = issuer()
        assertTrue("自调用必须被拒", text.contains("callerUid == selfUid"))
        assertTrue("未归类调用方必须被拒", text.contains("callerPackages.isEmpty()"))
        assertTrue("非管理调用方必须被拒", text.contains("callerPackages.none { it in managedPackages }"))
        assertTrue("目标包必须在管理集合里", text.contains("target !in managedPackages"))
        assertTrue("签发失败必须 fail-closed", text.contains("Rejection.ISSUE_FAILED"))
    }

    @Test
    fun theIssuerOnlyTouchesPrivateTokenStorage() {
        val text = issuer()
        assertTrue("令牌只能交给 ControlActivityTokens 生成", text.contains("ControlActivityTokens.issue("))
        assertTrue("不得把令牌写进世界可读镜像", !text.contains("rules_manager") && !text.contains("MODE_WORLD_READABLE"))
    }
}

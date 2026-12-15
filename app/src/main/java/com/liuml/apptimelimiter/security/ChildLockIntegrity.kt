package com.liuml.apptimelimiter.security

/**
 * T07：管控锁意图与私有 PIN 记录的一致性判定。
 *
 * 全局设置 `childLockEnabled` 表达“用户要求开启管控锁”，而 [ChildLockRepository.isEnabled]
 * 还要求 salt/verifier 都在。清除数据、还原备份或迁移异常会让两者分离：意图仍为开启，
 * 私有记录已缺失。旧实现会直接把意图改写成 false，等于静默把管控锁关掉。
 * 本对象只做纯判定，调用方据此保持失败关闭（fail-closed）并留下诊断记录。
 */
object ChildLockIntegrity {
    /** 全局意图为开启，但私有 PIN 记录缺失或损坏。 */
    fun isInconsistent(persistedIntentEnabled: Boolean, lockConfigured: Boolean): Boolean =
        persistedIntentEnabled && !lockConfigured

    /** 诊断事件签名：组合不变时不重复写日志。 */
    fun diagnosticSignature(persistedIntentEnabled: Boolean, lockConfigured: Boolean): String =
        "intent=$persistedIntentEnabled,configured=$lockConfigured"

    fun shouldReport(lastReportedSignature: String?, signature: String): Boolean =
        lastReportedSignature != signature
}

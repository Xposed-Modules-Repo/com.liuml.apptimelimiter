package com.liuml.apptimelimiter.core

/**
 * Decides whether an exhausted allowance may start a cooldown.
 *
 * A cooldown is a hard block for minutes, so it may only begin when the user has no way left to
 * extend: not inside an extension window, and today's extension slots are used up (or the entry is
 * switched off).
 *
 * An unknown slot count is neither "used up" nor "free forever": holding a cooldown on a guess
 * would lock the app while a usable entry still exists, but holding it every single time would let a
 * broken provider hand out a permanent免冷却. The count therefore holds once per day per scope and
 * starts the cooldown on the second attempt; [unknownHeldToday] carries that persisted fact in.
 *
 * "还能不能延时"的判据不再由本对象自己拼布尔：唯一口径是 [ExtensionOfferPolicy.offer]，本对象只把
 * 它的结果翻译成"是否认领冷却"。旧的三布尔重载仅为兼容保留。
 */
object CooldownStartGatePolicy {

    /**
     * 用 [ExtensionOfferPolicy.offer] 的结果判定是否认领冷却（新调用点走这个重载）。
     *
     * - 有活动延时时窗 → 不认领；
     * - `Available` → 用户还能买，不认领；但**次数不可读**时只宽限一次：`unknownHeldToday` 为真
     *   说明当天已经宽限过，这次必须认领（否则坏掉的 Provider 能换来永久免冷却）；
     * - `Unavailable` → 没有任何延时入口，认领。
     */
    fun shouldStartCooldown(
        inExtensionGrace: Boolean,
        offer: ExtensionOffer,
        unknownHeldToday: Boolean = false,
    ): Boolean {
        if (inExtensionGrace) return false
        return when (offer) {
            is ExtensionOffer.Available -> offer.remainingCount == null && unknownHeldToday
            is ExtensionOffer.Unavailable -> true
        }
    }

    @Deprecated(
        message = "「还能不能延时」的判据已收敛到 ExtensionOfferPolicy.offer；" +
            "用 shouldStartCooldown(inExtensionGrace, offer, unknownHeldToday) 重载。",
        replaceWith = ReplaceWith("CooldownStartGatePolicy.shouldStartCooldown(inExtensionGrace, ExtensionOfferPolicy.offer(...), unknownHeldToday)"),
    )
    fun shouldStartCooldown(
        inExtensionGrace: Boolean,
        extensionEnabled: Boolean,
        extensionMillis: Long,
        remainingCount: Int,
        unknownHeldToday: Boolean = false,
    ): Boolean {
        if (inExtensionGrace) return false
        if (!extensionEnabled || extensionMillis <= 0L) return true
        if (remainingCount < 0) return unknownHeldToday
        return remainingCount == 0
    }
}

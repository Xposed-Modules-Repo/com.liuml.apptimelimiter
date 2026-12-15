package com.liuml.apptimelimiter.core

/** Why the extension action cannot be used right now; presentation only, never authority. */
enum class ExtensionBlock { NONE, DISABLED, SCHEDULE, COOLDOWN, DAILY_TIME, QUOTA_UNAVAILABLE, DAILY_QUOTA, SESSION_QUOTA }

/**
 * [visible] means the host offers the action at all; [enabled] means a tap can succeed.
 * A visible but disabled action must still show [ExtensionBlock] copy so the owner can tell
 * an exhausted quota from a rendering failure.
 */
data class ExtensionActionState(
    val visible: Boolean,
    val enabled: Boolean,
    val block: ExtensionBlock,
) {
    val primary: Boolean get() = visible && enabled
}

object RestrictionActionPolicy {
    fun extensionAction(
        extensionEnabled: Boolean,
        stateOffersExtension: Boolean,
        scheduleBlocked: Boolean,
        cooldownRemainingMillis: Long,
        remainingToday: Int?,
        remainingSession: Int?,
        dailyLaunchBlocked: Boolean = false,
        dailyTimeBlocked: Boolean = false,
    ): ExtensionActionState {
        if (!extensionEnabled) return ExtensionActionState(false, false, ExtensionBlock.DISABLED)
        if (!stateOffersExtension || dailyLaunchBlocked) return ExtensionActionState(false, false, ExtensionBlock.NONE)
        val block = when {
            scheduleBlocked -> ExtensionBlock.SCHEDULE
            cooldownRemainingMillis > 0L -> ExtensionBlock.COOLDOWN
            dailyTimeBlocked -> ExtensionBlock.DAILY_TIME
            remainingToday != null && remainingToday <= 0 -> ExtensionBlock.DAILY_QUOTA
            remainingSession != null && remainingSession <= 0 -> ExtensionBlock.SESSION_QUOTA
            remainingToday == null || remainingSession == null -> ExtensionBlock.QUOTA_UNAVAILABLE
            else -> ExtensionBlock.NONE
        }
        // Unknown counters mean "we cannot display the balance", not "the quota is spent".
        // Keep the primary action usable and let the provider return the authoritative result.
        val usable = block == ExtensionBlock.NONE || block == ExtensionBlock.QUOTA_UNAVAILABLE
        return ExtensionActionState(true, usable, block)
    }

    /** The duration comes from the configured rule, so the label can never invent time. */
    fun extensionLabel(extensionSeconds: Long, english: Boolean): String {
        val minutes = (extensionSeconds.coerceAtLeast(0L) + 59L) / 60L
        return when {
            minutes <= 0L -> if (english) "Extend use" else "延时使用"
            english -> "Extend $minutes min"
            else -> "延时 $minutes 分钟"
        }
    }

    /**
     * Returns the helper line for the extension action, or `null` when the host must hide it.
     *
     * A balance is only printed when both counters are known: substituting `0` made an unreadable
     * counter look like an exhausted quota (BUG-4 on the device report). `null` therefore means
     * "no line", never "zero left"; callers already hide the view when this returns `null`.
     */
    fun extensionDetail(
        state: ExtensionActionState,
        remainingToday: Int?,
        remainingSession: Int?,
        english: Boolean,
    ): String? = when (state.block) {
        ExtensionBlock.NONE -> if (remainingToday == null || remainingSession == null) {
            null
        } else if (english) {
            "$remainingToday extension(s) left today · $remainingSession left this session"
        } else {
            "今日延时剩余 $remainingToday 次 / 本轮延时剩余 $remainingSession 次"
        }
        ExtensionBlock.DISABLED -> null
        ExtensionBlock.SCHEDULE -> if (english) {
            "Extensions are unavailable during blocked hours"
        } else {
            "禁止时段不可延时"
        }
        ExtensionBlock.COOLDOWN -> if (english) {
            "Available after the cooling-off period"
        } else {
            "完成冷却后才可延时"
        }
        ExtensionBlock.DAILY_TIME -> if (english) "Today's time allowance is used up" else "今日使用时长已用完"
        ExtensionBlock.QUOTA_UNAVAILABLE -> if (english) {
            "Remaining count unavailable; you can still try to extend"
        } else {
            "剩余次数暂不可读，仍可尝试延时"
        }
        ExtensionBlock.DAILY_QUOTA -> if (english) {
            "Today's extensions are used up"
        } else {
            "今日延时次数已用完"
        }
        ExtensionBlock.SESSION_QUOTA -> if (english) {
            "This session's extensions are used up"
        } else {
            "本轮延时次数已用完"
        }
    }
}

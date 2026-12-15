package com.liuml.apptimelimiter.core

import java.time.format.DateTimeFormatter
import java.util.Locale

/** Presentation decisions shared by the embedded and standalone restriction panels. */
object RestrictionPagePresentationPolicy {
    data class Copy(val title: String, val message: String, val details: String?)

    fun cooldownCountdown(remainingMillis: Long, english: Boolean): String? {
        if (remainingMillis <= 0L) return null
        val seconds = 1L + (remainingMillis - 1L) / 1_000L
        val countdown = String.format(Locale.ROOT, "%02d:%02d", seconds / 60L, seconds % 60L)
        return if (english) "Cooldown remaining $countdown" else "冷却剩余 $countdown"
    }

    fun copy(
        snapshot: RuleDecisionSnapshot?,
        forecast: AvailabilityForecast?,
        fallbackTitle: String,
        fallbackMessage: String,
        english: Boolean,
    ): Copy {
        val reason = snapshot?.primaryReason ?: return Copy(fallbackTitle, fallbackMessage, null)
        val availability = forecast?.let { value ->
            val format = if (english) DateTimeFormatter.ofPattern("MMM d, E HH:mm:ss", Locale.ENGLISH)
                else DateTimeFormatter.ofPattern("M月d日 E HH:mm:ss", Locale.CHINA)
            val instant = value.availableAt.format(format)
            when (value.reason) {
                AvailabilityReason.COOLDOWN -> if (english) "Cooling down, usable after $instant" else "冷却中，$instant 后可用"
                AvailabilityReason.DAILY_RESET -> if (english) "Resets at $instant" else "$instant 重置"
                AvailabilityReason.SESSION_RESET -> if (english) "A new round can start after $instant" else "$instant 后可开始新一轮"
                AvailabilityReason.SCHEDULE -> if (english) "Usable window starts at $instant" else "$instant 进入可用时段"
            }
        }
        val message = when {
            availability != null -> if (english) "$availability. All limits will be checked again."
                else "$availability。届时仍会重新检查全部限制。"
            reason == RestrictionReason.SCHEDULE || reason == RestrictionReason.COOLDOWN ||
                reason == RestrictionReason.APP_DAILY || reason == RestrictionReason.GROUP_DAILY ->
                if (english) "Availability is not yet known. All restrictions must clear before continuing."
                else "暂时无法确定可用时间，全部限制解除后才可使用。"
            else -> fallbackMessage
        }
        val cooldown = cooldownCountdown(snapshot.cooldownRemainingMillis, english)
        return Copy(
            RestrictionReasonText.label(reason, english),
            listOfNotNull(cooldown, message.takeIf(String::isNotBlank)).joinToString("\n"),
            RestrictionReasonText.details(snapshot, english),
        )
    }

    fun backgroundMediaHint(english: Boolean): String =
        if (english) "Background media may continue · Home and Recents remain available"
        else "后台媒体可能继续播放 · 可使用主页或最近任务离开"

    fun showTemporaryAccess(allowPin: Boolean, allowExtension: Boolean): Boolean = allowPin || allowExtension

    fun mayClaimPage(
        activeIncidentId: String?,
        activeExpiresAtMillis: Long,
        requestedIncidentId: String,
        nowMillis: Long,
    ): Boolean = requestedIncidentId.isNotBlank() && (
        activeIncidentId.isNullOrBlank() ||
            activeExpiresAtMillis <= nowMillis ||
            activeIncidentId == requestedIncidentId
        )
}

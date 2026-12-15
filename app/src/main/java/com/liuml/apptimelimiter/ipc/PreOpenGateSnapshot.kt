package com.liuml.apptimelimiter.ipc

import android.os.Bundle
import com.liuml.apptimelimiter.core.ControlUsageSnapshot
import com.liuml.apptimelimiter.core.UsageEmphasis
import com.liuml.apptimelimiter.core.UsageLine
import com.liuml.apptimelimiter.core.UsageRowWirePolicy

/** Display-only values. A missing measurement is never rendered as zero use or unlimited quota. */
data class PreOpenGateSnapshot(
    val appLabel: String,
    val packageName: String,
    val groupName: String?,
    val usedMillis: Long?,
    val remainingMillis: Long?,
    val dailyLaunchUsed: Int?,
    val dailyLaunchLimit: Int?,
    val dailySuccessCount: Long?,
    val waitSeconds: Long?,
    /** Resource-keyed rows straight from the provider; the UI owns wording and colours. */
    val usageRows: List<UsageLine> = emptyList(),
    /**
     * Finished sentences for the same rows. Always preferred inside a target process: the
     * manager's string ids do not exist in the target APK's resources.
     */
    val usageTexts: List<UsageRowWirePolicy.TextRow> = emptyList(),
) {
    @Deprecated(
        message = "Rendering belongs to the UI: pass [usageRows] to SessionPlanPanelCopy instead.",
    )
    fun usageLines(english: Boolean): List<String> {
        val unknown = if (english) "Unavailable" else "暂不可用"
        return ControlUsageSnapshot(groupName, usedMillis, remainingMillis, dailyLaunchUsed, dailyLaunchLimit)
            .lines(english) + listOf(
            if (english) "Successful entries today: ${dailySuccessCount ?: unknown}"
                else "今日成功进入：${dailySuccessCount ?: unknown}",
            if (english) "Wait: ${waitSeconds?.let { "${it}s" } ?: unknown}"
                else "本次等待：${waitSeconds?.let { "${it}秒" } ?: unknown}",
        )
    }

    companion object {
        fun fromBundle(bundle: Bundle): PreOpenGateSnapshot {
            fun knownLong(key: String) = if (bundle.containsKey(key)) bundle.getLong(key, -1L).takeIf { it >= 0L } else null
            fun knownInt(key: String) = if (bundle.containsKey(key)) bundle.getInt(key, -1).takeIf { it >= 0 } else null
            val pkg = bundle.getString("package").orEmpty()
            return PreOpenGateSnapshot(
                appLabel = bundle.getString(RuleContract.KEY_GATE_APP_LABEL)?.takeIf(String::isNotBlank) ?: pkg,
                packageName = pkg,
                groupName = bundle.getString(RuleContract.KEY_GROUP_NAME)?.takeIf(String::isNotBlank),
                usedMillis = knownLong(RuleContract.KEY_GATE_USED_MILLIS),
                remainingMillis = knownLong(RuleContract.KEY_GATE_REMAINING_MILLIS),
                dailyLaunchUsed = knownInt(RuleContract.KEY_DAILY_LAUNCH_USED),
                dailyLaunchLimit = knownInt(RuleContract.KEY_DAILY_LAUNCH_LIMIT)?.takeIf { it > 0 },
                dailySuccessCount = knownLong(RuleContract.KEY_GATE_DAILY_SUCCESS_COUNT),
                waitSeconds = knownLong(RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS),
                usageRows = readUsageRows(bundle),
                usageTexts = readUsageTexts(bundle),
            )
        }

        private fun readUsageTexts(bundle: Bundle): List<UsageRowWirePolicy.TextRow> {
            val texts = bundle.getStringArrayList(RuleContract.KEY_GATE_USAGE_TEXTS)
                ?: return emptyList()
            return UsageRowWirePolicy.decodeText(
                texts = texts,
                emphasis = bundle.getIntArray(RuleContract.KEY_GATE_USAGE_TEXT_EMPHASIS),
                depleted = bundle.getBooleanArray(RuleContract.KEY_GATE_USAGE_TEXT_DEPLETED),
                missing = bundle.getBooleanArray(RuleContract.KEY_GATE_USAGE_TEXT_MISSING),
            )
        }

        /**
         * Structured rows as parallel arrays, with the legacy `ArrayList<Bundle>` encoding as the
         * fallback for a provider that predates them. Anything inconsistent (missing arrays, count
         * mismatch, argument total mismatch) yields an empty list: a shifted row would attach the
         * wrong number to the wrong sentence, which is worse than showing nothing.
         */
        private fun readUsageRows(bundle: Bundle): List<UsageLine> {
            val labelKeys = bundle.getStringArrayList(RuleContract.KEY_GATE_USAGE_LABEL_KEYS)
                ?: return legacyUsageRows(bundle)
            return UsageRowWirePolicy.decode(
                labelKeys = labelKeys,
                args = bundle.getStringArrayList(RuleContract.KEY_GATE_USAGE_ARGS).orEmpty(),
                argCounts = bundle.getIntArray(RuleContract.KEY_GATE_USAGE_ARG_COUNTS),
                emphasis = bundle.getIntArray(RuleContract.KEY_GATE_USAGE_EMPHASIS),
                depleted = bundle.getBooleanArray(RuleContract.KEY_GATE_USAGE_DEPLETED),
            )
        }

        /** Rows written by a manager build from before the parallel-array contract. */
        @Suppress("DEPRECATION")
        private fun legacyUsageRows(bundle: Bundle): List<UsageLine> {
            return bundle.getParcelableArrayList<Bundle>(RuleContract.KEY_GATE_USAGE_LINES)
                .orEmpty()
                .mapNotNull { entry -> entry.toUsageLine() }
        }

        private fun Bundle.toUsageLine(): UsageLine? {
            val labelKey = getString(RuleContract.KEY_USAGE_LINE_KEY)?.takeIf(String::isNotBlank)
                ?: return null
            val emphasis = getString(RuleContract.KEY_USAGE_LINE_EMPHASIS)
                ?.let { name -> UsageEmphasis.entries.firstOrNull { it.name == name } }
                ?: UsageEmphasis.NORMAL
            return UsageLine(
                labelKey = labelKey,
                args = getStringArrayList(RuleContract.KEY_USAGE_LINE_ARGS).orEmpty(),
                emphasis = emphasis,
                depleted = getBoolean(RuleContract.KEY_USAGE_LINE_DEPLETED),
            )
        }
    }
}

package com.liuml.apptimelimiter.backup

import org.json.JSONArray
import org.json.JSONTokener
import java.util.Locale

/** Presentation only: never use formatted values for comparison or persistence. */
class BackupPreviewText(private val english: Boolean) {
    fun text(chinese: String, english: String) = if (this.english) english else chinese
    fun error(reason: String): String = if (PortableBackupDiffPolicy.isStalePreview(reason)) {
        text("当前配置已变化，已拒绝导入。请重新预览后确认。", "The current configuration changed. Import was rejected. Refresh the preview and confirm again.")
    } else when (reason) {
        "backup_too_large" -> text("备份超过 2 MiB，未写入配置。请减少配置后重试。", "Backup exceeds 2 MiB. No configuration was written.")
        "invalid_rule_schedule", "invalid_group_schedule" -> text("每项最多支持 32 个有效时段，已拒绝导入。", "At most 32 valid windows per entry are supported. Import was rejected.")
        "recovery_required", "backup_recovery_conflict" -> text("上次操作尚未恢复，恢复快照已保留。请先处理恢复问题，勿重复导入。", "Recovery is required. The original snapshot was retained; resolve recovery before importing again.")
        "backup_configuration_verify_failed" -> text("导入后的配置校验失败，已恢复原配置。", "Imported configuration did not verify. The original configuration was restored.")
        "webdav_conflict" -> text("云端备份已变化，未覆盖。请先下载并预览差异。", "Remote backup changed and was not overwritten. Download it and review the differences.")
        "webdav_strong_etag_required" -> text("服务器未提供可安全写入的强 ETag，已拒绝覆盖。", "The server did not provide a strong ETag. Overwriting was refused.")
        else -> reason
    }
    fun change(value: BackupChange) = when (value) {
        BackupChange.ADDED -> text("新增", "Added")
        BackupChange.MODIFIED -> text("修改", "Modified")
        BackupChange.DELETED -> text("删除", "Deleted")
        BackupChange.UNCHANGED -> text("未变化", "Unchanged")
    }

    fun label(field: String): String = labels[field]?.let { text(it.first, it.second) }
        ?: text("其他配置（见高级详情）", "Other configuration (see advanced details)")

    fun value(field: String, raw: String?): String {
        if (raw == null) return text("不存在", "Not present")
        return runCatching {
            val parsed = JSONTokener(raw).nextValue()
            when {
                field == "dailyReductionPlan" && parsed is String -> {
                    val p = com.liuml.apptimelimiter.core.DailyReductionPolicy.decode(parsed)
                    if (p == null) text("无递减计划", "No reduction plan") else {
                        val v = com.liuml.apptimelimiter.core.DailyReductionPolicy.view(p)
                        val pauses = p.pauses.joinToString(" / ") { when (it) {
                            com.liuml.apptimelimiter.core.ReductionPause.MANUAL -> text("手动暂停", "Manual pause")
                            com.liuml.apptimelimiter.core.ReductionPause.DAILY_DISABLED -> text("每日限制已关闭", "Daily limit disabled")
                            com.liuml.apptimelimiter.core.ReductionPause.GROUP -> text("由分组管控", "Group control")
                        } }.ifEmpty { text("无", "None") }
                        text("${duration(p.startSeconds)} → ${duration(p.targetSeconds)}；每${p.intervalDays}天减少${duration(p.stepSeconds)}\n导入当天基础额度：${duration(v.limitSeconds)}；暂停原因：$pauses",
                            "${duration(p.startSeconds)} → ${duration(p.targetSeconds)}; reduce ${duration(p.stepSeconds)} every ${p.intervalDays} days\nImport-day base allowance: ${duration(v.limitSeconds)}; pauses: $pauses")
                    }
                }
                parsed is Boolean -> if (parsed) text("开启", "On") else text("关闭", "Off")
                field.endsWith("Seconds") && parsed is Number -> duration(parsed.toLong())
                field == "scheduleWindows" -> {
                    val windows = parsed as JSONArray
                    if (windows.length() == 0) text("无时段", "No time windows") else
                        (0 until windows.length()).joinToString("\n") { i ->
                            val window = windows.getJSONObject(i)
                            val days = window.getJSONArray("days")
                            val weekdays = if (english) listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
                                else listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
                            val start = window.getInt("startMinute")
                            val end = window.getInt("endMinute")
                            (0 until days.length()).joinToString(text("、", ", ")) { weekdays[days.getInt(it) - 1] } +
                                " ${clock(start)}–${clock(end)}" +
                                if (end < start) text("（次日）", " (next day)") else ""
                        }
                }
                parsed is JSONArray -> if (parsed.length() == 0) text("无", "None") else
                    (0 until parsed.length()).joinToString("\n") { "• ${parsed.getString(it)}" }
                field in setOf("extensionDailyLimit", "extensionSessionLimit", "extensionFreeDailyLimit") ->
                    text("$parsed 次", "$parsed times")
                field == "pomodoroLongBreakInterval" && parsed is Number -> text("每 $parsed 轮", "Every $parsed rounds")
                field.startsWith("pomodoro") && parsed is Number -> text("$parsed 分钟", "$parsed min")
                parsed is String -> enumLabel(field, parsed)
                parsed is Number -> parsed.toString()
                else -> text("见高级详情", "See advanced details")
            }
        }.getOrElse { text("无法显示，请查看高级详情", "Unable to display; see advanced details") }
    }

    private fun duration(seconds: Long): String {
        val parts = mutableListOf<String>()
        val hours = seconds / 3600
        val minutes = seconds % 3600 / 60
        val rest = seconds % 60
        if (hours != 0L) parts += text("${hours}小时", "$hours h")
        if (minutes != 0L) parts += text("${minutes}分钟", "$minutes min")
        if (rest != 0L || parts.isEmpty()) parts += text("${rest}秒", "$rest s")
        return parts.joinToString(" ")
    }

    private fun clock(minutes: Int) = String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)
    private fun enumLabel(field: String, value: String): String = when (field to value) {
        "scheduleMode" to "ALLOW_ONLY" -> text("仅在这些时段允许使用", "Allow only during these windows")
        "scheduleMode" to "BLOCK_DURING" -> text("在这些时段禁止使用", "Block during these windows")
        "languageMode" to "SYSTEM", "themeMode" to "SYSTEM" -> text("跟随系统", "Follow system")
        "languageMode" to "SIMPLIFIED_CHINESE" -> text("简体中文", "Simplified Chinese")
        "languageMode" to "ENGLISH" -> text("英语", "English")
        "themeMode" to "LIGHT" -> text("浅色", "Light")
        "themeMode" to "DARK" -> text("深色", "Dark")
        "themeColor" to "GREEN" -> text("绿色", "Green")
        "themeColor" to "BLUE" -> text("蓝色", "Blue")
        "themeColor" to "PURPLE" -> text("紫色", "Purple")
        else -> value
    }

    private companion object {
        val labels = mapOf(
            "packageName" to ("应用包名" to "App package"), "id" to ("分组标识" to "Group ID"),
            "name" to ("分组名称" to "Group name"), "packageNames" to ("分组成员" to "Group members"),
            "enabled" to ("启用规则" to "Rule enabled"),
            "sessionPlanningEnabled" to ("本次使用计划" to "Session planning"),
            "preOpenWaitEnabled" to ("打开前等待" to "Pre-open wait"),
            "preOpenWaitSeconds" to ("基础等待秒数" to "Base wait seconds"),
            "preOpenWaitEscalationEnabled" to ("递增等待" to "Escalating wait"),
            "preOpenWaitStepSeconds" to ("每次增加等待" to "Wait increment"),
            "preOpenWaitMaxSeconds" to ("最大等待秒数" to "Maximum wait seconds"),
            "preOpenSkipAllowed" to ("允许跳过本次计划" to "Allow skipping this plan"),
            "preOpenSkipAllowed" to ("允许跳过本次计划" to "Allow skipping this plan"),
            "dailyEnabled" to ("每日限额" to "Daily limit enabled"),
            "dailyLimitSeconds" to ("每日可用时长" to "Daily allowance"),
            "dailyReductionPlan" to ("每日额度递减计划" to "Daily reduction plan"),
            "effectiveDailyLimitSeconds" to ("导入当天基础额度" to "Import-day base allowance"),
            "allowOrdinaryExtension" to ("此应用允许延时" to "Allow extensions for this app"),
            "perLaunchEnabled" to ("单次打开限额" to "Per-launch limit enabled"),
            "perLaunchLimitSeconds" to ("单次可用时长" to "Per-launch allowance"),
            "scheduleEnabled" to ("时段限制" to "Schedule enabled"),
            "scheduleMode" to ("时段规则" to "Schedule mode"), "scheduleWindows" to ("时段" to "Time windows"),
            "cooldownEnabled" to ("退出后冷却" to "Cooldown enabled"),
            "cooldownSeconds" to ("冷却时长" to "Cooldown duration"),
            "exitWarningEnabled" to ("退出提醒" to "Exit warning"),
            "sessionReplanEnabled" to ("允许重计划" to "Allow replanning"),
            "fullScreenExitWarningEnabled" to ("全屏退出提醒" to "Full-screen exit warning"),
            "exitWarningVibrationEnabled" to ("退出提醒振动" to "Exit warning vibration"),
            "usageMilestoneReminderEnabled" to ("使用时长提醒" to "Usage milestone reminder"),
            "openUsageTipEnabled" to ("打开时使用提示" to "App-open usage tip"),
            "languageMode" to ("语言" to "Language"), "themeMode" to ("显示模式" to "Appearance"),
            "themeColor" to ("主题颜色" to "Theme color"), "timeQuotesEnabled" to ("时间短句" to "Time quotes"),
            "builtInTimeQuotesEnabled" to ("内置短句" to "Built-in quotes"),
            "customTimeQuotes" to ("自定义短句" to "Custom quotes"),
            "automaticUpdateCheckEnabled" to ("自动检查更新" to "Automatic update checks"),
            "extensionEnabled" to ("延时退出" to "Extensions enabled"),
            "extensionSeconds" to ("单次最长延时" to "Maximum extension"),
            "extensionDailyLimit" to ("每日共享延时次数" to "Shared daily extension count"),
            "extensionSessionLimit" to ("单次会话延时次数" to "Session extension limit"),
            "extensionFreeDailyLimit" to ("每日免费延时次数" to "Daily free extension limit"),
            "diagnosticsEnabled" to ("诊断记录" to "Diagnostics"),
            "usageStatsEnabled" to ("使用统计" to "Usage statistics"),
            "pomodoroFocusMinutes" to ("番茄钟专注时长" to "Pomodoro focus duration"),
            "pomodoroShortBreakMinutes" to ("番茄钟短休时长" to "Pomodoro short break"),
            "pomodoroLongBreakMinutes" to ("番茄钟长休时长" to "Pomodoro long break"),
            "pomodoroLongBreakInterval" to ("番茄钟长休间隔" to "Pomodoro long-break interval"),
            "pomodoroExcludedPackages" to ("专注模式组排除应用" to "Pomodoro group exclusions"),
        )
    }
}

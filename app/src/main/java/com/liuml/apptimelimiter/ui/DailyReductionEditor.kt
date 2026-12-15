package com.liuml.apptimelimiter.ui

import com.liuml.apptimelimiter.localization.UiLanguage
import android.app.DatePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.liuml.apptimelimiter.core.*
import com.liuml.apptimelimiter.data.AppRule
import java.time.LocalDate

/** Refresh while open and after returning from system date/time settings. */
@Composable
fun rememberReductionEditorDate(): LocalDate {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var today by remember { mutableStateOf(LocalDate.now()) }
    DisposableEffect(context, owner) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { today = LocalDate.now() }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) today = LocalDate.now()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); context.unregisterReceiver(receiver) }
    }
    return today
}

/** Unsaved drafts never write to the repository. */
@Composable
fun DailyReductionEditor(initial: AppRule, dailyEnabled: Boolean, onDailyEnabled: (Boolean) -> Unit,
                         fixedMinutes: String, onFixedMinutes: (String) -> Unit,
                         usedMillis: Long?, onDraft: (DailyReductionPlan?, Boolean) -> Unit,
                         planEnabled: Boolean = initial.dailyReductionPlan != null,
                         today: LocalDate = LocalDate.now()) {
    val context = LocalContext.current
    val english = UiLanguage.isEnglish(context)
    fun t(zh: String, en: String) = if (english) en else zh
    var latestEditorDay by rememberSaveable(initial.packageName) {
        mutableLongStateOf(maxOf(today.toEpochDay(), initial.dailyReductionPlan?.checkpointDay ?: today.toEpochDay()))
    }
    LaunchedEffect(today) { latestEditorDay = maxOf(latestEditorDay, today.toEpochDay()) }
    val clockError = if (today.toEpochDay() < latestEditorDay)
        t("设备日期已回拨，请校正日期后保存；当前草稿已保留。", "The device date moved backwards. Correct it before saving; your draft is kept.") else null
    var editing by rememberSaveable(initial.packageName) { mutableStateOf(initial.dailyReductionPlan == null) }
    var savedValue by rememberSaveable(initial.packageName) { mutableStateOf(DailyReductionPolicy.encode(initial.dailyReductionPlan)) }
    val saved = remember(savedValue) { DailyReductionPolicy.decode(savedValue) }
    var hasDraft by rememberSaveable(initial.packageName) { mutableStateOf(initial.dailyReductionPlan != null) }
    var id by rememberSaveable(initial.packageName) { mutableStateOf(java.util.UUID.randomUUID().toString()) }
    var start by rememberSaveable(initial.packageName) { mutableStateOf((initial.effectiveDailyLimitSeconds / 60).toString()) }
    var target by rememberSaveable(initial.packageName) { mutableStateOf(if (initial.effectiveDailyLimitSeconds > 1800) "30" else "") }
    var step by rememberSaveable(initial.packageName) { mutableStateOf("5") }
    var interval by rememberSaveable(initial.packageName) { mutableStateOf("1") }
    var date by rememberSaveable(initial.packageName) { mutableStateOf(today.plusDays(1).toString()) }
    var notify by rememberSaveable(initial.packageName) { mutableStateOf(saved?.notifyChanges ?: true) }
    fun numberError(value: String, minimum: Long, maximum: Long): String? = when {
        value.isBlank() -> t("请填写数值", "Enter a value")
        value.any { it !in '0'..'9' } || value.toLongOrNull() == null -> t("请输入整数", "Enter a whole number")
        value.toLong() !in minimum..maximum -> t("请输入 $minimum–$maximum 范围内的数值", "Enter a value from $minimum to $maximum")
        else -> null
    }
    val startError = numberError(start, 1, 1440)
    val targetError = numberError(target, 1, 1440) ?: if (startError == null && target.toLong() >= start.toLong())
        t("目标额度必须低于起始额度（$start 分钟）", "Target must be below the starting allowance ($start min)") else null
    val stepError = numberError(step, 1, 1440)
    val intervalError = numberError(interval, 1, 365)
    val parsedDate = runCatching { LocalDate.parse(date) }.getOrNull()
    val dateError = when {
        parsedDate == null -> t("请选择有效的开始日期", "Choose a valid start date")
        parsedDate.isBefore(today) -> t("开始日期不能早于今天（$today）", "Start date cannot be before today ($today)")
        parsedDate.toEpochDay() > 365_000 -> t("开始日期超出支持范围", "Start date is outside the supported range")
        else -> null
    }
    val fallback = saved?.let { DailyReductionPolicy.view(it, today).limitSeconds }
        ?: ((fixedMinutes.toLongOrNull() ?: 30).coerceIn(1, 1440) * 60)
    val fieldsValid = listOf(startError, targetError, stepError, intervalError, dateError, clockError).all { it == null }
    val draft = if (!planEnabled) null else if (!editing) saved?.copy(notifyChanges = notify) else if (!fieldsValid) null else runCatching {
        DailyReductionPolicy.create(start.toLong() * 60, target.toLong() * 60, step.toLong() * 60,
            interval.toInt(), LocalDate.parse(date), fallback, today).copy(id = id, notifyChanges = notify)
    }.getOrNull()
    val valid = !planEnabled || draft != null
    // A non-state holder prevents the publication itself from invalidating composition.
    val lastPublished = remember(initial.packageName) { arrayOfNulls<Pair<String, Boolean>>(1) }
    val publication = DailyReductionPolicy.encode(draft) to valid
    SideEffect {
        if (lastPublished[0] != publication) {
            lastPublished[0] = publication
            onDraft(draft, valid)
        }
    }
    // The page owns the fixed/plan choice, so switching on here only prepares a draft.
    LaunchedEffect(planEnabled) {
        if (planEnabled && !hasDraft) {
            start = fixedMinutes
            target = if ((fixedMinutes.toLongOrNull() ?: 0) > 30) "30" else ""
            hasDraft = true
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (planEnabled && !dailyEnabled) {
            Text(t("每日限制已关，递减暂停，草稿保留。", "Daily limits are off; the plan pauses. Draft kept."))
            TextButton(onClick = { onDailyEnabled(true) }) { Text(t("开启每日限制", "Enable daily limits")) }
        }
        if (planEnabled && editing) {
            clockError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            ReductionNumberField(start, { start = it }, t("开始时的每日时长（分钟）", "Starting allowance (minutes)"), startError, t("1–1440 分钟", "1–1440 minutes"))
            ReductionNumberField(target, { target = it }, t("降到的每日时长（分钟）", "Target allowance (minutes)"), targetError, t("1–1440 分钟，且低于起始额度", "1–1440 minutes, below the start"))
            ReductionNumberField(step, { step = it }, t("每次减少（分钟）", "Reduction per step (minutes)"), stepError, t("1–1440 分钟", "1–1440 minutes"))
            ReductionNumberField(interval, { interval = it }, t("隔几天减少一次", "Interval (days)"), intervalError, t("1–365 天", "1–365 days"))
            OutlinedTextField(date, {}, readOnly = true, label = { Text(t("开始日期", "Start date")) },
                isError = dateError != null, supportingText = { Text(dateError ?: t("今天或之后", "Today or later")) },
                trailingIcon = { TextButton(onClick = {
                    val selected = (parsedDate ?: today).coerceAtLeast(today).coerceAtMost(LocalDate.ofEpochDay(365_000))
                    DatePickerDialog(context, { _, year, month, day -> date = LocalDate.of(year, month + 1, day).toString() },
                        selected.year, selected.monthValue - 1, selected.dayOfMonth).apply {
                        datePicker.minDate = today.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                        datePicker.maxDate = LocalDate.ofEpochDay(365_000).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }.show()
                }) { Text(t("选择", "Choose")) } }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row { TextButton({ date = today.toString() }) { Text(t("今天", "Today")) }
                TextButton({ date = today.plusDays(1).toString() }) { Text(t("明天", "Tomorrow")) } }
            if (!valid) Text(t("请修正上方标记的字段后再保存；当前输入会保留。", "Correct the marked fields before saving. Your input is kept."), color = MaterialTheme.colorScheme.error)
        }
        if (planEnabled && draft != null) {
            val effective = DailyReductionPolicy.pause(draft, draft.pauses.toMutableSet().apply {
                if (!dailyEnabled) add(ReductionPause.DAILY_DISABLED) else remove(ReductionPause.DAILY_DISABLED)
            }, today)
            val v = DailyReductionPolicy.view(effective)
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t("递减计划：", "Reduction plan: ") + when (v.stage) {
                        ReductionStage.NOT_STARTED -> t("还没开始", "Not started")
                        ReductionStage.RUNNING -> t("正在减少", "Running")
                        ReductionStage.PAUSED -> t("已暂停", "Paused")
                        ReductionStage.MAINTENANCE -> t("已降到目标", "Maintaining target")
                    })
                    if (v.plan.pauses.isNotEmpty()) Text(v.plan.pauses.joinToString(" / ") { when(it) {
                        ReductionPause.MANUAL -> t("手动暂停", "Manually paused")
                        ReductionPause.DAILY_DISABLED -> t("每日限制已关闭", "Daily limit disabled")
                        ReductionPause.GROUP -> t("由分组管控", "Controlled by group")
                    } })
                    Text(t("今天可用：${v.limitSeconds / 60} 分钟", "Today's base allowance: ${v.limitSeconds / 60} min"))
                    if (usedMillis != null) Text(t("今天已用 ${usedMillis / 60000} 分钟，还剩 ${(v.limitSeconds * 1000 - usedMillis).coerceAtLeast(0) / 60000} 分钟", "Used today: ${usedMillis / 60000} min; base remaining: ${(v.limitSeconds * 1000 - usedMillis).coerceAtLeast(0) / 60000} min"))
                    if (v.stage == ReductionStage.NOT_STARTED) Text(t("还没开始时，按 ${draft.fallbackSeconds / 60} 分钟算", "Before starting, the fixed ${draft.fallbackSeconds / 60} min allowance applies"))
                    Text(t("从 ${draft.startSeconds / 60} 分钟慢慢降到 ${draft.targetSeconds / 60} 分钟，每 ${draft.intervalDays} 天少 ${draft.stepSeconds / 60} 分钟", "Reduce ${draft.startSeconds / 60} to ${draft.targetSeconds / 60} min, by ${draft.stepSeconds / 60} min every ${draft.intervalDays} days"))
                    val targetSteps = (draft.startSeconds - draft.targetSeconds + draft.stepSeconds - 1) / draft.stepSeconds
                    Text(t("第 ${targetSteps * draft.intervalDays + 1} 天降到目标", "Target reached on day ${targetSteps * draft.intervalDays + 1} from the start date"))
                    if (v.stage == ReductionStage.PAUSED && v.limitSeconds > draft.targetSeconds) {
                        val cut = draft.elapsedDays.coerceAtLeast(0) / draft.intervalDays
                        val days = (cut + 1) * draft.intervalDays - draft.elapsedDays
                        Text(t("恢复后还要等 $days 天才再减", "Next reduction $days calendar days after resuming"))
                    }
                    v.nextDay?.let { Text(t("${if (draft.intervalDays == 1 && it == today.plusDays(1)) "明天" else "下次再减"}：$it，${v.nextSeconds!! / 60} 分钟", "Next reduction: $it, ${v.nextSeconds!! / 60} min")) }
                    Text(t("预计目标日期：${v.targetDay ?: "暂停后重新计算"}", "Target date: ${v.targetDay ?: "recalculated when resumed"}"))
                    Text(t("没保存的改动不会生效；延时也不会改变每天额度。", "Unsaved changes do not affect enforcement. Extensions do not change the base allowance."))
                }
            }
            if (!editing) Row {
                TextButton({ start = (v.limitSeconds / 60).toString(); target = (draft.targetSeconds / 60).toString()
                    step = (draft.stepSeconds / 60).toString(); interval = draft.intervalDays.toString()
                    date = today.plusDays(1).toString(); id = java.util.UUID.randomUUID().toString(); editing = true }) { Text(t("调整计划", "Adjust plan")) }
                TextButton({ savedValue = DailyReductionPolicy.encode(DailyReductionPolicy.pause(draft,
                    draft.pauses.toMutableSet().apply { if (!remove(ReductionPause.MANUAL)) add(ReductionPause.MANUAL) }, today)) }) {
                    Text(if (ReductionPause.MANUAL in draft.pauses) t("恢复递减", "Resume") else t("暂停递减", "Pause"))
                }
            }
            ReductionToggle(t("额度变化提醒", "Allowance change reminder"), notify) { notify = it }
        }
    }
}

@Composable
private fun ReductionNumberField(value: String, onChange: (String) -> Unit, label: String, error: String?, range: String) {
    OutlinedTextField(value, onChange, label = { Text(label) }, isError = error != null,
        supportingText = { Text(error ?: range) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
fun ReductionToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, modifier = Modifier.weight(1f).padding(top = 12.dp))
        Switch(checked, onChange)
    }
}

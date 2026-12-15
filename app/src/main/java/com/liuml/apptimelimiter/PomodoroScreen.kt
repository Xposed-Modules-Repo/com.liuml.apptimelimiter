package com.liuml.apptimelimiter

import com.liuml.apptimelimiter.localization.UiLanguage
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.liuml.apptimelimiter.core.PomodoroConfig
import com.liuml.apptimelimiter.core.PomodoroPhase
import com.liuml.apptimelimiter.core.PomodoroState
import com.liuml.apptimelimiter.data.InstalledApp
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.localization.AppLocaleController
import com.liuml.apptimelimiter.localization.SupportedLanguage
import com.liuml.apptimelimiter.security.PomodoroAlarmScheduler
import com.liuml.apptimelimiter.security.PomodoroRuntimeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Composable
internal fun PomodoroScreen(
    repository: RuleRepository,
    managedApps: List<InstalledApp>,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var runtime by remember(repository) { mutableStateOf<PomodoroRuntimeRepository?>(null) }
    var state by remember(repository) { mutableStateOf(PomodoroState()) }
    var savedConfig by remember(repository) { mutableStateOf<PomodoroConfig?>(null) }
    var english by remember(context) {
        mutableStateOf(UiLanguage.isEnglish(context))
    }
    // Raw input belongs to the screen, so lazy item disposal cannot erase an invalid draft.
    var draft by rememberSaveable(stateSaver = PomodoroDraftSaver) { mutableStateOf(PomodoroDraft()) }
    var draftInitialized by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var confirmEnd by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var reminderPrompt by remember { mutableStateOf<PomodoroReminderPrompt?>(null) }
    var busy by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var statusReadFailed by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<PomodoroFeedback?>(null) }
    var notificationGranted by remember { mutableStateOf(false) }
    var exactGranted by remember { mutableStateOf(false) }
    var nowElapsed by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()
    // Keep a delayed poll from overwriting the result of a start/save/stop operation.
    val operations = remember(repository) { Mutex() }

    fun report(chinese: String, en: String, error: Boolean = false) {
        feedback = PomodoroFeedback(if (english) en else chinese, error)
    }
    fun editDraft(next: PomodoroDraft) {
        if (busy || !ready || state.active) return
        draft = next
        feedback = null
    }
    fun runOperation(action: suspend () -> Unit) {
        if (busy || !ready) return
        busy = true
        scope.launch {
            try {
                operations.withLock { action() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                report("操作失败，草稿已保留，请重试。", "Operation failed; your draft is retained. Please retry.", true)
            } finally {
                busy = false
            }
        }
    }
    fun saveRequested(leaveAfterSave: Boolean = false) {
        if (state.active) return
        val requested = draft.toConfigOrNull() ?: return
        val source = runtime ?: return
        runOperation {
            val current = withContext(Dispatchers.IO) { source.state() }
            state = current
            if (current.active) {
                report("番茄钟已在运行；草稿已保留。", "A session is running; your draft is retained.")
                return@runOperation
            }
            val saved = pomodoroIo {
                repository.saveGlobalSettings(repository.getGlobalSettings().copy(pomodoroConfig = requested))
            }.getOrDefault(false)
            if (saved) {
                savedConfig = requested
                draft = PomodoroDraft.from(requested)
                report("配置已保存", "Settings saved")
                if (leaveAfterSave) onBack()
            } else {
                report("保存失败，草稿已保留，请重试。", "Save failed; your draft is retained. Please retry.", true)
            }
        }
    }
    fun startRequested() {
        if (state.active) return
        val requested = draft.toConfigOrNull() ?: return
        val source = runtime ?: return
        runOperation {
            val current = withContext(Dispatchers.IO) { source.state() }
            state = current
            if (current.active) {
                report("番茄钟已在运行；草稿已保留。", "Already running; your draft is retained.")
                return@runOperation
            }
            val saved = pomodoroIo {
                repository.saveGlobalSettings(repository.getGlobalSettings().copy(pomodoroConfig = requested))
            }.getOrDefault(false)
            if (!saved) {
                report("保存失败，未启动；草稿已保留。", "Save failed; no session started. Your draft is retained.", true)
                return@runOperation
            }
            savedConfig = requested
            draft = PomodoroDraft.from(requested)
            val (result, remindersUpdated) = pomodoroIo { source.startWithReminders(requested) }.getOrElse {
                report("配置已保存，但启动失败，请重试。", "Settings saved, but the session could not start. Please retry.", true)
                return@runOperation
            }
            state = result.state
            nowElapsed = SystemClock.elapsedRealtime()
            when {
                !remindersUpdated -> report("番茄钟正在运行，但提醒更新失败。", "The session is running, but reminders could not be updated.", true)
                result.alreadyRunning -> report("番茄钟已在运行", "Already running")
                else -> report("专注已开始", "Focus started")
            }
        }
    }

    LaunchedEffect(repository, context) {
        while (true) {
            operations.withLock {
                val existingRuntime = runtime
                val hadExactPermission = exactGranted
                val refreshed = pomodoroIo {
                    // Construction can open/migrate SQLite; all repository and permission I/O stays here.
                    val source = existingRuntime ?: PomodoroRuntimeRepository(context)
                    val settings = if (existingRuntime == null) repository.getGlobalSettings() else null
                    PomodoroScreenSnapshot(
                        source, source.state(), settings?.pomodoroConfig,
                        settings?.let { AppLocaleController.resolvedLanguage(context, it.languageMode) == SupportedLanguage.ENGLISH },
                        notificationsGranted(context), PomodoroAlarmScheduler.canScheduleExact(context),
                    )
                }
                refreshed.onSuccess { snapshot ->
                    runtime = snapshot.runtime
                    state = snapshot.state
                    snapshot.english?.let { english = it }
                    snapshot.savedConfig?.let {
                        savedConfig = it
                        if (!draftInitialized) {
                            draft = PomodoroDraft.from(it)
                            draftInitialized = true
                        }
                    }
                    notificationGranted = snapshot.notificationsGranted
                    exactGranted = snapshot.exactGranted
                    nowElapsed = SystemClock.elapsedRealtime()
                    ready = true
                    statusReadFailed = false
                }.onFailure {
                    ready = false
                    statusReadFailed = true
                }
                val latest = refreshed.getOrNull()
                if (latest != null && latest.state.active && latest.exactGranted && !hadExactPermission) {
                    // Returning from reminder settings only rearms this run; it never starts one.
                    val rearmed = pomodoroIo { latest.runtime.rearmReminder(latest.state) }.getOrDefault(false)
                    if (!rearmed) {
                        report("番茄钟正在运行，但提醒更新失败。", "The session is running, but reminders could not be updated.", true)
                    }
                }
            }
            delay(1_000L)
        }
    }

    val dirty = savedConfig?.let { draft != PomodoroDraft.from(it) } == true
    val editable = ready && !busy && !state.active
    val validDraft = draft.toConfigOrNull() != null
    // A persisted run can differ from the saved next-run settings; display its actual configuration.
    val visibleDraft = if (state.active) PomodoroDraft.from(state.config) else draft
    val apps = remember(managedApps) { managedApps.distinctBy(InstalledApp::packageName) }
    val filtered = remember(apps, search) {
        apps.filter { search.isBlank() || it.label.contains(search, true) || it.packageName.contains(search, true) }
    }
    val excludedCount = apps.count { it.packageName in visibleDraft.excludedPackages }
    fun backRequested() {
        if (busy) return
        if (savedConfig?.let { draft != PomodoroDraft.from(it) } == true) confirmLeave = true else onBack()
    }
    BackHandler { backRequested() }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy, onClick = { backRequested() }) { Text(if (english) "Back" else "返回") }
                Text(if (english) "Pomodoro" else "番茄钟", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            }
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(phaseLabel(state.phase, english), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (statusReadFailed) { if (english) "Status unavailable; retrying…" else "状态暂不可用，正在重试…" }
                                else if (!ready) { if (english) "Loading status…" else "正在读取状态…" }
                                else if (state.active) formatClock((state.phaseEndElapsed - nowElapsed).coerceAtLeast(0L))
                                else if (english) "Ready to focus" else "准备专注",
                                style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary,
                            )
                            Text(if (english) "Focus rounds completed: ${state.completedFocusRounds}" else "已完成专注 ${state.completedFocusRounds} 轮", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (ready && (!notificationGranted || !exactGranted)) {
                                Text(if (english) "Some reminder permissions are off. Timing and app blocking will continue." else "到时提醒权限未全部开启。计时和应用拦截仍会运行。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(enabled = !busy, onClick = { reminderPrompt = PomodoroReminderPrompt.SETTINGS }) {
                                    Text(if (english) "Reminder settings" else "设置到时提醒")
                                }
                            }
                            if (state.active) {
                                Button(enabled = !busy && ready, onClick = { confirmEnd = true }) { Text(if (english) "End early" else "提前结束") }
                            } else {
                                Button(enabled = editable && validDraft, onClick = {
                                    if (notificationGranted && exactGranted) startRequested()
                                    else reminderPrompt = PomodoroReminderPrompt.BEFORE_START
                                }) { Text(if (english) "Start focus" else "开始专注") }
                            }
                        }
                    }
                }
                feedback?.let { message ->
                    item { Text(message.text, color = if (message.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
                }
                item {
                    Text(if (english) "Session settings" else "本轮配置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (state.active) { if (english) "This session uses the settings shown below. End it before editing." else "当前会话使用下方配置，结束后可修改。" }
                        else if (english) "Edits are drafts until you save or start a session." else "修改暂存为草稿，保存配置或开始专注后生效。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (dirty) Text(
                        if (state.active) { if (english) "Your unsaved draft is retained for after this session." else "未保存草稿已保留，可在本轮结束后继续编辑。" }
                        else if (english) "Unsaved changes" else "有未保存的更改",
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(25 to 5, 50 to 10).forEach { (focus, rest) ->
                            OutlinedButton(modifier = Modifier.weight(1f), enabled = editable, onClick = {
                                editDraft(draft.withPreset(focus, rest))
                            }) { Text("$focus / $rest") }
                        }
                    }
                    Text(if (english) "Presets change focus and short break only." else "预设仅修改专注与短休。", style = MaterialTheme.typography.bodySmall)
                    ConfigSlider(if (english) "Focus" else "专注", visibleDraft.focus, 1..180, editable, english) { editDraft(draft.copy(focus = it)) }
                    ConfigSlider(if (english) "Short break" else "短休", visibleDraft.shortBreak, 1..60, editable, english) { editDraft(draft.copy(shortBreak = it)) }
                    ConfigSlider(if (english) "Long break" else "长休", visibleDraft.longBreak, 1..120, editable, english) { editDraft(draft.copy(longBreak = it)) }
                    ConfigSlider(if (english) "Long break interval" else "长休间隔", visibleDraft.interval, 2..12, editable, english, rounds = true) { editDraft(draft.copy(interval = it)) }
                    if (!state.active && dirty) {
                        OutlinedButton(enabled = editable && validDraft, onClick = { saveRequested() }) { Text(if (english) "Save settings" else "保存配置") }
                    }
                }
                item {
                    HorizontalDivider()
                    Text(if (english) "Focus group" else "专注模式组", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(if (english) "Temporarily overlays all controlled apps without moving them or changing their rules. Newly controlled apps are included automatically." else "临时叠加到当前所有受管控应用，不会转移普通分组或改写原规则。新加入管控的应用会自动纳入。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(if (english) "Included ${apps.size - excludedCount} / excluded $excludedCount"
                        else "纳入 ${apps.size - excludedCount} 个 / 排除 $excludedCount 个")
                    OutlinedTextField(value = search, onValueChange = { search = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(if (english) "Search apps or package names" else "搜索应用或包名") })
                }
                if (filtered.isEmpty()) item {
                    Text(if (apps.isEmpty()) { if (english) "No controlled apps" else "没有当前受管控的应用" }
                        else if (english) "No matching apps" else "没有匹配的应用")
                }
                items(filtered, key = InstalledApp::packageName) { app ->
                    val excluded = app.packageName in visibleDraft.excludedPackages
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(app.label, fontWeight = FontWeight.Medium)
                            Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(if (english) { if (excluded) "Excluded" else "Included" } else { if (excluded) "已排除" else "纳入专注" }, style = MaterialTheme.typography.labelMedium)
                        Checkbox(checked = !excluded, enabled = editable, onCheckedChange = { included ->
                            if (!included && draft.excludedPackages.size >= PomodoroConfig.MAX_EXCLUSIONS) {
                                report("排除应用数量已达上限 ${PomodoroConfig.MAX_EXCLUSIONS}。", "Exclusion limit reached (${PomodoroConfig.MAX_EXCLUSIONS}).", true)
                            } else editDraft(draft.copy(excludedPackages = if (included) draft.excludedPackages - app.packageName else draft.excludedPackages + app.packageName))
                        })
                    }
                }
            }
        }
    }

    if (confirmEnd) AlertDialog(
        onDismissRequest = { confirmEnd = false },
        title = { Text(if (english) "End this Pomodoro cycle?" else "提前结束番茄钟？") },
        text = { Text(if (english) "This stops the cycle and removes its temporary blocks. Existing app rules remain active." else "确认后立即停止循环，并解除专注模式组的临时限制。应用原有管控规则仍会生效。") },
        confirmButton = {
            TextButton(enabled = ready && !busy, onClick = {
                confirmEnd = false
                val source = runtime ?: return@TextButton
                val generation = state.generation
                runOperation {
                    val (next, updated) = withContext(Dispatchers.IO) { source.stopWithReminders(generation) }
                    if (next == null) {
                        report("阶段已变化，请重试。", "Session changed; please retry.", true)
                    } else {
                        state = next
                        if (updated) report("番茄钟已结束", "Session ended")
                        else report("番茄钟已结束，但提醒清理失败。", "Session ended, but reminders could not be cleared.", true)
                    }
                }
            }) { Text(if (english) "End cycle" else "确认结束") }
        },
        dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text(if (english) "Keep focusing" else "继续专注") } },
    )

    reminderPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { reminderPrompt = null },
            title = { Text(if (english) "Set up reminders" else "设置阶段提醒") },
            text = { Text(if (english) "Notifications announce phase changes; exact alarms improve timing. Focus timing and app blocking continue without these permissions, but reminders may be delayed or unavailable. Granting permission does not start a session." else "通知权限用于阶段切换提醒；精确闹钟用于按时切换阶段。未授权时仍可计时并拦截应用，但提醒可能延迟或不显示。授权本身不会启动番茄钟。") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    reminderPrompt = null
                    runCatching {
                        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } else if (!notificationGranted) {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        } else if (Build.VERSION.SDK_INT >= 31 && !exactGranted) {
                            context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                        }
                    }.onFailure { report("无法打开提醒权限设置，请在系统设置中重试。", "Could not open reminder settings. Please use system settings.", true) }
                }) { Text(if (english) "Allow reminders" else "开启提醒权限") }
            },
            dismissButton = {
                val offersStart = prompt.offersStart(state.active)
                TextButton(enabled = !offersStart || (editable && validDraft), onClick = {
                    reminderPrompt = null
                    if (prompt.offersStart(state.active)) startRequested()
                }) { Text(if (offersStart) { if (english) "Start with limited reminders" else "开始，提醒受限" }
                    else if (english) "Back" else "返回") }
            },
        )
    }

    if (confirmLeave) AlertDialog(
        onDismissRequest = { confirmLeave = false },
        title = { Text(if (english) "Unsaved changes" else "配置尚未保存") },
        text = { Text(if (english) "Save your settings before leaving, or discard this draft." else "可保存配置后返回，或放弃本次草稿。") },
        confirmButton = {
            TextButton(enabled = editable && validDraft, onClick = { confirmLeave = false; saveRequested(leaveAfterSave = true) }) {
                Text(if (english) "Save and leave" else "保存并返回")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmLeave = false }) { Text(if (english) "Keep editing" else "继续编辑") }
                TextButton(enabled = !busy, onClick = { confirmLeave = false; onBack() }) { Text(if (english) "Discard" else "放弃修改") }
            }
        },
    )
}

@Composable
private fun ConfigSlider(
    label: String, input: String, range: IntRange, enabled: Boolean, english: Boolean,
    rounds: Boolean = false, onValue: (String) -> Unit,
) {
    val parsed = pomodoroNumber(input, range)
    val unit = if (rounds) { if (english) "rounds" else "轮" } else if (english) "min" else "分钟"
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        OutlinedTextField(
            value = input, onValueChange = onValue, enabled = enabled, singleLine = true,
            label = { Text("$label ($unit)") }, isError = parsed == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            supportingText = {
                Text(if (parsed == null) { if (english) "Enter a whole number from ${range.first} to ${range.last}." else "请输入 ${range.first}–${range.last} 范围内的整数。" }
                    else "${range.first}–${range.last} $unit")
            }, modifier = Modifier.fillMaxWidth(),
        )
        Slider(
            value = (parsed ?: range.first).toFloat(),
            onValueChange = { onValue(it.toInt().coerceIn(range).toString()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first - 1).coerceAtLeast(0), enabled = enabled,
        )
    }
}

private data class PomodoroFeedback(val text: String, val error: Boolean)
private data class PomodoroScreenSnapshot(
    val runtime: PomodoroRuntimeRepository, val state: PomodoroState,
    val savedConfig: PomodoroConfig?, val english: Boolean?,
    val notificationsGranted: Boolean, val exactGranted: Boolean,
)

private suspend fun <T> pomodoroIo(block: () -> T): Result<T> = withContext(Dispatchers.IO) {
    try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}

private fun notificationsGranted(context: Context): Boolean =
    (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

private val PomodoroDraftSaver = listSaver<PomodoroDraft, String>(
    save = { listOf(it.focus, it.shortBreak, it.longBreak, it.interval) + it.excludedPackages.sorted() },
    restore = { PomodoroDraft(it[0], it[1], it[2], it[3], it.drop(4).toSet()) },
)

// Pure editor decisions live here to keep this change inside the assigned production files.
internal enum class PomodoroReminderPrompt {
    SETTINGS, BEFORE_START;

    fun offersStart(active: Boolean): Boolean = this == BEFORE_START && !active
}

internal fun pomodoroNumber(raw: String, range: IntRange): Int? =
    raw.takeIf { it.isNotEmpty() && it.all { char -> char in '0'..'9' } }
        ?.toIntOrNull()?.takeIf { it in range }

internal data class PomodoroDraft(
    val focus: String = "25",
    val shortBreak: String = "5",
    val longBreak: String = "15",
    val interval: String = "4",
    val excludedPackages: Set<String> = emptySet(),
) {
    fun withPreset(focusMinutes: Int, shortBreakMinutes: Int): PomodoroDraft =
        copy(focus = focusMinutes.toString(), shortBreak = shortBreakMinutes.toString())

    fun toConfigOrNull(): PomodoroConfig? {
        return PomodoroConfig(
            focusMinutes = pomodoroNumber(focus, 1..180) ?: return null,
            shortBreakMinutes = pomodoroNumber(shortBreak, 1..60) ?: return null,
            longBreakMinutes = pomodoroNumber(longBreak, 1..120) ?: return null,
            longBreakInterval = pomodoroNumber(interval, 2..12) ?: return null,
            excludedPackages = excludedPackages,
        ).takeIf(PomodoroConfig::isValid)
    }

    companion object {
        fun from(config: PomodoroConfig): PomodoroDraft = PomodoroDraft(
            config.focusMinutes.toString(), config.shortBreakMinutes.toString(),
            config.longBreakMinutes.toString(), config.longBreakInterval.toString(), config.excludedPackages,
        )
    }
}

private fun phaseLabel(phase: PomodoroPhase, english: Boolean): String = when (phase) {
    PomodoroPhase.FOCUS -> if (english) "Focus" else "专注阶段"
    PomodoroPhase.SHORT_BREAK -> if (english) "Short break" else "短休阶段"
    PomodoroPhase.LONG_BREAK -> if (english) "Long break" else "长休阶段"
}

private fun formatClock(millis: Long): String {
    val seconds = millis / 1000L
    return "%02d:%02d".format(seconds / 60L, seconds % 60L)
}

package com.liuml.apptimelimiter

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.liuml.apptimelimiter.core.ParentOverrideDurationPolicy
import com.liuml.apptimelimiter.localization.AppLocaleController
import com.liuml.apptimelimiter.localization.SupportedLanguage
import com.liuml.apptimelimiter.localization.UiLanguage
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.data.GlobalSettings
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.ipc.RuleContract
import com.liuml.apptimelimiter.security.ChildLockRepository
import com.liuml.apptimelimiter.security.ParentAuthStatus
import com.liuml.apptimelimiter.security.ParentAuthStore
import com.liuml.apptimelimiter.security.ParentAuthTaskEntryPolicy
import com.liuml.apptimelimiter.security.PinVerificationResult
import com.liuml.apptimelimiter.ui.Button
import com.liuml.apptimelimiter.ui.OutlinedButton
import com.liuml.apptimelimiter.ui.RuntimeControlSpec
import com.liuml.apptimelimiter.ui.theme.TimeStopTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.liuml.apptimelimiter.security.ControlActivityGuard

/** Secure token-gated UI. Its retained operation holds only application context, never an Activity or PIN field. */
class ParentUnlockActivity : FragmentActivity() {
    private val session by lazy { ViewModelProvider(this)[ParentUnlockSession::class.java] }
    private var selectedDurationMinutes by mutableIntStateOf(ParentOverrideDurationPolicy.DEFAULT_MINUTES)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val taskCaller = if (intent.action == ACTION_HOOK_TASK_ENTRY) {
            ControlActivityGuard.verifiedParentAuthTaskCaller(this) ?: run { finish(); return }
        } else {
            if (!ControlActivityGuard.admit(this, savedInstanceState != null)) {
                finish()
                return
            }
            null
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        val token = intent.getStringExtra(EXTRA_TOKEN).orEmpty()
        val saved = savedInstanceState?.takeIf { it.getString(STATE_TOKEN) == token }
        selectedDurationMinutes = ParentOverrideDurationPolicy.normalizeMinutes(
            saved?.getInt(STATE_DURATION_MINUTES, ParentOverrideDurationPolicy.DEFAULT_MINUTES)
                ?: ParentOverrideDurationPolicy.DEFAULT_MINUTES)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { session.cancel("PARENT_AUTH_CANCELLED") }
        })
        session.start(applicationContext, token, saved?.getBoolean(STATE_AUTHORIZED) == true,
            saved?.getString(STATE_TARGET_PACKAGE).orEmpty(), saved?.getLong(STATE_DEADLINE_ELAPSED) ?: 0L,
            resources.configuration.locales.get(0)?.language, taskCaller)
        buildContent()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                session.state.collect { state ->
                    if (!state.finished || isFinishing || isDestroyed) return@collect
                    if (state.granted) LimitBlockActivity.finishAuthorizedPageForTarget(
                        state.targetPackage, "parent_override_granted")
                    if (state.error.isNotBlank()) Toast.makeText(this@ParentUnlockActivity, state.error, Toast.LENGTH_LONG).show()
                    setResult(if (state.granted) RESULT_OK else RESULT_CANCELED)
                    finish()
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun buildContent() {
        setContent {
            val state by session.state.collectAsState()
            val settings = state.settings
            val english = state.english
            val appLabel = state.appLabel
            val verificationInProgress = state.busy
            val errorText = state.error
            var remainingSeconds by remember { mutableLongStateOf(0L) }
            var lockoutRemainingSeconds by remember { mutableLongStateOf(0L) }
            LaunchedEffect(state.deadlineElapsed, state.lockoutDeadlineElapsed) {
                while (isActive) {
                    val now = SystemClock.elapsedRealtime()
                    remainingSeconds = ((state.deadlineElapsed - now).coerceAtLeast(0L) + 999L) / 1000L
                    lockoutRemainingSeconds = ((state.lockoutDeadlineElapsed - now).coerceAtLeast(0L) + 999L) / 1000L
                    delay(250L)
                }
            }
            TimeStopTheme(settings?.themeMode ?: AppThemeMode.SYSTEM, settings?.themeColor ?: AppThemeColor.GREEN) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (!state.authorized) {
                        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
                            verticalArrangement = Arrangement.Center) {
                            Text(if (english) "Preparing secure verification…" else "正在准备安全验证…")
                            TextButton(onClick = { session.cancel("PARENT_AUTH_CANCELLED") }) {
                                Text(if (english) "Cancel" else "取消")
                            }
                        }
                        return@Surface
                    }
                    val keyboard = LocalSoftwareKeyboardController.current
                    var pin by androidx.compose.runtime.remember { mutableStateOf("") }
                    Column(
                        modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding()
                            .verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        com.liuml.apptimelimiter.ui.FunctionIcon("lock", Modifier.size(44.dp))
                        Spacer(Modifier.height(18.dp))
                        Text(
                            if (english) "Unlock with PIN" else "PIN 临时放行",
                            style = MaterialTheme.typography.headlineMedium,
                            modifier = Modifier.semantics { heading() },
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            if (english) {
                                "Enter the Time Stop PIN to temporarily allow $appLabel until its fixed expiry time."
                            } else {
                                "输入时停 PIN，临时放行“$appLabel”，有效期内退出重进仍可使用。"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (english) "Complete verification within $remainingSeconds seconds" else "请在 $remainingSeconds 秒内完成验证",
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(18.dp))
                        Text(
                            if (english) "Daily PIN unlocks are shared across all apps. The allowance starts when you return to the app."
                            else "每日 PIN 解锁次数由所有应用共享；返回目标应用后开始放行计时。",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            if (english) "PIN unlocks today: ${state.usedToday}/${state.dailyLimit}"
                            else "今日 PIN 放行已用 ${state.usedToday}/${state.dailyLimit} 次",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedTextField(
                            value = pin,
                            onValueChange = { value ->
                                pin = value.filter(Char::isDigit).take(8)
                                session.clearError()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(if (english) "4-8 digit PIN" else "4–8 位数字 PIN") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            keyboardActions = KeyboardActions(onDone = {
                                keyboard?.hide()
                                session.verify(pin, selectedDurationMinutes)
                            }),
                            isError = errorText.isNotBlank() || lockoutRemainingSeconds > 0L,
                            enabled = !verificationInProgress && lockoutRemainingSeconds == 0L,
                            supportingText = if (lockoutRemainingSeconds > 0L) {
                                {
                                    Text(
                                        if (english) {
                                            "Try again in $lockoutRemainingSeconds seconds"
                                        } else {
                                            "$lockoutRemainingSeconds 秒后再试"
                                        },
                                    )
                                }
                            } else if (errorText.isNotBlank()) {
                                { Text(errorText) }
                            } else null,
                        )
                        Spacer(Modifier.height(16.dp))
                        val minimumMinutes = ParentOverrideDurationPolicy.MIN_MINUTES
                        val maximumMinutes = ParentOverrideDurationPolicy.MAX_MINUTES
                        val durationLabel = if (english) "Temporary allowance duration" else "临时放行时长"
                        val duration = RuntimeControlSpec.minutes(selectedDurationMinutes.toLong(), english)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(durationLabel, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            Text(
                                duration,
                                Modifier.weight(1f),
                                textAlign = TextAlign.End,
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        val trackColor = MaterialTheme.colorScheme.outline
                        val activeColor = if (verificationInProgress) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.primary
                        Slider(
                            value = selectedDurationMinutes.toFloat(),
                            onValueChange = {
                                selectedDurationMinutes = ParentOverrideDurationPolicy
                                    .normalizeMinutes(it.roundToInt())
                            },
                            valueRange = minimumMinutes.toFloat()..maximumMinutes.toFloat(),
                            enabled = !verificationInProgress,
                            steps = maximumMinutes - minimumMinutes - 1,
                            thumb = { Box(Modifier.size(RuntimeControlSpec.THUMB_DP.dp).background(activeColor, CircleShape)) },
                            track = { slider ->
                                val fraction = ((slider.value - minimumMinutes) / (maximumMinutes - minimumMinutes)).coerceIn(0f, 1f)
                                Box(Modifier.fillMaxWidth().height(RuntimeControlSpec.TRACK_DP.dp)
                                    .background(trackColor, CircleShape)) {
                                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().align(Alignment.CenterStart)
                                        .background(activeColor, CircleShape))
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = RuntimeControlSpec.ACTION_MIN_HEIGHT_DP.dp)
                                .semantics {
                                    val range = RuntimeControlSpec.spokenRange(minimumMinutes, maximumMinutes, english)
                                    contentDescription = "$durationLabel, $range"
                                    stateDescription = RuntimeControlSpec.spokenMinutes(selectedDurationMinutes, english)
                                },
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(RuntimeControlSpec.minutes(minimumMinutes.toLong(), english),
                                style = MaterialTheme.typography.bodySmall)
                            Text(RuntimeControlSpec.minutes(maximumMinutes.toLong(), english),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(12.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Button(
                                onClick = { session.verify(pin, selectedDurationMinutes) },
                                enabled = !verificationInProgress &&
                                    lockoutRemainingSeconds == 0L && pin.length in 4..8,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(RuntimeControlSpec.ACTION_CORNER_DP.dp),
                            ) {
                                Text(
                                    if (english) {
                                        if (verificationInProgress) {
                                            "Verifying…"
                                        } else {
                                            "Verify and allow $duration"
                                        }
                                    } else {
                                        if (verificationInProgress) {
                                            "正在验证…"
                                        } else {
                                            "验证并放行 $duration"
                                        }
                                    },
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(RuntimeControlSpec.ACTION_CORNER_DP.dp),
                                enabled = !state.committing,
                                onClick = {
                                    session.cancel("PARENT_AUTH_CANCELLED")
                                },
                            ) {
                                Text(if (english) "Cancel" else "取消")
                            }
                        }
                    }
                }
            }
        }

    }

    override fun onSaveInstanceState(outState: Bundle) {
        val state = session.state.value
        if (state.authorized && !state.finished) {
            outState.putBoolean(STATE_AUTHORIZED, true)
            outState.putString(STATE_TOKEN, intent.getStringExtra(EXTRA_TOKEN))
            outState.putString(STATE_TARGET_PACKAGE, state.targetPackage)
            outState.putLong(STATE_DEADLINE_ELAPSED, state.deadlineElapsed)
            outState.putInt(STATE_DURATION_MINUTES, selectedDurationMinutes)
        }
        super.onSaveInstanceState(outState)
    }

    companion object {
        const val EXTRA_TOKEN = "parent_auth_token"
        internal const val ACTION_HOOK_TASK_ENTRY = "com.liuml.apptimelimiter.action.PARENT_AUTH_TASK_ENTRY"
        const val EXTRA_TARGET_PACKAGE = "target_package"
        const val EXTRA_DURATION_MINUTES = "parent_override_duration_minutes"
        const val MAX_WAIT_MILLIS = 30_000L
        private const val STATE_AUTHORIZED = "state_authorized"
        private const val STATE_TOKEN = "state_token"
        private const val STATE_TARGET_PACKAGE = "state_target_package"
        private const val STATE_DEADLINE_ELAPSED = "state_deadline_elapsed"
        private const val STATE_DURATION_MINUTES = "state_duration_minutes"
    }
}

internal data class ParentUnlockUi(
    val settings: GlobalSettings? = null,
    val targetPackage: String = "",
    val appLabel: String = "",
    val english: Boolean = false,
    val authorized: Boolean = false,
    val deadlineElapsed: Long = 0L,
    val lockoutDeadlineElapsed: Long = 0L,
    val usedToday: Int = 0,
    val dailyLimit: Int = 0,
    val busy: Boolean = true,
    val committing: Boolean = false,
    val error: String = "",
    val finished: Boolean = false,
    val granted: Boolean = false,
)

/** A single consume/hash/commit survives configuration changes; no secret is saved in instance state. */
internal class ParentUnlockSession : ViewModel() {
    private val mutable = MutableStateFlow(ParentUnlockUi())
    val state = mutable.asStateFlow()
    private lateinit var app: Context
    private var token = ""
    private var started = false
    private var operation = 0L
    private var deadlineJob: Job? = null

    fun start(context: Context, value: String, restored: Boolean, restoredTarget: String, restoredDeadline: Long,
              activityLanguage: String?, taskCaller: ParentAuthTaskEntryPolicy.Caller?) {
        if (started) return
        started = true
        app = context.applicationContext
        token = value
        mutable.value = mutable.value.copy(
            english = UiLanguage.startupEnglish(null, activityLanguage),
        )
        val expected = operation
        viewModelScope.launch {
            if (!withContext(Dispatchers.IO) { AuthorityStartup.awaitReady(app) }) {
                if (operation == expected && !state.value.finished) rejectStartup()
                return@launch
            }
            if (operation != expected || state.value.finished) return@launch
            val (loaded, failureLanguage) = withContext(Dispatchers.IO) {
                // Keep the original read position on the authorized path. A failed challenge can
                // still use the private display language, without retrying a failed settings read.
                val settingsResult = lazy(LazyThreadSafetyMode.NONE) {
                    runCatching { RuleRepository(app).getGlobalSettings() }
                }
                val page = runCatching {
                    check(AuthorityStartup.isReady)
                    if (!restored) {
                        check(call(RuleContract.METHOD_CONSUME_PARENT_AUTH_CHALLENGE, Bundle().apply {
                            taskCaller?.let {
                                putBoolean(RuleContract.KEY_PARENT_AUTH_TASK_ENTRY, true)
                                putString(RuleContract.KEY_PARENT_AUTH_TASK_CALLER_PACKAGE, it.packageName)
                                putInt(RuleContract.KEY_PARENT_AUTH_TASK_CALLER_UID, it.uid)
                            }
                        })
                            ?.getBoolean(RuleContract.KEY_OK) == true)
                    }
                    val challenge = checkNotNull(ParentAuthStore.challenge(token))
                    check(challenge.uiConsumed && challenge.status == ParentAuthStatus.WAITING)
                    check(ParentAuthTaskEntryPolicy.permitsConsumption(
                        challenge.taskCallerUid, challenge.identity.packageName, taskCaller,
                    ))
                    if (restored) check(challenge.identity.packageName == restoredTarget)
                    val now = SystemClock.elapsedRealtime()
                    val deadline = challenge.expiresAtElapsedMillis.takeIf { it > 0L }
                        ?: (now + (challenge.expiresAtMillis - System.currentTimeMillis())
                            .coerceIn(0L, ParentUnlockActivity.MAX_WAIT_MILLIS))
                    val effectiveDeadline = if (restoredDeadline > 0L) minOf(deadline, restoredDeadline) else deadline
                    check(effectiveDeadline > now)
                    val settings = settingsResult.value.getOrThrow()
                    val lockoutDeadline = ChildLockRepository(app).snapshot().lockoutUntilElapsedMillis
                    val pkg = challenge.identity.packageName
                    ParentUnlockUi(settings = settings, targetPackage = pkg,
                        appLabel = runCatching {
                            app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(pkg, 0)).toString()
                        }.getOrDefault(pkg),
                        english = AppLocaleController.resolvedLanguage(app, settings.languageMode) ==
                            SupportedLanguage.ENGLISH,
                        authorized = true, deadlineElapsed = effectiveDeadline,
                        lockoutDeadlineElapsed = lockoutDeadline,
                        usedToday = ParentAuthStore.usedToday(System.currentTimeMillis()),
                        dailyLimit = ParentAuthStore.dailyLimit(), busy = false)
                }.getOrNull()
                val failureLanguage = if (page == null && AuthorityStartup.storageReady) {
                    settingsResult.value.getOrNull()?.languageMode
                } else null
                page to failureLanguage
            }
            if (operation != expected || state.value.finished) {
                // Cancel may race the one-time consume. Release a consumed challenge without
                // ever applying its old UI snapshot or granting access from that operation.
                if (loaded != null) withContext(Dispatchers.IO) {
                    if (AuthorityStartup.isReady) call(RuleContract.METHOD_COMPLETE_PARENT_AUTH_CHALLENGE,
                        Bundle().apply { putBoolean(RuleContract.KEY_PARENT_AUTH_GRANTED, false) })
                }
                return@launch
            }
            if (loaded == null) {
                rejectStartup(UiLanguage.startupEnglish(failureLanguage, activityLanguage))
                return@launch
            }
            mutable.value = loaded
            diagnostic("PARENT_AUTH_ACTIVITY_SHOWN", "source=private_challenge")
            armDeadline()
        }
    }

    private fun rejectStartup(english: Boolean = state.value.english) {
        mutable.value = state.value.copy(english = english, busy = false, finished = true,
            error = if (english) "Secure verification is unavailable or expired. Try again."
                    else "安全验证未就绪或已失效，请重新点击解锁。")
    }

    fun clearError() { if (!state.value.busy) mutable.value = state.value.copy(error = "") }

    fun verify(pin: String, durationMinutes: Int) {
        val current = state.value
        if (!current.authorized || current.busy || current.finished) return
        if (SystemClock.elapsedRealtime() >= current.deadlineElapsed) { cancel("PARENT_AUTH_TIMEOUT"); return }
        if (SystemClock.elapsedRealtime() < current.lockoutDeadlineElapsed) return
        if (pin.length !in 4..8 || !pin.all(Char::isDigit)) {
            mutable.value = current.copy(error = text("请输入 4–8 位数字", "Enter 4-8 digits"))
            return
        }
        val expected = ++operation
        mutable.value = current.copy(busy = true, error = "")
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    check(AuthorityStartup.isReady)
                    ChildLockRepository(app).verify(pin)
                }.getOrElse { PinVerificationResult.Error(it.javaClass.simpleName.take(80)) }
            }
            if (operation != expected || state.value.finished) return@launch
            if (SystemClock.elapsedRealtime() >= state.value.deadlineElapsed) { cancel("PARENT_AUTH_TIMEOUT"); return@launch }
            mutable.value = state.value.copy(busy = false)
            when (result) {
                PinVerificationResult.Success -> complete(true, "PARENT_AUTH_SUCCEEDED", durationMinutes)
                PinVerificationResult.NotConfigured -> mutable.value = state.value.copy(
                    error = text("管控锁配置不可用", "Control Lock is unavailable"))
                is PinVerificationResult.Locked -> showLockout(result.lockoutUntilElapsedMillis)
                is PinVerificationResult.Rejected -> {
                    mutable.value = state.value.copy(error = text("PIN 不正确", "Incorrect PIN"))
                    diagnostic("PARENT_AUTH_FAILED", "reason=incorrect_pin")
                }
                is PinVerificationResult.Error -> {
                    mutable.value = state.value.copy(error = text("PIN 验证异常，请重试", "PIN verification failed. Try again."))
                    diagnostic("PARENT_AUTH_VERIFY_ERROR", "cause=" + result.cause.take(80))
                }
            }
        }
    }

    private fun showLockout(deadlineElapsedMillis: Long) {
        mutable.value = state.value.copy(lockoutDeadlineElapsed = deadlineElapsedMillis,
            error = text("尝试过于频繁，请等待后重试", "Too many attempts. Wait before retrying."))
    }

    fun cancel(event: String) {
        if (state.value.finished || state.value.committing) return
        operation++ // A cancelled hash result can never grant an override later.
        complete(false, event)
    }

    private fun complete(granted: Boolean, event: String,
        durationMinutes: Int = ParentOverrideDurationPolicy.DEFAULT_MINUTES) {
        if (state.value.finished || state.value.committing) return
        if (!state.value.authorized) {
            mutable.value = state.value.copy(busy = false, finished = true)
            return
        }
        mutable.value = state.value.copy(busy = true, committing = true)
        viewModelScope.launch {
            val response = withContext(Dispatchers.IO) {
                if (!AuthorityStartup.isReady) null else call(RuleContract.METHOD_COMPLETE_PARENT_AUTH_CHALLENGE,
                    Bundle().apply {
                        putBoolean(RuleContract.KEY_PARENT_AUTH_GRANTED, granted)
                        if (granted) putInt(RuleContract.KEY_PARENT_OVERRIDE_DURATION_MINUTES,
                            ParentOverrideDurationPolicy.normalizeMinutes(durationMinutes))
                    })
            }
            if (granted && response?.getString(RuleContract.KEY_MESSAGE) == "parent_daily_limit_reached") {
                mutable.value = state.value.copy(busy = false, committing = false,
                    error = text("今日 PIN 解锁次数已用完", "Today's PIN unlock limit has been reached"))
                armDeadline() // Keep the original cutoff, including when it passed during commit.
                return@launch
            }
            val effectiveGrant = granted && response?.getBoolean(RuleContract.KEY_OK) == true
            deadlineJob?.cancel()
            diagnostic(if (effectiveGrant) "PARENT_AUTH_UI_COMPLETED" else event, "granted=$effectiveGrant")
            mutable.value = state.value.copy(busy = false, committing = false, finished = true,
                granted = effectiveGrant,
                error = when {
                    event == "PARENT_AUTH_TIMEOUT" -> text("PIN 验证已超时，将继续执行限制", "Parent verification timed out. The restriction will continue.")
                    granted && !effectiveGrant -> text("放行结果暂不可用，将由管控页重新核验", "Access could not be confirmed. The control page will check again.")
                    else -> ""
                })
        }
    }

    private fun armDeadline() {
        deadlineJob?.cancel()
        deadlineJob = viewModelScope.launch {
            delay((state.value.deadlineElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            cancel("PARENT_AUTH_TIMEOUT")
        }
    }

    private fun call(method: String, extras: Bundle = Bundle()): Bundle? = runCatching {
        extras.putString(RuleContract.KEY_PARENT_AUTH_TOKEN, token)
        app.contentResolver.call(RuleContract.CONTENT_URI, method, null, extras)
    }.getOrNull()

    private fun text(chinese: String, english: String) = if (state.value.english) english else chinese

    private fun diagnostic(event: String, message: String) {
        val target = state.value.targetPackage.ifBlank { app.packageName }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                if (AuthorityStartup.isReady && RuleRepository(app).getGlobalSettings().diagnosticsEnabled) {
                    DiagnosticsRepository(app).append("INFO", target, event, message)
                }
            }
        }
    }
}

package com.liuml.apptimelimiter

import android.content.Context
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.IntentFilter
import android.app.TimePickerDialog
import android.app.DatePickerDialog
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Build
import android.net.Uri
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.rememberUpdatedState
import com.liuml.apptimelimiter.statistics.RingUsage
import com.liuml.apptimelimiter.statistics.StatisticsRingPolicy
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.AlertDialog
import com.liuml.apptimelimiter.ui.RulePreviewBoundaryEffect
import com.liuml.apptimelimiter.ui.RulePreviewClock
import com.liuml.apptimelimiter.ui.rememberRulePreviewClock
import com.liuml.apptimelimiter.ui.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.MaterialTheme
import com.liuml.apptimelimiter.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import com.liuml.apptimelimiter.ui.Switch
import com.liuml.apptimelimiter.localization.UiLanguage
import androidx.compose.material3.Text as MaterialText
import com.liuml.apptimelimiter.ui.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppLanguageMode
import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import com.liuml.apptimelimiter.data.GlobalSettings
import com.liuml.apptimelimiter.data.NonRootCompatibilityMode
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.ForceStopEnhancement
import com.liuml.apptimelimiter.data.hasPersonalConfiguration
import com.liuml.apptimelimiter.data.LimitEnforcementMode
import com.liuml.apptimelimiter.data.InstalledApp
import com.liuml.apptimelimiter.data.InstalledAppsRepository
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.data.OnboardingRepository
import com.liuml.apptimelimiter.data.ScheduleCodec
import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleWindow
import com.liuml.apptimelimiter.backup.PortableBackupOperationResult
import com.liuml.apptimelimiter.backup.PortableBackupPreview
import com.liuml.apptimelimiter.backup.PortableBackupRepository
import com.liuml.apptimelimiter.core.GroupUsagePolicy
import com.liuml.apptimelimiter.core.SharedGroupUsage
import com.liuml.apptimelimiter.core.AppRowProtectionBadge
import com.liuml.apptimelimiter.core.AppRowProtectionStatusPolicy
import com.liuml.apptimelimiter.core.CooldownPolicy
import com.liuml.apptimelimiter.core.RuleActivationPolicy
import com.liuml.apptimelimiter.core.PreOpenDecisionGatePolicy
import com.liuml.apptimelimiter.core.PomodoroPhase
import com.liuml.apptimelimiter.core.PomodoroPolicy
import com.liuml.apptimelimiter.core.PomodoroState
import com.liuml.apptimelimiter.core.ExtensionQuotaPolicy
import com.liuml.apptimelimiter.core.ProtectionSettingsPolicy
import com.liuml.apptimelimiter.core.PermissionRepairPromptPolicy
import com.liuml.apptimelimiter.core.ProtectionHealth
import com.liuml.apptimelimiter.core.ProtectionPresentationPolicy
import com.liuml.apptimelimiter.core.ProtectionPresentationSeverity
import com.liuml.apptimelimiter.core.ProtectionPresentationSnapshot
import com.liuml.apptimelimiter.core.ProtectionPresentationState
import com.liuml.apptimelimiter.core.ProtectionStatusPolicy
import com.liuml.apptimelimiter.core.ProtectionModeRequirementsPolicy
import com.liuml.apptimelimiter.core.ProtectionRequirement
import com.liuml.apptimelimiter.core.ScopeState
import com.liuml.apptimelimiter.core.TargetProtectionInput
import com.liuml.apptimelimiter.core.TargetProtectionStatus
import com.liuml.apptimelimiter.core.TimeQuotePolicy
import com.liuml.apptimelimiter.core.RuleSimulationInput
import com.liuml.apptimelimiter.core.RuleSimulationInputFactory
import com.liuml.apptimelimiter.core.RuleSimulationPolicy
import com.liuml.apptimelimiter.core.RuleSimulationReason
import com.liuml.apptimelimiter.core.SimulationField
import com.liuml.apptimelimiter.core.SimulationInputs
import com.liuml.apptimelimiter.core.OnboardingPolicy
import com.liuml.apptimelimiter.core.OnboardingGateInput
import com.liuml.apptimelimiter.core.VersionAnnouncementPolicy
import com.liuml.apptimelimiter.localization.AppLocaleController
import com.liuml.apptimelimiter.localization.SupportedLanguage
import com.liuml.apptimelimiter.localization.UiText
import com.liuml.apptimelimiter.nonroot.NonRootProtectionStatusRepository
import com.liuml.apptimelimiter.nonroot.AccessibilityRuntimeState
import com.liuml.apptimelimiter.nonroot.NonRootHealthSnapshot
import com.liuml.apptimelimiter.nonroot.ForegroundSignalSource
import com.liuml.apptimelimiter.nonroot.NonRootPermissionIssue
import com.liuml.apptimelimiter.nonroot.NonRootPermissionPolicy
import com.liuml.apptimelimiter.nonroot.OemCompatibilityDestination
import com.liuml.apptimelimiter.nonroot.OemCompatibilityNavigator
import com.liuml.apptimelimiter.nonroot.ShizukuExecutionRepository
import com.liuml.apptimelimiter.nonroot.ShizukuExecutionState
import com.liuml.apptimelimiter.nonroot.TimeStopAccessibilityService
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.support.DonationLinkPolicy
import com.liuml.apptimelimiter.support.FeedbackSender
import com.liuml.apptimelimiter.settings.LauncherIconController
import com.liuml.apptimelimiter.security.ChildLockRepository
import com.liuml.apptimelimiter.security.ChildLockSnapshot
import com.liuml.apptimelimiter.security.ChildLockIntegrity
import com.liuml.apptimelimiter.security.ChildLockDisablePolicy
import com.liuml.apptimelimiter.security.DailyLaunchCountReadPolicy
import com.liuml.apptimelimiter.security.ChildLockRebuildPolicy
import com.liuml.apptimelimiter.security.DeviceCredentialGate
import com.liuml.apptimelimiter.security.PinVerificationResult
import com.liuml.apptimelimiter.security.BiometricRecoveryManager
import com.liuml.apptimelimiter.security.BiometricRecoveryResult
import com.liuml.apptimelimiter.security.ParentAuthStore
import com.liuml.apptimelimiter.core.ManagerUnlockSessionPolicy
import com.liuml.apptimelimiter.core.PersonalRuleDisableRequest
import com.liuml.apptimelimiter.statistics.AppUsageSummary
import com.liuml.apptimelimiter.statistics.CalculatedUsageSnapshot
import com.liuml.apptimelimiter.statistics.SharedGroupUsageReader
import com.liuml.apptimelimiter.statistics.DeviceUsageStatsRepository
import com.liuml.apptimelimiter.statistics.StatisticsTotalSource
import com.liuml.apptimelimiter.statistics.UsageSummaryMergePolicy
import com.liuml.apptimelimiter.statistics.UsageStatsRepository
import com.liuml.apptimelimiter.security.ManagerControlDatabase
import com.liuml.apptimelimiter.security.PomodoroRuntimeRepository
import com.liuml.apptimelimiter.statistics.StatisticsDisplayPolicy
import com.liuml.apptimelimiter.nonroot.RootExecutor
import com.liuml.apptimelimiter.statistics.StatisticsDateRangePolicy
import com.liuml.apptimelimiter.statistics.WeeklyReport
import com.liuml.apptimelimiter.statistics.WeeklyReportDay
import com.liuml.apptimelimiter.statistics.WeeklyReportCache
import com.liuml.apptimelimiter.statistics.WeeklyReportInsightPolicy
import com.liuml.apptimelimiter.statistics.WeeklyReportPolicy
import com.liuml.apptimelimiter.update.ReleaseInfo
import com.liuml.apptimelimiter.update.AutomaticUpdatePolicy
import com.liuml.apptimelimiter.update.UpdateCheckResult
import com.liuml.apptimelimiter.update.UpdateChecker
import com.liuml.apptimelimiter.backup.SavedWebDavConfig
import com.liuml.apptimelimiter.backup.WebDavConfig
import com.liuml.apptimelimiter.backup.WebDavRepository
import com.liuml.apptimelimiter.backup.WebDavResult
import com.liuml.apptimelimiter.backup.WebDavSettingsRepository
import com.liuml.apptimelimiter.backup.PortableBackupV1
import com.liuml.apptimelimiter.ui.theme.LocalTimeStopExtendedColors
import com.liuml.apptimelimiter.ui.theme.LocalTimeStopThemeState
import com.liuml.apptimelimiter.ui.theme.TimeStopTheme
import com.liuml.apptimelimiter.core.SettingsTheme
import com.liuml.apptimelimiter.core.SettingsThemeWriteBoundary
import com.liuml.apptimelimiter.core.SettingsThemeImportOrder
import com.liuml.apptimelimiter.xposedstatus.ManagedAppHookState
import com.liuml.apptimelimiter.xposedstatus.ScopeRequestState
import com.liuml.apptimelimiter.xposedstatus.ScopeSyncCoordinator
import com.liuml.apptimelimiter.xposedstatus.ScopeSyncSnapshot
import com.liuml.apptimelimiter.xposedstatus.XposedStatusPolicy
import com.liuml.apptimelimiter.xposedstatus.XposedStatusRepository
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.PI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private fun scheduleWebDavUpload(context: Context) {
    ManagementWebDavWorker.requestAutomatic(context.applicationContext)
}

/** One active operation and one coalesced signal; the mailbox never contains credentials. */
private object ManagementWebDavWorker {
    private val requests = Channel<Context>(Channel.CONFLATED)
    private val operation = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            for (context in requests) {
                operation.withLock {
                    runCatching {
                        val saved = WebDavSettingsRepository(context).load()
                        if (saved.autoSync && saved.endpoint.isNotBlank() && saved.syncPassword.isNotBlank()) {
                            withWebDavCredentials(saved) { WebDavRepository(context).upload(it) }
                        }
                    }
                }
            }
        }
    }

    fun requestAutomatic(context: Context) {
        requests.trySend(context.applicationContext)
    }

    /** Manual operations are rejected while busy, so no waiting job retains another password. */
    suspend fun <T> runManual(block: () -> T): T? {
        if (!operation.tryLock()) return null
        return try {
            withContext(Dispatchers.IO) { block() }
        } finally {
            operation.unlock()
        }
    }
}

private inline fun <T> withWebDavCredentials(saved: SavedWebDavConfig, block: (WebDavConfig) -> T): T {
    val secret = saved.syncPassword.toCharArray()
    return try {
        block(WebDavConfig(saved.endpoint, saved.username, saved.password, secret))
    } finally {
        secret.fill('\u0000')
    }
}

@Composable
private fun AuthorityFailureScreen(onRetry: () -> Unit) {
    val english = Locale.getDefault().language.equals("en", ignoreCase = true)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            MaterialText(if (english) "Could not initialize local data" else "无法初始化本地数据",
                style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            MaterialText(if (english) "Your configuration is unavailable. Retry to finish opening Time Stop."
                else "暂时无法打开配置。请重试以完成初始化。")
            Spacer(Modifier.height(20.dp))
            Button(onClick = onRetry) { MaterialText(if (english) "Retry" else "重试") }
        }
    }
}

/** A4 P1-2 收尾：镜像裁剪诊断的串行写入器（镜像同步在 UI 线程，不能就地写盘）。 */
private val MIRROR_PRUNE_DIAGNOSTICS = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "mirror-prune-diagnostics").apply { isDaemon = true }
}

class MainActivity : FragmentActivity() {
    private val themeSession by lazy { ViewModelProvider(this)[SettingsThemeActivitySession::class.java] }

    // Instrumentation can simulate a rejected write and its cache without touching real preferences.
    @androidx.annotation.VisibleForTesting
    internal var settingsWriteOverrideForTest: ((GlobalSettings) -> Boolean)?
        get() = themeSession.settingsWriteOverrideForTest
        set(value) { themeSession.settingsWriteOverrideForTest = value }

    @androidx.annotation.VisibleForTesting
    internal var settingsThemeReadOverrideForTest: (() -> SettingsTheme)?
        get() = themeSession.settingsThemeReadOverrideForTest
        set(value) { themeSession.settingsThemeReadOverrideForTest = value }

    @androidx.annotation.VisibleForTesting
    internal fun publishCommittedBackupImportForTest() {
        check(BuildConfig.DEBUG)
        themeSession.importOrder.publishCommit(checkNotNull(themeSession.importOrder.tryBegin()))
    }

    @androidx.annotation.VisibleForTesting
    internal fun beginBackupImportForTest(): Long {
        check(BuildConfig.DEBUG)
        return checkNotNull(themeSession.importOrder.tryBegin())
    }

    @androidx.annotation.VisibleForTesting
    internal fun failBackupImportForTest(token: Long) {
        check(BuildConfig.DEBUG)
        themeSession.importOrder.completeJob(token)
    }

    private fun readSettingsTheme(default: () -> GlobalSettings): SettingsTheme {
        val testReader = if (BuildConfig.DEBUG) settingsThemeReadOverrideForTest else null
        return testReader?.invoke() ?: default().let { SettingsTheme(it.themeMode, it.themeColor) }
    }

    companion object {
        const val EXTRA_OPEN_STATISTICS = "com.liuml.apptimelimiter.extra.OPEN_STATISTICS"
    }

    private val xposedStatusRepository = XposedStatusRepository.instance
    private lateinit var nonRootStatusRepository: NonRootProtectionStatusRepository
    private var openStatisticsFromIntent by mutableStateOf(false)
    private var mainEntryRevision by mutableStateOf(0L)
    private var hasResumed = false
    private var stoppedForEntry = false
    private var outboundNavigation = false

    /**
     * [attachBaseContext] 为了选语言必须读一次全局设置；冷启动首帧解析两个 SharedPreferences 文件
     * 是这段里最贵的同步工作，[onCreate] 又需要同一份设置判定管控锁状态。这里把它存下来复用一次，
     * 用完立即丢弃，避免把启动快照当成会话内一直有效的数据。
     */
    private var startupSettingsCache: GlobalSettings? = null

    override fun attachBaseContext(newBase: Context) {
        val languageMode = if (AuthorityStartup.isReady) {
            runCatching { RuleRepository(newBase).getGlobalSettings() }
                .getOrNull()
                ?.also { startupSettingsCache = it }
                ?.languageMode
                ?: AppLanguageMode.SYSTEM
        } else {
            AppLanguageMode.SYSTEM
        }
        super.attachBaseContext(AppLocaleController.wrap(newBase, languageMode))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mainEntryRevision = savedInstanceState?.getLong("main_entry_revision") ?: 0L
        hasResumed = savedInstanceState != null && com.liuml.apptimelimiter.update.MainEntryUpdatePolicy.isKnown(mainEntryRevision)
        outboundNavigation = savedInstanceState?.getBoolean("main_outbound_navigation") ?: false
        openStatisticsFromIntent = shouldOpenStatistics(intent)
        AuthorityStartup.ensureStarted(applicationContext)
        if (!AuthorityStartup.isReady) {
            setContent {
                val ready by AuthorityStartup.state.collectAsState()
                val scope = rememberCoroutineScope()
                var retrying by remember { mutableStateOf(false) }
                LaunchedEffect(ready, retrying) {
                    if (ready && AuthorityStartup.isReady && !retrying) {
                        val settings = withContext(Dispatchers.IO) {
                            RuleRepository(applicationContext).getGlobalSettings()
                        }
                        // Apply the stored locale after the background authority is ready.
                        val activityLanguage = resources.configuration.locales.get(0)?.language
                        val localeMatches = when (settings.languageMode) {
                            AppLanguageMode.SYSTEM -> true
                            AppLanguageMode.ENGLISH -> activityLanguage == Locale.ENGLISH.language
                            AppLanguageMode.SIMPLIFIED_CHINESE ->
                                resources.configuration.locales.get(0) == Locale.SIMPLIFIED_CHINESE
                        }
                        if (localeMatches) showInitializedHome(settings) else recreate()
                    }
                }
                TimeStopTheme(AppThemeMode.SYSTEM, AppThemeColor.GREEN) {
                    if (!ready || retrying || AuthorityStartup.isReady) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) {}
                    } else {
                        AuthorityFailureScreen(
                            onRetry = {
                                if (!retrying && ready) {
                                    retrying = true
                                    scope.launch {
                                        try {
                                            withContext(Dispatchers.IO) {
                                                AuthorityStartup.retry(applicationContext)
                                            }
                                        } catch (error: Exception) {
                                            if (error is kotlinx.coroutines.CancellationException) throw error
                                            android.util.Log.w("TimeStop", "Authority retry failed")
                                        } finally {
                                            retrying = false
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }
            return
        }
        showInitializedHome()
    }

    private fun showInitializedHome(confirmedSettings: GlobalSettings? = null) {
        val onboardingRepository = OnboardingRepository(this)
        val initialOnboardingState = onboardingRepository.loadOrStart()
        val showOnboardingInitially = !onboardingRepository.isDeferred() && OnboardingPolicy.shouldShow(
            OnboardingGateInput(
                status = initialOnboardingState.status,
                hadPriorRuleStorage = initialOnboardingState.compatibilityBranch,
            ),
        )
        if (BuildConfig.MODERN_XPOSED_ENABLED) {
            xposedStatusRepository.initialize(this)
        }
        nonRootStatusRepository = NonRootProtectionStatusRepository.get(this)
        val ruleRepository = RuleRepository(this)
        val diagnosticsRepository = DiagnosticsRepository(this)
        // A4 P1-2 收尾：镜像裁剪计数由数据层发布，这里异步落诊断。
        // 不在镜像写入路径里直接写诊断——那会在 RuleRepository 构造期间重入自己。
        RuleRepository.observeMirrorPruneListener { prunedKeys ->
            // 镜像同步跑在 UI 线程，诊断写入必须换线程：这里用文件级单线程执行器，
            // 不依赖 Activity 生命周期，也不会在 Compose/主线程上碰磁盘。
            MIRROR_PRUNE_DIAGNOSTICS.execute {
                runCatching {
                    diagnosticsRepository.appendRateLimited(
                        level = "WARN",
                        packageName = packageName,
                        event = "MIRROR_FIELDS_PRUNED",
                        stateSignature = "count=$prunedKeys",
                        message = "count=$prunedKeys reason=unregistered_keys",
                    )
                }
            }
        }
        val usageStatsRepository = UsageStatsRepository(this)
        val deviceUsageStatsRepository = DeviceUsageStatsRepository(this)
        val installedAppsRepository = InstalledAppsRepository(this)
        val childLockRepository = ChildLockRepository(this)
        // T07：全局意图仍为开启、但私有 PIN 记录缺失（清数据/还原/迁移异常）时，不再静默写 false。
        // 保持 childLockEnabled=true 失败关闭（fail-closed），并只按签名记一次诊断事件。
        // attachBaseContext 已经读过同一份设置，直接复用；读失败时它留空，这里再补读一次。
        val startupChildLockSettings = confirmedSettings ?: startupSettingsCache ?: ruleRepository.getGlobalSettings()
        startupSettingsCache = null
        if (
            ChildLockIntegrity.isInconsistent(
                persistedIntentEnabled = startupChildLockSettings.childLockEnabled,
                lockConfigured = childLockRepository.isEnabled(),
            )
        ) {
            val signature = ChildLockIntegrity.diagnosticSignature(
                persistedIntentEnabled = startupChildLockSettings.childLockEnabled,
                lockConfigured = false,
            )
            val childLockPreferences = getSharedPreferences(UI_PREFERENCES, Context.MODE_PRIVATE)
            if (
                ChildLockIntegrity.shouldReport(
                    childLockPreferences.getString(CHILD_LOCK_INCONSISTENT_SIGNATURE_KEY, null),
                    signature,
                )
            ) {
                diagnosticsRepository.append(
                    "WARN",
                    packageName,
                    "CHILD_LOCK_STATE_INCONSISTENT",
                    "$signature;action=fail_closed",
                )
                childLockPreferences.edit()
                    .putString(CHILD_LOCK_INCONSISTENT_SIGNATURE_KEY, signature)
                    .apply()
            }
        }
        setContent {
            val initialSettings = remember { startupChildLockSettings }
            var onboardingState by remember { mutableStateOf(initialOnboardingState) }
            var onboardingDismissed by rememberSaveable { mutableStateOf(false) }
            var onboardingRequested by rememberSaveable { mutableStateOf(false) }
            var openingOnboarding by remember { mutableStateOf(false) }
            val onboardingScope = rememberCoroutineScope()
            var savedTheme by remember {
                mutableStateOf(themeSession.writeBoundary.visibleAuthority(readSettingsTheme { initialSettings }))
            }
            var settingsThemePreview by remember { mutableStateOf<SettingsTheme?>(null) }
            val activeTheme = settingsThemePreview ?: savedTheme
            var appSnapshot by remember { mutableStateOf<ManagementAppSnapshot?>(null) }
            var appsLoadError by remember { mutableStateOf(false) }
            var appsRefreshing by remember { mutableStateOf(false) }
            var appRefreshRevision by remember { mutableIntStateOf(0) }
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) appRefreshRevision++
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }
            DisposableEffect(this@MainActivity) {
                val packageReceiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        appRefreshRevision++
                    }
                }
                val packageFilter = IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addAction(Intent.ACTION_PACKAGE_CHANGED)
                    addAction(Intent.ACTION_PACKAGE_REPLACED)
                    addDataScheme("package")
                }
                ContextCompat.registerReceiver(
                    this@MainActivity,
                    packageReceiver,
                    packageFilter,
                    ContextCompat.RECEIVER_EXPORTED,
                )
                onDispose { runCatching { unregisterReceiver(packageReceiver) } }
            }
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) {
                    val reconciliation = ruleRepository.reconcileRuleAccess()
                    if (reconciliation.failedPackages.isNotEmpty()) {
                        diagnosticsRepository.append(
                            level = "WARN",
                            packageName = packageName,
                            event = "RULE_PROVIDER_ACCESS_RECONCILE_FAILED",
                            message = "failed=${reconciliation.failedPackages.joinToString(",").take(500)}",
                        )
                    } else if (reconciliation.configuredPackages.isNotEmpty()) {
                        diagnosticsRepository.append(
                            level = "INFO",
                            packageName = packageName,
                            event = "RULE_PROVIDER_ACCESS_RECONCILED",
                            message = "count=${reconciliation.grantedPackages.size}",
                        )
                    }
                }
            }
            val localAuthorityReady by AuthorityStartup.readiness.collectAsState()
            LaunchedEffect(localAuthorityReady) {
                if (!localAuthorityReady) this@MainActivity.recreate()
            }
            val loadRevision = appRefreshRevision
            LaunchedEffect(loadRevision) {
                appsRefreshing = true
                try {
                    val refreshed = withContext(Dispatchers.IO) {
                        val loaded = installedAppsRepository.loadLaunchableApps()
                        ManagementAppSnapshot(loaded,
                            loaded.associate { it.packageName to ruleRepository.getRule(it.packageName) },
                            ruleRepository.getGroups(), PortableBackupRepository(applicationContext))
                    }
                    if (loadRevision == appRefreshRevision) {
                        appSnapshot = refreshed
                        appsLoadError = false
                    }
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    if (loadRevision == appRefreshRevision) appsLoadError = true
                } finally {
                    if (loadRevision == appRefreshRevision) appsRefreshing = false
                }
            }
            TimeStopTheme(activeTheme.mode, activeTheme.color) {
                val loaded = appSnapshot
                if ((showOnboardingInitially || onboardingRequested) &&
                    onboardingState.status != com.liuml.apptimelimiter.core.OnboardingStatus.COMPLETED &&
                    !onboardingDismissed
                ) {
                    OnboardingScreen(
                        initialState = onboardingState,
                        repository = ruleRepository,
                        onboardingRepository = onboardingRepository,
                        installedAppsRepository = installedAppsRepository,
                        xposedStatusRepository = xposedStatusRepository,
                        nonRootStatusRepository = nonRootStatusRepository,
                        onLater = { onboardingDismissed = true },
                        onCompleted = { pkg, _ ->
                            onboardingScope.launch {
                                if (pkg.isNotBlank()) {
                                    try {
                                        val updated = withContext(Dispatchers.IO) { ruleRepository.readOnboardingRule(pkg).first to ruleRepository.getGroups() }
                                        appSnapshot = appSnapshot?.let {
                                            if (it.apps.none { app -> app.packageName == pkg }) null
                                            else it.copy(rules = it.rules + (pkg to updated.first), groups = updated.second)
                                        }
                                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        appSnapshot = null
                                    }
                                }
                                appsLoadError = false
                                appRefreshRevision++
                                onboardingDismissed = true
                            }
                        },
                    )
                } else if (loaded == null) {
                    // Loading must paint the same background as the home screen. A transparent
                    // box exposes the Android window background while the app list is read.
                    Box(
                        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (appsLoadError) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                MaterialText("应用和规则读取失败，请重试")
                                TextButton(onClick = { appRefreshRevision++ }) { MaterialText("重试") }
                            }
                        } else CircularProgressIndicator()
                    }
                } else {
                    TimeLimiterScreen(
                        loaded.apps,
                        ruleRepository,
                        diagnosticsRepository,
                        usageStatsRepository,
                        deviceUsageStatsRepository,
                        xposedStatusRepository,
                        nonRootStatusRepository,
                        childLockRepository,
                        initialRules = loaded.rules,
                        initialGroups = loaded.groups,
                        portableBackupRepository = loaded.backupRepository,
                        appsRefreshing = appsRefreshing,
                        onRefreshApps = { appRefreshRevision++ },
                        onThemeChanged = { mode, color ->
                            themeSession.writeBoundary.confirmedChange()
                            settingsThemePreview = null
                            savedTheme = SettingsTheme(mode, color)
                        },
                        onThemePreviewChanged = { settingsThemePreview = it },
                        themeSession = themeSession,
                        readCurrentTheme = { readSettingsTheme(ruleRepository::getGlobalSettings) },
                        savedThemeMode = savedTheme.mode,
                        savedThemeColor = savedTheme.color,
                        persistGlobalSettings = { settings, previousSettings ->
                            val before = readSettingsTheme { previousSettings }
                            val testWriter = if (BuildConfig.DEBUG) settingsWriteOverrideForTest else null
                            val persisted = testWriter?.invoke(settings) ?: ruleRepository.saveGlobalSettings(settings)
                            if (!persisted) {
                                themeSession.writeBoundary.rejectedSave(
                                    confirmed = savedTheme,
                                    requested = SettingsTheme(settings.themeMode, settings.themeColor),
                                    before = before,
                                    after = readSettingsTheme(ruleRepository::getGlobalSettings),
                                )
                            }
                            persisted
                        },
                        themeColor = activeTheme.color,
                        openStatisticsFromIntent = openStatisticsFromIntent,
                        mainEntryRevision = mainEntryRevision,
                        onOpenOnboarding = {
                            if (!openingOnboarding) {
                                openingOnboarding = true
                                onboardingScope.launch {
                                    try {
                                        val reopened = withContext(Dispatchers.IO) {
                                            onboardingRepository.resumeOrRestart()
                                        }
                                        if (reopened != null) {
                                            onboardingState = reopened
                                            onboardingDismissed = false
                                            onboardingRequested = true
                                        } else {
                                            Toast.makeText(this@MainActivity, if (UiLanguage.isEnglish(this@MainActivity))
                                                "Setup cannot be reopened. The original setup record was kept."
                                            else "暂时无法重新打开引导，原引导记录已保留。", Toast.LENGTH_LONG).show()
                                        }
                                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        Toast.makeText(this@MainActivity, if (UiLanguage.isEnglish(this@MainActivity))
                                            "Could not load setup. Try again."
                                        else "读取引导记录失败，请重试。", Toast.LENGTH_LONG).show()
                                    } finally {
                                        openingOnboarding = false
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!hasResumed || (stoppedForEntry && !outboundNavigation)) {
            mainEntryRevision = com.liuml.apptimelimiter.update.MainEntryUpdatePolicy.nextEntry()
        }
        hasResumed = true
        stoppedForEntry = false
        outboundNavigation = false
        if (BuildConfig.MODERN_XPOSED_ENABLED) {
            xposedStatusRepository.initialize(this)
            xposedStatusRepository.refresh()
        }
        if (::nonRootStatusRepository.isInitialized) nonRootStatusRepository.refresh()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) stoppedForEntry = true
    }

    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        outboundNavigation = true
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("main_entry_revision", mainEntryRevision)
        outState.putBoolean("main_outbound_navigation", outboundNavigation)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openStatisticsFromIntent = shouldOpenStatistics(intent)
        if (hasResumed && !stoppedForEntry && intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            mainEntryRevision = com.liuml.apptimelimiter.update.MainEntryUpdatePolicy.nextEntry()
        }
    }

    private fun shouldOpenStatistics(intent: Intent?): Boolean =
        intent?.getBooleanExtra(EXTRA_OPEN_STATISTICS, false) == true ||
            intent?.data?.getQueryParameter("section") == "stats"

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP &&
            getSharedPreferences(UI_PREFERENCES, Context.MODE_PRIVATE)
                .getBoolean(HIDE_RECENTS_CARD_KEY, false) &&
            !isChangingConfigurations
        ) {
            // The system has no dynamic API to remove only this task's card. Removing the
            // manager task when the user explicitly leaves provides the requested behavior.
            window.decorView.post {
                if (!isFinishing && !isChangingConfigurations) finishAndRemoveTask()
            }
        }
    }
}

private data class ManagementAppSnapshot(
    val apps: List<InstalledApp>,
    val rules: Map<String, AppRule>,
    val groups: List<AppGroup>,
    val backupRepository: PortableBackupRepository,
)

/** Deliberately no SavedStateHandle. A cold process reads persisted settings. */
internal class SettingsThemeActivitySession : ViewModel() {
    val writeBoundary = SettingsThemeWriteBoundary()
    val importOrder = SettingsThemeImportOrder()
    var settingsWriteOverrideForTest: ((GlobalSettings) -> Boolean)? = null
    var settingsThemeReadOverrideForTest: (() -> SettingsTheme)? = null
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TimeLimiterScreen(
    apps: List<InstalledApp>,
    repository: RuleRepository,
    diagnosticsRepository: DiagnosticsRepository,
    usageStatsRepository: UsageStatsRepository,
    deviceUsageStatsRepository: DeviceUsageStatsRepository,
    xposedStatusRepository: XposedStatusRepository,
    nonRootStatusRepository: NonRootProtectionStatusRepository,
    childLockRepository: ChildLockRepository,
    initialRules: Map<String, AppRule>,
    initialGroups: List<AppGroup>,
    portableBackupRepository: PortableBackupRepository,
    appsRefreshing: Boolean,
    onRefreshApps: () -> Unit,
    onThemeChanged: (AppThemeMode, AppThemeColor) -> Unit,
    onThemePreviewChanged: (SettingsTheme?) -> Unit,
    themeSession: SettingsThemeActivitySession,
    readCurrentTheme: () -> SettingsTheme,
    savedThemeMode: AppThemeMode,
    savedThemeColor: AppThemeColor,
    persistGlobalSettings: (GlobalSettings, GlobalSettings) -> Boolean,
    themeColor: AppThemeColor,
    openStatisticsFromIntent: Boolean,
    mainEntryRevision: Long,
    onOpenOnboarding: () -> Unit,
) {
    val context = LocalContext.current
    val screenScope = rememberCoroutineScope()
    var backupPreview by remember { mutableStateOf<PortableBackupPreview?>(null) }
    var backupPreviewStale by remember { mutableStateOf(false) }
    var backupStatus by remember { mutableStateOf<String?>(null) }
    var showMissingBackupRules by remember { mutableStateOf(false) }
    var pendingMissingBackupRuleDelete by remember { mutableStateOf<String?>(null) }
    var backupRevision by remember { mutableIntStateOf(0) }
    var missingBackupPackages by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(apps, backupRevision) {
        val loaded = withContext(Dispatchers.IO) { runCatching { portableBackupRepository.missingConfiguredPackages() } }
        loaded.onSuccess { missingBackupPackages = it }.onFailure {
            backupStatus = localizedText(context, "待安装应用规则读取失败，请重试", "Could not load rules for missing apps. Try again.")
        }
    }
    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        screenScope.launch {
            val result = withContext(Dispatchers.IO) {
                portableBackupRepository.export(uri)
            }
            backupStatus = when (result) {
                is PortableBackupOperationResult.Success -> localizedText(
                    context,
                    "配置备份已导出",
                    "Configuration backup exported",
                )
                is PortableBackupOperationResult.Failure -> localizedText(
                    context,
                    "导出失败：${result.reason}",
                    "Export failed: ${result.reason}",
                )
            }
            Toast.makeText(context, backupStatus.orEmpty(), Toast.LENGTH_LONG).show()
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        screenScope.launch {
            val result = withContext(Dispatchers.IO) {
                portableBackupRepository.preview(uri)
            }
            result.onSuccess { backupPreview = it; backupPreviewStale = false }
                .onFailure { error ->
                    val reason = error.message.orEmpty()
                    val readableReason = com.liuml.apptimelimiter.backup.BackupPreviewText(
                        AppLocaleController.resolvedLanguage(context, repository.getGlobalSettings().languageMode) == SupportedLanguage.ENGLISH,
                    ).error(reason)
                    backupStatus = localizedText(
                        context,
                        "无法读取备份：$readableReason",
                        "Could not read backup: $readableReason",
                    )
                    Toast.makeText(context, backupStatus.orEmpty(), Toast.LENGTH_LONG).show()
                }
        }
    }
    val scopeSyncCoordinator = remember(context) { ScopeSyncCoordinator.get(context) }
    val scopeSyncSnapshot by scopeSyncCoordinator.snapshot.collectAsState()
    val xposedSnapshot by xposedStatusRepository.snapshot.collectAsState()
    val nonRootSnapshot by nonRootStatusRepository.snapshot.collectAsState()
    val nonRootHealthSnapshot by nonRootStatusRepository.healthSnapshot.collectAsState()
    val shizukuRepository = remember(context) { ShizukuExecutionRepository.get(context) }
    var biometricRecoveryManager by remember(context) { mutableStateOf<BiometricRecoveryManager?>(null) }
    LaunchedEffect(context) {
        val initialized = withContext(Dispatchers.IO) { runCatching { BiometricRecoveryManager(context.applicationContext) } }
        initialized.onSuccess { biometricRecoveryManager = it }.onFailure {
            Toast.makeText(context, localizedText(context, "生物识别初始化失败，可继续使用 PIN", "Biometric initialization failed. PIN is still available."), Toast.LENGTH_LONG).show()
        }
    }
    val shizukuState by shizukuRepository.state.collectAsState()
    val appPackages = remember(apps) { apps.map(InstalledApp::packageName) }
    val rules = remember(appPackages) {
        mutableStateMapOf<String, AppRule>().also { map ->
            map.putAll(initialRules)
        }
    }
    LaunchedEffect(Unit) {
        if (BuildConfig.MODERN_XPOSED_ENABLED) {
            scopeSyncCoordinator.initialize()
        }
    }
    LaunchedEffect(appPackages) {
        if (BuildConfig.MODERN_XPOSED_ENABLED) {
            scopeSyncCoordinator.notifyConfigurationChanged()
        }
    }
    var search by remember { mutableStateOf("") }
    var onlyEnabled by remember { mutableStateOf(false) }
    var showSystemApps by remember {
        mutableStateOf(
            context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                .getBoolean("show_system_apps", false),
        )
    }
    var groups by remember { mutableStateOf(initialGroups) }
    // Save identifiers and non-secret drafts. The manager unlock session is always obtained separately.
    val editorDrafts = rememberSaveableStateHolder()
    var editingAppPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var editingAppVersion by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingAppGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    val editingApp = apps.firstOrNull { it.packageName == editingAppPackage }
    fun editApp(app: InstalledApp?) {
        editingAppPackage?.let { editorDrafts.removeState("app:$it") }
        editingAppPackage = app?.packageName
        editingAppVersion = app?.let { rules[it.packageName]?.version }
        editingAppGroupId = app?.let { target ->
            groups.firstOrNull { target.packageName in it.packageNames }?.id
        }
    }
    var editingGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingGroupVersion by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingNewGroup by rememberSaveable { mutableStateOf(false) }
    val editingGroup = editingGroupId?.let { id ->
        if (editingNewGroup) AppGroup(id = id, name = localizedText(context, "新分组", "New group"))
        else groups.firstOrNull { it.id == id }
    }
    fun editGroup(group: AppGroup?) {
        editingGroupId?.let { editorDrafts.removeState("group:$it") }
        editingGroupId = group?.id
        editingGroupVersion = group?.version
        editingNewGroup = group != null && groups.none { it.id == group.id }
    }
    val editorRouteConflict =
        (editingAppPackage != null && (editingApp == null ||
            editingApp?.let { rules[it.packageName]?.version } != editingAppVersion ||
            editingApp?.let { target -> groups.firstOrNull { target.packageName in it.packageNames }?.id } != editingAppGroupId)) ||
        (editingGroupId != null && (editingGroup == null || editingGroup.version != editingGroupVersion ||
            (editingNewGroup && groups.any { it.id == editingGroupId })))
    LaunchedEffect(editorRouteConflict) {
        if (editorRouteConflict) {
            editApp(null)
            editGroup(null)
            Toast.makeText(context, localizedText(context,
                "规则已变化，未恢复未保存的草稿，请重新打开编辑页",
                "Rules changed. Your unsaved draft was discarded. Reopen the editor."),
                Toast.LENGTH_LONG).show()
        }
    }
    var showLogs by remember { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var settingsCategory by rememberSaveable { mutableIntStateOf(1) }
    var settingsDraftRevision by rememberSaveable { mutableIntStateOf(0) }
    var showAbout by remember { mutableStateOf(false) }
    var showFeedbackOptions by remember { mutableStateOf(false) }
    var showFeedbackPreview by remember { mutableStateOf(false) }
    var feedbackDraft by remember { mutableStateOf<FeedbackSender.Draft?>(null) }
    var showDonation by rememberSaveable { mutableStateOf(false) }
    var donationOpenedFromPrompt by rememberSaveable { mutableStateOf(false) }
    var showGithubStarPrompt by rememberSaveable { mutableStateOf(false) }
    var showWebDav by remember { mutableStateOf(false) }
    var showWeeklyReport by remember { mutableStateOf(false) }
    var showPomodoro by remember { mutableStateOf(false) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateResult by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var pendingAutomaticUpdate by remember {
        mutableStateOf<UpdateCheckResult.Available?>(null)
    }
    var selectedSection by rememberSaveable {
        mutableStateOf(if (openStatisticsFromIntent) MainSection.STATS else MainSection.HOME)
    }
    LaunchedEffect(openStatisticsFromIntent) {
        if (openStatisticsFromIntent) selectedSection = MainSection.STATS
    }

    var ruleWriteBusy by remember { mutableStateOf(false) }
    var ruleWriteError by remember(editingApp?.packageName, editingGroup?.id) { mutableStateOf<String?>(null) }
    var scopeReminderPackages by remember { mutableStateOf<Set<String>>(emptySet()) }
    var scopeRequestInProgress by remember { mutableStateOf(false) }
    var usageRevision by remember { mutableIntStateOf(0) }
    var appResumeRevision by remember { mutableIntStateOf(0) }
    var showFeatureIntro by rememberSaveable {
        mutableStateOf(
            !context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                .getBoolean(FEATURE_INTRO_DISABLED_KEY, false),
        )
    }
    var showBetaInvite by rememberSaveable {
        val preferences = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
        mutableStateOf(
            VersionAnnouncementPolicy.shouldShow(
                currentVersionCode = BuildConfig.VERSION_CODE,
                lastAcknowledgedVersionCode = preferences.getInt(
                    BETA_INVITE_LAST_VERSION_KEY,
                    -1,
                ),
            ),
        )
    }
    var showSetupGuide by remember { mutableStateOf(false) }
    var showNonRootRepairPrompt by rememberSaveable { mutableStateOf(false) }
    var currentPermissionPromptSignature by rememberSaveable { mutableStateOf("") }
    var suppressCurrentPermissionIssue by rememberSaveable { mutableStateOf(false) }
    var showDonationPrompt by rememberSaveable { mutableStateOf(false) }
    var childLockRevision by remember { mutableIntStateOf(0) }
    val childLockSnapshot = remember(childLockRevision) { childLockRepository.snapshot() }
    // T07：全局意图为开启但私有 PIN 记录缺失时进入阻断态；保护仍按“已开启”处理（失败关闭）。
    val childLockStateInconsistent = remember(childLockRevision) {
        ChildLockIntegrity.isInconsistent(
            persistedIntentEnabled = repository.getGlobalSettings().childLockEnabled,
            lockConfigured = childLockRepository.isEnabled(),
        )
    }
    val childLockProtectionActive = childLockSnapshot.enabled || childLockStateInconsistent
    val childLockCredentialAvailable = remember {
        DeviceCredentialGate.canAuthenticate(context)
    }
    var managerUnlocked by remember { mutableStateOf(false) }
    var managerBackgroundAtElapsed by remember { mutableStateOf<Long?>(null) }
    var showManagerPinPrompt by remember { mutableStateOf(false) }
    // 状态异常时一进管理端就把“重建 PIN”提示摆出来，避免家长只看到被阻断的入口却不知道原因。
    // 键为布尔值：用户取消后不会再自动弹出，只有再次点击受保护入口时才重新出现。
    LaunchedEffect(childLockStateInconsistent) {
        if (childLockStateInconsistent) showManagerPinPrompt = true
    }
    var showChildPinSetup by remember { mutableStateOf(false) }
    var childPinSaveInProgress by remember { mutableStateOf(false) }
    var pendingChildLockAction by remember { mutableStateOf<String?>(null) }
    var pendingProtectedAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    // The switch authorization belongs to one foreground request and is never saveable.
    var pendingAppDisable by remember { mutableStateOf<PersonalRuleDisableRequest?>(null) }
    fun cancelAppDisable(expected: PersonalRuleDisableRequest? = pendingAppDisable) {
        expected?.cancel()
        if (pendingAppDisable === expected) pendingAppDisable = null
    }
    val prepareFeedback: suspend () -> Unit = {
        withContext(Dispatchers.IO) { FeedbackSender.prepare(context, diagnosticsRepository) }
            .onSuccess { draft ->
                feedbackDraft = draft
                showFeedbackOptions = false
                showLogs = false
                showFeedbackPreview = true
            }
            .onFailure { error ->
                showFeedbackOptions = false
                diagnosticsRepository.append(
                    level = "WARN",
                    packageName = context.packageName,
                    event = "FEEDBACK_DRAFT_FAILED",
                    message = error.javaClass.simpleName,
                )
                Toast.makeText(
                    context,
                    localizedText(context, "无法准备诊断日志，请稍后重试", "Unable to prepare diagnostic logs. Try again."),
                    Toast.LENGTH_LONG,
                ).show()
            }
        Unit
    }

    // T07：重建 PIN 前的设备凭据闸门；验证不了只提示“需联系设备管理员”，不提供无凭据通道。
    val requestChildLockRebuild: (String) -> Unit = rebuild@{ source ->
        val activity = context as? FragmentActivity
        if (activity == null || !childLockCredentialAvailable) {
            diagnosticsRepository.append(
                "WARN",
                context.packageName,
                "CHILD_LOCK_REBUILD_AUTH",
                "source=$source,decision=${ChildLockRebuildPolicy.Decision.DENIED_NO_CREDENTIAL.name}",
            )
            Toast.makeText(
                context,
                context.getString(R.string.child_lock_rebuild_unavailable),
                Toast.LENGTH_LONG,
            ).show()
            return@rebuild
        }
        DeviceCredentialGate.authenticate(
            activity,
            context.getString(R.string.child_lock_credential_title),
            context.getString(R.string.child_lock_credential_subtitle),
        ) { result ->
            val decision = ChildLockRebuildPolicy.decide(result)
            diagnosticsRepository.append(
                if (decision == ChildLockRebuildPolicy.Decision.ALLOWED) "INFO" else "WARN",
                context.packageName,
                "CHILD_LOCK_REBUILD_AUTH",
                "source=$source,decision=${decision.name}",
            )
            if (decision == ChildLockRebuildPolicy.Decision.ALLOWED) {
                showManagerPinPrompt = false
                pendingProtectedAction = null
                pendingChildLockAction = "rebuild_setup"
                showChildPinSetup = true
            }
        }
    }

    LaunchedEffect(mainEntryRevision) {
        if (mainEntryRevision <= 0L) return@LaunchedEffect
        val uiPreferences = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
        val nowMillis = System.currentTimeMillis()
        val settings = repository.getGlobalSettings()
        val lastCheckAtMillis = uiPreferences.getLong(AUTOMATIC_UPDATE_LAST_CHECK_AT_KEY, 0L)
        val checkFailures = uiPreferences.getInt(AUTOMATIC_UPDATE_FAILURE_COUNT_KEY, 0)
        if (
            AutomaticUpdatePolicy.shouldCheck(
                enabled = settings.automaticUpdateCheckEnabled,
                nowMillis = nowMillis,
                lastCheckAtMillis = lastCheckAtMillis,
                consecutiveFailures = checkFailures,
            ) && (com.liuml.apptimelimiter.update.MainEntryUpdatePolicy.claim(mainEntryRevision) || UpdateChecker.isChecking())
        ) {
            android.util.Log.i("TimeStopUpdate", "main_entry=$mainEntryRevision")
            val result = kotlinx.coroutines.suspendCancellableCoroutine<UpdateCheckResult> { continuation ->
                UpdateChecker.check(context) { value ->
                    if (continuation.isActive) continuation.resumeWith(Result.success(value))
                }
            }
                // 无论成功还是失败都记录本次尝试时间：失败时由 AutomaticUpdatePolicy 退避重试，
                // 成功时进入 24 小时静默期。
                uiPreferences.edit()
                    .putLong(AUTOMATIC_UPDATE_LAST_CHECK_AT_KEY, System.currentTimeMillis())
                    .putInt(
                        AUTOMATIC_UPDATE_FAILURE_COUNT_KEY,
                        if (result is UpdateCheckResult.Error) checkFailures + 1 else 0,
                    )
                    .apply()
                if (result is UpdateCheckResult.Available) {
                    if (checkingUpdate || updateResult != null) return@LaunchedEffect
                    val promptNow = System.currentTimeMillis()
                    if (
                        AutomaticUpdatePolicy.shouldPrompt(
                            releaseVersion = result.release.version,
                            nowMillis = promptNow,
                            lastPromptedVersion = uiPreferences.getString(
                                AUTOMATIC_UPDATE_LAST_PROMPT_VERSION_KEY,
                                null,
                            ),
                            lastPromptedAtMillis = uiPreferences.getLong(
                                AUTOMATIC_UPDATE_LAST_PROMPT_AT_KEY,
                                0L,
                            ),
                        )
                    ) {
                        pendingAutomaticUpdate = result
                    }
                }
        }
    }

    val anotherDialogVisible =
        editingApp != null ||
            editingGroup != null ||
            showLogs ||
            showSettings ||
            showAbout ||
            showFeedbackOptions ||
            showDonation ||
            showGithubStarPrompt ||
            showWebDav ||
            checkingUpdate ||
            updateResult != null ||
            scopeReminderPackages.isNotEmpty() ||
            showFeatureIntro ||
            showBetaInvite ||
            showSetupGuide ||
            showNonRootRepairPrompt ||
            showDonationPrompt ||
            showManagerPinPrompt ||
            pendingAppDisable != null ||
            showChildPinSetup ||
            backupPreview != null ||
            showMissingBackupRules ||
            pendingMissingBackupRuleDelete != null
    LaunchedEffect(pendingAutomaticUpdate, anotherDialogVisible) {
        val available = pendingAutomaticUpdate ?: return@LaunchedEffect
        if (anotherDialogVisible) return@LaunchedEffect
        val promptedAt = System.currentTimeMillis()
        context.getSharedPreferences("ui", Context.MODE_PRIVATE)
            .edit()
            .putString(AUTOMATIC_UPDATE_LAST_PROMPT_VERSION_KEY, available.release.version)
            .putLong(AUTOMATIC_UPDATE_LAST_PROMPT_AT_KEY, promptedAt)
            .apply()
        pendingAutomaticUpdate = null
        updateResult = available
    }

    val groupByPackage = remember(groups) {
        groups.flatMap { group -> group.packageNames.map { it to group } }
            .toMap()
    }
    val appByPackage = remember(apps) { apps.associateBy(InstalledApp::packageName) }
    val activeGroupPackages = remember(groups) {
        groups.filter(AppGroup::enabled)
            .flatMapTo(mutableSetOf(), AppGroup::packageNames)
    }
    val selectableApps = remember(apps, showSystemApps) {
        if (showSystemApps) apps else apps.filterNot(InstalledApp::isSystemApp)
    }
    val visibleApps = remember(
        apps,
        search,
        onlyEnabled,
        showSystemApps,
        rules.toMap(),
        groupByPackage,
        activeGroupPackages,
    ) {
        apps.filter { app ->
            (showSystemApps || !app.isSystemApp) &&
            (!onlyEnabled || rules[app.packageName]?.let {
                app.packageName !in groupByPackage &&
                    it.enabled
            } == true || app.packageName in activeGroupPackages) &&
                (search.isBlank() || app.label.contains(search, true) || app.packageName.contains(search, true))
        }.sortedWith(
            compareByDescending<InstalledApp> {
                rules[it.packageName]?.let { rule ->
                    it.packageName !in groupByPackage &&
                        rule.enabled
                } == true || it.packageName in activeGroupPackages
            }
                .thenBy { it.label.lowercase() },
        )
    }
    val enabledPackages = remember(rules.toMap(), groupByPackage, activeGroupPackages) {
        rules.values.filter {
            it.packageName !in groupByPackage &&
                it.enabled
        }
            .map(AppRule::packageName)
            .toSet() + activeGroupPackages
    }
    val pomodoroManagedApps = remember(apps, enabledPackages) {
        val installed = apps.associateBy(InstalledApp::packageName)
        enabledPackages.sorted().map { packageName ->
            installed[packageName] ?: InstalledApp(packageName, packageName, false)
        }
    }
    val hookFeaturePackages = remember(rules.toMap(), groupByPackage, activeGroupPackages) {
        rules.values.filter {
            it.packageName !in groupByPackage &&
                it.enabled
        }
            .map(AppRule::packageName)
            .toSet() + activeGroupPackages
    }
    val statsEnabled = remember(usageRevision) {
        repository.getGlobalSettings().usageStatsEnabled
    }
    val usageAccessGranted = remember(usageRevision) {
        deviceUsageStatsRepository.hasUsageAccess()
    }
    val allLaunchablePackages = remember(apps) { apps.map(InstalledApp::packageName).toSet() }
    val systemPackages = remember(apps) {
        apps.filter(InstalledApp::isSystemApp).mapTo(mutableSetOf(), InstalledApp::packageName)
    }
    val statisticsApps = remember(apps, showSystemApps) {
        if (showSystemApps) apps else apps.filterNot(InstalledApp::isSystemApp)
    }
    val statisticsPackages = remember(statisticsApps) {
        statisticsApps.mapTo(mutableSetOf(), InstalledApp::packageName)
    }
    val groupPackages = remember(groups) { groups.flatMapTo(mutableSetOf(), AppGroup::packageNames) }
    var hookSummaries by remember { mutableStateOf(emptyList<AppUsageSummary>()) }
    LaunchedEffect(allLaunchablePackages, usageRevision) {
        val requestedPackages = allLaunchablePackages.toSet()
        hookSummaries = withContext(Dispatchers.IO) {
            usageStatsRepository.summariesToday(requestedPackages)
        }
    }
    val systemTrackedPackages = remember(statisticsPackages, groupPackages, statsEnabled) {
        if (statsEnabled) statisticsPackages else groupPackages
    }
    var systemUsageSnapshot by remember { mutableStateOf(CalculatedUsageSnapshot()) }
    val systemSummaries = systemUsageSnapshot.summaries
    LaunchedEffect(systemTrackedPackages, usageRevision, usageAccessGranted) {
        systemUsageSnapshot = if (usageAccessGranted && systemTrackedPackages.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                deviceUsageStatsRepository.todayUsageSnapshot(systemTrackedPackages)
            }
        } else {
            CalculatedUsageSnapshot()
        }
    }
    var statisticsTodaySystem by remember { mutableStateOf(CalculatedUsageSnapshot()) }
    LaunchedEffect(statisticsPackages, usageRevision, usageAccessGranted, statsEnabled) {
        statisticsTodaySystem = if (statsEnabled && usageAccessGranted && statisticsPackages.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                deviceUsageStatsRepository.statisticsSnapshot(statisticsPackages, LocalDate.now())
            }
        } else {
            CalculatedUsageSnapshot()
        }
    }
    val todaySummaries = remember(
        statisticsApps,
        hookSummaries,
        statisticsTodaySystem,
        usageAccessGranted,
        statsEnabled,
    ) {
        if (!statsEnabled) return@remember emptyList()
        mergeUsageSummaries(statisticsApps, hookSummaries, statisticsTodaySystem, usageAccessGranted)
    }
    val todayTotal = remember(todaySummaries, statisticsTodaySystem, usageAccessGranted, usageRevision) {
        UsageSummaryMergePolicy.describeTotal(
            appDurationsMillis = todaySummaries.map(AppUsageSummary::durationMillis),
            systemSnapshot = statisticsTodaySystem,
            usageAccessGranted = usageAccessGranted,
            maximumDayDurationMillis = elapsedTodayMillis(),
        )
    }
    val todayTotalMillis = todayTotal.displayedMillis
    var statisticsDateText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val statisticsDate = remember(statisticsDateText) {
        runCatching { LocalDate.parse(statisticsDateText) }.getOrElse { LocalDate.now() }
    }
    var statisticsSummaries by remember { mutableStateOf(todaySummaries) }
    var statisticsTotalMillis by remember { mutableLongStateOf(todayTotalMillis) }
    var statisticsTotalSource by remember { mutableStateOf<StatisticsTotalSource?>(todayTotal.source) }
    var statisticsClearInProgress by remember { mutableStateOf(false) }
    var statisticsLoading by remember { mutableStateOf(false) }
    var statisticsError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(
        statisticsDate,
        statisticsApps,
        statisticsPackages,
        usageRevision,
        statsEnabled,
        usageAccessGranted,
        todaySummaries,
        todayTotal,
    ) {
        if (statisticsDate == LocalDate.now()) {
            statisticsSummaries = todaySummaries
            statisticsTotalMillis = todayTotalMillis
            statisticsTotalSource = todayTotal.source
            statisticsLoading = false
            statisticsError = null
        } else if (!statsEnabled) {
            statisticsSummaries = emptyList()
            statisticsTotalMillis = 0L
            statisticsTotalSource = null
            statisticsLoading = false
            statisticsError = null
        } else {
            statisticsLoading = true
            val date = statisticsDate
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val hook = usageStatsRepository.summariesForDay(statisticsPackages, date)
                    val system = if (usageAccessGranted) {
                        deviceUsageStatsRepository.statisticsSnapshot(statisticsPackages, date)
                    } else {
                        CalculatedUsageSnapshot()
                    }
                    val merged = mergeUsageSummaries(statisticsApps, hook, system, usageAccessGranted)
                    val total = UsageSummaryMergePolicy.describeTotal(
                        appDurationsMillis = merged.map(AppUsageSummary::durationMillis),
                        systemSnapshot = system,
                        usageAccessGranted = usageAccessGranted,
                        maximumDayDurationMillis = 24L * 60L * 60L * 1000L,
                    )
                    merged to total
                }
            }
            result.onSuccess { (loadedSummaries, loadedTotal) ->
                statisticsSummaries = loadedSummaries
                statisticsTotalMillis = loadedTotal.displayedMillis
                statisticsTotalSource = loadedTotal.source
                statisticsError = null
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                statisticsError = error.javaClass.simpleName
            }
            statisticsLoading = false
        }
    }
    var groupControlDurations by remember { mutableStateOf(emptyMap<String, Long>()) }
    LaunchedEffect(groupPackages, usageRevision) {
        groupControlDurations = withContext(Dispatchers.IO) {
            runCatching { usageStatsRepository.recordedDurationsForDay(groupPackages, LocalDate.now()) }
                .getOrDefault(emptyMap())
        }
    }
    val groupUsageById = remember(groups, groupControlDurations, systemSummaries) {
        val systemDurations = systemSummaries.mapValues { it.value.durationMillis }
        groups.associate { group ->
            group.id to GroupUsagePolicy.coverage(group.packageNames, systemDurations, groupControlDurations)
        }
    }
    val hookVersionByPackage = remember(hookSummaries) {
        hookSummaries.associate { it.packageName to it.hookVersionCode }
    }
    val hookSummaryByPackage = remember(hookSummaries) {
        hookSummaries.associateBy(AppUsageSummary::packageName)
    }
    val hookStatusPackages = remember(allLaunchablePackages, hookFeaturePackages) {
        allLaunchablePackages + hookFeaturePackages
    }
    val hookStatusByPackage = remember(
        hookStatusPackages,
        hookVersionByPackage,
        xposedSnapshot,
    ) {
        hookStatusPackages.associateWith { packageName ->
            XposedStatusPolicy.resolve(
                packageName = packageName,
                snapshot = xposedSnapshot,
                legacyHookVersionCode = hookVersionByPackage[packageName] ?: 0,
                currentVersionCode = BuildConfig.VERSION_CODE,
            )
        }
    }
    val currentSettings = remember(usageRevision) { repository.getGlobalSettings() }
    val nonRootModeEnabled = currentSettings.protectionMode.usesNonRoot
    val shizukuRepairCapability = remember(shizukuState, usageRevision) {
        shizukuRepository.repairCapabilityState()
    }
    val targetProtectionStatuses = remember(
        enabledPackages,
        hookStatusByPackage,
        hookSummaryByPackage,
        xposedSnapshot,
        nonRootSnapshot,
        shizukuState,
        shizukuRepairCapability,
        currentSettings.protectionMode,
        currentSettings.protectionModeGeneration,
    ) {
        enabledPackages.map { packageName ->
            val summary = hookSummaryByPackage[packageName]
            ProtectionStatusPolicy.resolveTarget(
                TargetProtectionInput(
                    packageName = packageName,
                    hasSavedRule = true,
                    frameworkConnected = xposedSnapshot.connected && !xposedSnapshot.stale,
                    managedHookState = hookStatusByPackage[packageName]
                        ?: ManagedAppHookState.COMPATIBILITY_PENDING,
                    hookVersionCode = summary?.hookVersionCode ?: 0,
                    hookModeGeneration = summary?.hookModeGeneration ?: 0L,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    selectedMode = currentSettings.protectionMode,
                    selectedModeGeneration = currentSettings.protectionModeGeneration,
                    accessibilityEnabled = nonRootSnapshot.accessibilityEnabled,
                    accessibilityConfigured = nonRootSnapshot.accessibilityConfigured,
                    usageAccessGranted = nonRootSnapshot.usageAccessGranted,
                    shizukuState = if (
                        currentSettings.accessibilityForceStopEnhancement ==
                            ForceStopEnhancement.SHIZUKU
                    ) {
                        shizukuState
                    } else {
                        shizukuRepairCapability
                    },
                ),
            )
        }
    }
    val xposedDiagnosticStatuses = remember(
        enabledPackages,
        hookStatusByPackage,
        hookSummaryByPackage,
        xposedSnapshot,
        currentSettings.protectionModeGeneration,
    ) {
        enabledPackages.map { packageName ->
            val summary = hookSummaryByPackage[packageName]
            ProtectionStatusPolicy.resolveTarget(
                TargetProtectionInput(
                    packageName = packageName,
                    hasSavedRule = true,
                    frameworkConnected = xposedSnapshot.connected && !xposedSnapshot.stale,
                    managedHookState = hookStatusByPackage[packageName]
                        ?: ManagedAppHookState.COMPATIBILITY_PENDING,
                    hookVersionCode = summary?.hookVersionCode ?: 0,
                    hookModeGeneration = summary?.hookModeGeneration ?: 0L,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    selectedMode = ProtectionMode.XPOSED,
                    selectedModeGeneration = currentSettings.protectionModeGeneration,
                    accessibilityEnabled = false,
                    usageAccessGranted = false,
                    shizukuState = ShizukuExecutionState.DISABLED,
                ),
            )
        }
    }
    val xposedDiagnosticByPackage = remember(xposedDiagnosticStatuses) {
        xposedDiagnosticStatuses.associateBy(TargetProtectionStatus::packageName)
    }
    val protectionOverview = remember(
        currentSettings.protectionMode,
        targetProtectionStatuses,
    ) {
        ProtectionStatusPolicy.overview(
            currentSettings.protectionMode,
            targetProtectionStatuses,
        )
    }
    val protectionPresentation = remember(
        currentSettings.protectionMode,
        targetProtectionStatuses,
        xposedDiagnosticStatuses,
        nonRootSnapshot.accessibilityRuntimeState,
        nonRootSnapshot.usageAccessGranted,
        shizukuState,
    ) {
        ProtectionPresentationPolicy.resolve(
            selectedMode = currentSettings.protectionMode,
            targets = if (currentSettings.protectionMode == ProtectionMode.XPOSED) {
                xposedDiagnosticStatuses
            } else {
                targetProtectionStatuses
            },
            accessibilityState = nonRootSnapshot.accessibilityRuntimeState,
            usageAccessGranted = nonRootSnapshot.usageAccessGranted,
            shizukuState = shizukuState,
            accessibilityEnhancement = currentSettings.accessibilityForceStopEnhancement,
        )
    }
    val xposedSettingsAvailable = remember(
        xposedSnapshot.connected,
        hookVersionByPackage,
    ) {
        xposedSnapshot.connected || hookVersionByPackage.values.any { it > 0 }
    }
    val nonRootPermissionIssues = remember(
        nonRootSnapshot.accessibilityRuntimeState,
        nonRootSnapshot.usageAccessGranted,
        shizukuState,
        usageRevision,
        currentSettings.protectionMode,
    ) {
        NonRootPermissionPolicy.issues(
            nonRootEnabled = currentSettings.protectionMode.usesNonRoot,
            accessibilityState = nonRootSnapshot.accessibilityRuntimeState,
            usageAccessGranted = nonRootSnapshot.usageAccessGranted,
            shizukuSelected = currentSettings.accessibilityForceStopEnhancement ==
                ForceStopEnhancement.SHIZUKU,
            shizukuState = shizukuState,
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    usageRevision++
                    appResumeRevision++
                    if (!ManagerUnlockSessionPolicy.remainsUnlocked(
                            managerUnlocked,
                            managerBackgroundAtElapsed,
                            android.os.SystemClock.elapsedRealtime(),
                        )
                    ) {
                        managerUnlocked = false
                    }
                    managerBackgroundAtElapsed = null
                }
                Lifecycle.Event.ON_PAUSE -> cancelAppDisable()
                Lifecycle.Event.ON_STOP -> {
                    cancelAppDisable()
                    managerBackgroundAtElapsed = android.os.SystemClock.elapsedRealtime()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            cancelAppDisable()
        }
    }
    LaunchedEffect(selectedSection, appPackages) {
        val request = pendingAppDisable ?: return@LaunchedEffect
        if (selectedSection != MainSection.APPS || request.target.packageName !in appPackages) {
            cancelAppDisable(request)
        }
    }
    fun submitAppDisable(request: PersonalRuleDisableRequest) {
        if (pendingAppDisable !== request || ruleWriteBusy ||
            !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) {
            cancelAppDisable(request)
            return
        }
        ruleWriteBusy = true
        screenScope.launch {
            try {
                val packageName = request.target.packageName
                val (result, reloaded) = withContext(Dispatchers.IO) {
                    val result = runCatching {
                        repository.disablePersonalRule(request, childLockRepository::isEnabled)
                    }.getOrDefault(RuleRepository.PersonalDisableResult.FAILED)
                    val reloaded = when (result) {
                        RuleRepository.PersonalDisableResult.APPLIED,
                        RuleRepository.PersonalDisableResult.STALE -> runCatching { repository.getRule(packageName) }.getOrNull()
                        else -> null
                    }
                    if (result == RuleRepository.PersonalDisableResult.APPLIED) {
                        runCatching {
                            if (repository.getGlobalSettings().diagnosticsEnabled) {
                                diagnosticsRepository.append("INFO", packageName, "RULE_SAVED", "规则已停用")
                            }
                            scopeSyncCoordinator.notifyConfigurationChanged()
                        }
                    }
                    result to reloaded
                }
                if (reloaded != null && packageName in appPackages) {
                    rules[packageName] = reloaded
                    usageRevision++
                }
                val error = when (result) {
                    RuleRepository.PersonalDisableResult.APPLIED ->
                        if (reloaded != null) null else context.getString(
                            R.string.editor_change_not_synced, context.getString(R.string.editor_action_disable_rule),
                        )
                    RuleRepository.PersonalDisableResult.STALE -> localizedText(context,
                        "规则或分组已变化，请重新确认", "The rule or group changed. Confirm again.")
                    RuleRepository.PersonalDisableResult.CANCELLED -> null
                    RuleRepository.PersonalDisableResult.FAILED -> context.getString(
                        R.string.editor_change_not_persisted, context.getString(R.string.editor_action_disable_rule),
                    )
                }
                if (error != null) Toast.makeText(context, error, Toast.LENGTH_LONG).show()
            } finally {
                cancelAppDisable(request)
                ruleWriteBusy = false
            }
        }
    }
    val sensitiveManagerScreenOpen = showSettings || editingApp != null || editingGroup != null ||
        backupPreview != null || showWebDav
    val canShowSupportPrompt = selectedSection == MainSection.HOME && !anotherDialogVisible &&
        pendingAutomaticUpdate == null
    LaunchedEffect(appResumeRevision, canShowSupportPrompt) {
        if (!canShowSupportPrompt) return@LaunchedEffect
        delay(1_500L)
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastVersion = prefs.getInt(DONATION_PROMPT_LAST_VERSION_KEY, -1)
        val lastPromptAt = prefs.getLong(DONATION_PROMPT_LAST_SHOWN_AT_KEY, 0L)
        val lastDrawAt = prefs.getLong(DONATION_PROMPT_LAST_DRAW_AT_KEY, 0L)
        val versionPrompt = lastVersion in 1 until BuildConfig.VERSION_CODE ||
            (lastVersion == -1 && runCatching {
                @Suppress("DEPRECATION")
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                info.lastUpdateTime > info.firstInstallTime
            }.getOrDefault(false))
        val randomEligible = !versionPrompt &&
            com.liuml.apptimelimiter.core.SupportPromptPolicy.canDraw(now, lastPromptAt, lastDrawAt)
        val shouldShow = versionPrompt || (randomEligible && kotlin.random.Random.nextInt(10) == 0)
        val edit = prefs.edit()
        if (lastVersion != BuildConfig.VERSION_CODE) {
            edit.putInt(DONATION_PROMPT_LAST_VERSION_KEY, BuildConfig.VERSION_CODE)
        }
        if (shouldShow || lastPromptAt == 0L) edit.putLong(DONATION_PROMPT_LAST_SHOWN_AT_KEY, now)
        if (randomEligible) edit.putLong(DONATION_PROMPT_LAST_DRAW_AT_KEY, now)
        edit.apply()
        showDonationPrompt = shouldShow
    }
    LaunchedEffect(sensitiveManagerScreenOpen, childLockProtectionActive, managerUnlocked) {
        if (sensitiveManagerScreenOpen && childLockProtectionActive && !managerUnlocked) {
            showManagerPinPrompt = true
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val nextMidnight = LocalDate.now()
                .plusDays(1)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
            delay((nextMidnight - System.currentTimeMillis() + 250L).coerceAtLeast(1_000L))
            usageRevision++
        }
    }
    LaunchedEffect(
        nonRootPermissionIssues,
        appResumeRevision,
        enabledPackages,
        currentSettings.protectionMode,
    ) {
        val reconnectGraceMillis = PermissionRepairPromptPolicy.initialDelayMillis(
            nonRootPermissionIssues,
        )
        if (reconnectGraceMillis > 0L) delay(reconnectGraceMillis)
        val uiPrefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
        val decision = PermissionRepairPromptPolicy.decide(
            mode = currentSettings.protectionMode,
            targetCount = enabledPackages.size,
            issues = nonRootPermissionIssues,
            suppressedSignatures = uiPrefs.getStringSet(
                NON_ROOT_REPAIR_SUPPRESSED_SIGNATURES_KEY,
                emptySet(),
            ).orEmpty(),
            lastShownSignature = uiPrefs.getString(
                NON_ROOT_REPAIR_LAST_SHOWN_SIGNATURE_KEY,
                null,
            ),
            lastShownAtMillis = uiPrefs.getLong(
                NON_ROOT_REPAIR_LAST_SHOWN_AT_KEY,
                0L,
            ),
            nowMillis = System.currentTimeMillis(),
        )
        if (
            showNonRootRepairPrompt &&
            currentPermissionPromptSignature == decision.signature &&
            nonRootPermissionIssues.isNotEmpty()
        ) {
            return@LaunchedEffect
        }
        showNonRootRepairPrompt = decision.shouldShow
        if (decision.shouldShow) {
            currentPermissionPromptSignature = decision.signature
            suppressCurrentPermissionIssue = false
            // T38：只是提示节流记录；丢失不改变任何管控判定，只让修复提示再出现一次，故用 apply()。
            uiPrefs.edit()
                .putString(NON_ROOT_REPAIR_LAST_SHOWN_SIGNATURE_KEY, decision.signature)
                .putLong(NON_ROOT_REPAIR_LAST_SHOWN_AT_KEY, System.currentTimeMillis())
                .apply()
            if (currentSettings.diagnosticsEnabled) {
                diagnosticsRepository.append(
                    "INFO",
                    context.packageName,
                    "PERMISSION_REPAIR_PROMPT_SHOWN",
                    "signature=${decision.signature}",
                )
            }
        } else if (nonRootPermissionIssues.isEmpty()) {
            currentPermissionPromptSignature = ""
        } else if (currentSettings.diagnosticsEnabled) {
            diagnosticsRepository.appendRateLimited(
                level = "INFO",
                packageName = context.packageName,
                event = "PERMISSION_REPAIR_PROMPT_SUPPRESSED",
                stateSignature = decision.signature + ':' + decision.reason.name,
                message = "signature=${decision.signature}, reason=${decision.reason}",
                windowMillis = 60_000L,
            )
        }
    }
    LaunchedEffect(nonRootModeEnabled) {
        if (nonRootModeEnabled) {
            scopeReminderPackages = emptySet()
        }
    }
    LaunchedEffect(protectionOverview, targetProtectionStatuses) {
        if (protectionOverview.issueCount <= 0 || !currentSettings.diagnosticsEnabled) {
            return@LaunchedEffect
        }
        val signature = buildString {
            append(currentSettings.protectionMode.name)
            append(':')
            append(currentSettings.protectionModeGeneration)
            targetProtectionStatuses.filter { it.health != ProtectionHealth.HEALTHY }
                .sortedBy(TargetProtectionStatus::packageName)
                .forEach {
                    append('|')
                    append(it.packageName)
                    append(':')
                    append(it.message.name)
                }
        }
        val uiPrefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
        if (uiPrefs.getString(PROTECTION_DEGRADED_SIGNATURE_KEY, null) != signature) {
            uiPrefs.edit().putString(PROTECTION_DEGRADED_SIGNATURE_KEY, signature).apply()
            diagnosticsRepository.append(
                "WARN",
                context.packageName,
                "PROTECTION_STATUS_DEGRADED",
                "mode=${currentSettings.protectionMode} generation=${currentSettings.protectionModeGeneration} issues=${protectionOverview.issueCount}",
            )
        }
    }
    LaunchedEffect(
        xposedSnapshot.capturedAtMillis,
        xposedSnapshot.stale,
        xposedSnapshot.errorMessage,
    ) {
        if (!currentSettings.diagnosticsEnabled) return@LaunchedEffect
        if (xposedSnapshot.capturedAtMillis <= 0L && xposedSnapshot.errorMessage == null) {
            return@LaunchedEffect
        }
        diagnosticsRepository.append(
            level = if (xposedSnapshot.connected) "INFO" else "WARN",
            packageName = context.packageName,
            event = if (xposedSnapshot.connected) {
                "XPOSED_SCOPE_REFRESHED"
            } else {
                "XPOSED_SCOPE_REFRESH_FAILED"
            },
            message = "connected=${xposedSnapshot.connected}, stale=${xposedSnapshot.stale}, " +
                "api=${xposedSnapshot.apiVersion}, scope=${xposedSnapshot.scopePackages.size}, " +
                "error=${xposedSnapshot.errorMessage.orEmpty().take(160)}",
        )
    }
    LaunchedEffect(protectionPresentation, currentSettings.diagnosticsEnabled) {
        if (!currentSettings.diagnosticsEnabled) return@LaunchedEffect
        val signature = buildString {
            append(protectionPresentation.selectedMode)
            append(':')
            append(protectionPresentation.state)
            append(':')
            append(protectionPresentation.explicitIssuePackages.sorted().joinToString(","))
        }
        diagnosticsRepository.appendRateLimited(
            level = if (
                protectionPresentation.severity == ProtectionPresentationSeverity.REPAIR_REQUIRED
            ) {
                "WARN"
            } else {
                "INFO"
            },
            packageName = context.packageName,
            event = "PROTECTION_EFFECTIVE_STATE_CHANGED",
            stateSignature = signature,
            message = "mode=${protectionPresentation.selectedMode}, state=${protectionPresentation.state}, " +
                "severity=${protectionPresentation.severity}, targets=${protectionPresentation.targetCount}, " +
                "issues=${protectionPresentation.explicitIssuePackages.size}",
            windowMillis = 60_000L,
        )
    }
    LaunchedEffect(
        xposedSnapshot.connected,
        xposedSnapshot.stale,
        hookVersionByPackage,
        currentSettings.diagnosticsEnabled,
    ) {
        if (!currentSettings.diagnosticsEnabled) return@LaunchedEffect
        val source = when {
            xposedSnapshot.connected -> "SERVICE"
            hookVersionByPackage.values.any { it >= BuildConfig.VERSION_CODE } -> "HEARTBEAT"
            xposedSnapshot.stale -> "STALE_SERVICE"
            else -> "UNKNOWN"
        }
        diagnosticsRepository.appendRateLimited(
            level = "INFO",
            packageName = context.packageName,
            event = "XPOSED_STATUS_SOURCE_CHANGED",
            stateSignature = source,
            message = "source=$source connected=${xposedSnapshot.connected} stale=${xposedSnapshot.stale}",
            windowMillis = 60_000L,
        )
    }
    LaunchedEffect(selectedSection, statsEnabled, usageAccessGranted) {
        while (
            selectedSection == MainSection.GROUPS ||
            (
                selectedSection == MainSection.STATS &&
                    statsEnabled &&
                    usageAccessGranted
                )
        ) {
            delay(STATS_REFRESH_INTERVAL_MS)
            usageRevision++
        }
    }

    if (showPomodoro) {
        BackHandler { showPomodoro = false }
        PomodoroScreen(repository, pomodoroManagedApps) { showPomodoro = false }
        return@TimeLimiterScreen
    }

    if (showWeeklyReport) {
        WeeklyReportScreen(
            apps = statisticsApps,
            controlledPackages = enabledPackages,
            weekStart = WeeklyReportPolicy.weekStart(LocalDate.now()),
            usageStatsRepository = usageStatsRepository,
            deviceUsageStatsRepository = deviceUsageStatsRepository,
            usageAccessGranted = usageAccessGranted,
            usageRevision = usageRevision,
            onBack = { showWeeklyReport = false },
        )
        return@TimeLimiterScreen
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                Modifier.fillMaxWidth().windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ),
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text(
                            when (selectedSection) {
                                MainSection.HOME -> "时停"
                                MainSection.APPS -> "应用管理"
                                MainSection.GROUPS -> "应用分组"
                                MainSection.STATS -> "使用统计"
                            },
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            when (selectedSection) {
                                MainSection.HOME -> "应用使用时长管控"
                                MainSection.APPS -> "已启用 ${enabledPackages.size} 个应用"
                                MainSection.GROUPS -> "${groups.size} 个应用分组"
                                MainSection.STATS -> "查看所选日期的应用使用情况"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { showSettings = true }) {
                        FunctionIcon("settings", Modifier.size(20.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("设置")
                    }
                }
                XingzhouNavigation(selectedSection) { section ->
                    selectedSection = section
                    usageRevision++
                }
            }
        },
    ) { padding ->
        when (selectedSection) {
            MainSection.HOME -> HomeDashboard(
                modifier = Modifier.fillMaxSize().padding(padding),
                protection = protectionPresentation,
                onOpenProtection = { showSettings = true },
                enabledCount = enabledPackages.size,
                todayTotalMillis = todayTotalMillis,
                statsEnabled = statsEnabled,
                usageAccessGranted = usageAccessGranted,
                onRequestUsageAccess = deviceUsageStatsRepository::openUsageAccessSettings,
                onManageApps = { selectedSection = MainSection.APPS },
                onOpenStats = {
                    usageRevision++
                    selectedSection = MainSection.STATS
                },
                onOpenGuide = { showSetupGuide = true },
                onOpenLogs = { showLogs = true },
                onOpenPomodoro = { showPomodoro = true },
            )

            MainSection.APPS -> PullToRefreshBox(
                isRefreshing = appsRefreshing,
                onRefresh = onRefreshApps,
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                item {
                    TextField(
                        value = search,
                        onValueChange = { search = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("搜索应用或包名") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = onlyEnabled,
                            onClick = { onlyEnabled = !onlyEnabled },
                            label = { Text("仅看已启用") },
                        )
                        FilterChip(
                            selected = showSystemApps,
                            onClick = {
                                showSystemApps = !showSystemApps
                                context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                                    .edit()
                                    .putBoolean("show_system_apps", showSystemApps)
                                    .apply()
                            },
                            label = { Text("显示系统应用") },
                        )
                    }
                }

                items(visibleApps, key = { it.packageName }) { app ->
                    val rule = rules.getValue(app.packageName)
                    val hasEnabledRule = RuleActivationPolicy.hasEffectiveRule(rule, groupByPackage[app.packageName])
                    AppRow(
                        app = app,
                        rule = rule,
                        groupName = groupByPackage[app.packageName]?.let { group ->
                            if (group.enabled) group.name else "${group.name}（已停用）"
                        },
                        hasEnabledRule = hasEnabledRule,
                        protectionBadge = AppRowProtectionStatusPolicy.badge(
                            hasEnabledRule, currentSettings.protectionMode, xposedDiagnosticByPackage[app.packageName],
                        ),
                        onClick = { if (!ruleWriteBusy && pendingAppDisable == null) editApp(app) },
                        onToggle = { enabled ->
                            if (ruleWriteBusy || pendingAppDisable != null) return@AppRow
                            groupByPackage[app.packageName]?.let {
                                editGroup(it)
                                return@AppRow
                            }
                            if (enabled) {
                                editApp(app)
                            } else {
                                if (childLockStateInconsistent) {
                                    // Recovery is a separate operation and cannot authorize this tap.
                                    showManagerPinPrompt = true
                                    return@AppRow
                                }
                                val request = PersonalRuleDisableRequest(
                                    target = repository.personalDisableTarget(app.packageName, rule.version),
                                    requiresPin = childLockProtectionActive,
                                )
                                pendingAppDisable = request
                                if (!request.requiresPin) submitAppDisable(request)
                            }
                        },
                    )
                }
            }
            }

            MainSection.GROUPS -> GroupManagementScreen(
                modifier = Modifier.fillMaxSize().padding(padding),
                groups = groups,
                apps = apps,
                usageByGroupId = groupUsageById,
                onAdd = {
                    if (!ruleWriteBusy) editGroup(AppGroup(
                        id = repository.newGroupId(),
                        name = localizedText(context, "新分组", "New group"),
                    ))
                },
                onEdit = { if (!ruleWriteBusy) editGroup(it) },
            )

            MainSection.STATS -> UsageStatisticsScreen(
                modifier = Modifier.fillMaxSize().padding(padding),
                apps = apps,
                summaries = statisticsSummaries,
                totalMillis = statisticsTotalMillis,
                totalSource = statisticsTotalSource,
                clearInProgress = statisticsClearInProgress,
                selectedDate = statisticsDate,
                loading = statisticsLoading,
                controlledPackages = enabledPackages,
                statsEnabled = statsEnabled,
                usageAccessGranted = usageAccessGranted,
                statisticsError = statisticsError,
                showSystemApps = showSystemApps,
                systemPackages = systemPackages,
                themeColor = themeColor,
                onRequestUsageAccess = deviceUsageStatsRepository::openUsageAccessSettings,
                onOpenWeeklyReport = { showWeeklyReport = true },
                onToggleShowSystemApps = {
                    showSystemApps = !showSystemApps
                    context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean("show_system_apps", showSystemApps)
                        .apply()
                    usageRevision++
                },
                onDateChange = { statisticsDateText = it.toString() },
                onOpenApp = { app -> if (!ruleWriteBusy) editApp(app) },
                onClear = {
                    val clearAction: () -> Unit = clear@{
                        if (statisticsClearInProgress) return@clear
                        statisticsClearInProgress = true
                        screenScope.launch {
                            try {
                                withContext(Dispatchers.IO) { usageStatsRepository.clearDisplayHistory() }
                                usageRevision++
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                Toast.makeText(context, localizedText(context,
                                    "无法确认时停统计是否已清除。请重启时停进程后检查，再决定是否重试。", "Could not confirm whether Time Stop statistics were cleared. Restart the Time Stop process and check before retrying."),
                                    Toast.LENGTH_LONG).show()
                            } finally {
                                statisticsClearInProgress = false
                            }
                        }
                    }
                    if (childLockProtectionActive && !managerUnlocked) {
                        pendingProtectedAction = clearAction
                        showManagerPinPrompt = true
                    } else {
                        clearAction()
                    }
                },
            )
        }
    }

    editingApp?.takeIf { !editorRouteConflict && (!childLockProtectionActive || managerUnlocked) }?.let { app ->
        editorDrafts.SaveableStateProvider("app:${app.packageName}") {
        val assignedGroup = groupByPackage[app.packageName]
        if (assignedGroup != null) {
            GroupMemberDetailsDialog(
                app = app,
                group = assignedGroup,
                onDismiss = { editApp(null) },
                onEditGroup = { editApp(null); editGroup(assignedGroup) },
            )
        } else {
            RuleDialog(
                app = app,
                initialRule = rules.getValue(app.packageName),
                asPage = true,
                onDismiss = { editApp(null) },
                saving = ruleWriteBusy,
                saveError = ruleWriteError,
                onSave = saveRule@{ configuredRule ->
                    if (ruleWriteBusy) return@saveRule
                    ruleWriteBusy = true
                    ruleWriteError = null
                    val submittedDay = LocalDate.now()
                    screenScope.launch {
                        try {
                            val result = persistEditorChange(
                                write = { LocalDate.now() == submittedDay && repository.save(configuredRule) },
                                reload = { repository.getRule(app.packageName) },
                                afterWrite = {
                                    if (repository.getGlobalSettings().diagnosticsEnabled) {
                                        diagnosticsRepository.append("INFO", app.packageName, "RULE_SAVED",
                                            "enabled=${configuredRule.enabled}, daily=${configuredRule.dailyEnabled}, perLaunch=${configuredRule.perLaunchEnabled}, schedule=${configuredRule.scheduleEnabled}")
                                    }
                                    scopeSyncCoordinator.notifyConfigurationChanged()
                                    scheduleWebDavUpload(context)
                                },
                            )
                            ruleWriteError = result.error(context, R.string.editor_action_save_rule)
                            ruleWriteError?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                            if (ruleWriteError == null) {
                                rules[app.packageName] = checkNotNull(result.value)
                                usageRevision++
                                editApp(null)
                            }
                        } finally { ruleWriteBusy = false }
                    }
                },
            )
        }
        }
    }

    editingGroup?.takeIf { !editorRouteConflict && (!childLockProtectionActive || managerUnlocked) }?.let { group ->
        editorDrafts.SaveableStateProvider("group:${group.id}") {
        GroupEditorDialog(
            initialGroup = group,
            apps = selectableApps,
            groups = groups,
            rules = rules.toMap(),
            onDismiss = { if (!ruleWriteBusy) editGroup(null) },
            saving = ruleWriteBusy,
            saveError = ruleWriteError,
            onSave = saveGroup@{ updated ->
                if (ruleWriteBusy) return@saveGroup
                ruleWriteBusy = true
                ruleWriteError = null
                screenScope.launch {
                    try {
                        val result = persistEditorChange(
                            write = { repository.saveGroup(updated) },
                            reload = { repository.getGroups() },
                            afterWrite = {
                                scopeSyncCoordinator.notifyConfigurationChanged()
                                scheduleWebDavUpload(context)
                            },
                        )
                        ruleWriteError = result.error(context, R.string.editor_action_save_group)
                        ruleWriteError?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                        if (ruleWriteError == null) {
                            groups = checkNotNull(result.value)
                            editGroup(null)
                            usageRevision++
                        }
                    } finally { ruleWriteBusy = false }
                }
            },
            onDelete = deleteGroup@{
                if (ruleWriteBusy) return@deleteGroup
                ruleWriteBusy = true
                ruleWriteError = null
                screenScope.launch {
                    try {
                        val result = persistEditorChange(
                            write = { repository.deleteGroup(group.id) },
                            reload = { repository.getGroups() },
                            afterWrite = { scopeSyncCoordinator.notifyConfigurationChanged() },
                        )
                        ruleWriteError = result.error(context, R.string.editor_action_delete_group)
                        ruleWriteError?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                        if (ruleWriteError == null) {
                            groups = checkNotNull(result.value)
                            editGroup(null)
                            usageRevision++
                        }
                    } finally { ruleWriteBusy = false }
                }
            },
        )
        }
    }

    if (showLogs) {
        DiagnosticLogDialog(
            repository = diagnosticsRepository,
            onFeedback = { showFeedbackOptions = true },
            onClear = { clear ->
                if (childLockProtectionActive && !managerUnlocked) {
                    showLogs = false
                    pendingProtectedAction = clear
                    showManagerPinPrompt = true
                } else {
                    clear()
                }
            },
            onDismiss = { showLogs = false },
        )
    }

    val settingsDrafts = rememberSaveableStateHolder()
    val renderedSettingsDraftRevision = settingsDraftRevision
    val settingsDraftKey = "settings:$renderedSettingsDraftRevision"
    val backupImportOrder by themeSession.importOrder.state.collectAsState()
    val committedBackupImportPending = backupImportOrder.commitPending
    LaunchedEffect(backupImportOrder.lastCommit) {
        val receipt = backupImportOrder.lastCommit ?: return@LaunchedEffect
        if (!themeSession.importOrder.isPendingCommit(receipt)) return@LaunchedEffect
        val currentTheme = readCurrentTheme()
        onThemeChanged(currentTheme.mode, currentTheme.color)
        settingsDrafts.removeState(settingsDraftKey)
        settingsDraftRevision++
        themeSession.importOrder.acknowledgeCommit(receipt)
        backupRevision++
        usageRevision++
        scopeSyncCoordinator.notifyConfigurationChanged()
        val refreshed = withContext(Dispatchers.IO) { runCatching {
            repository.getGroups() to apps.associate { it.packageName to repository.getRule(it.packageName) }
        } }
        val status = refreshed.fold(
            onSuccess = { (loadedGroups, loadedRules) ->
                groups = loadedGroups
                rules.putAll(loadedRules)
                localizedText(context, "配置导入成功", "Configuration imported successfully")
            },
            onFailure = {
                localizedText(context, "已导入，但列表刷新失败，请重新打开页面", "Imported, but the list could not refresh. Reopen this screen.")
            },
        )
        backupStatus = status
        Toast.makeText(context, status, Toast.LENGTH_LONG).show()
    }
    LaunchedEffect(showSettings, settingsDraftKey) {
        if (!showSettings) settingsDrafts.removeState(settingsDraftKey)
    }
    if (showSettings && !committedBackupImportPending && (!childLockProtectionActive || managerUnlocked)) {
        settingsDrafts.SaveableStateProvider(settingsDraftKey) {
        // 读一次设置要解析两个 SharedPreferences 文件，外加一次 getComponentEnabledSetting 的 binder
        // 往返；放在组合体里，切分类、拖滑块任何 rememberSaveable 变化都会重读一遍。这里按“打开设置页”
        // 记忆，关闭后槽位随之释放，下次打开重新读。
        val settingsDialogSeed = remember(showSettings, settingsDraftKey) {
            repository.getGlobalSettings().copy(
                launcherIconHidden = LauncherIconController.isHidden(context),
                themeMode = savedThemeMode,
                themeColor = savedThemeColor,
            )
        }
        SettingsDialog(
            selectedCategory = settingsCategory,
            onCategoryChange = { settingsCategory = it },
            initialSettings = settingsDialogSeed,
            childLockSnapshot = childLockSnapshot,
            childLockStateInconsistent = childLockStateInconsistent,
            childLockRebuildAvailable = childLockCredentialAvailable,
            onRebuildChildLock = { requestChildLockRebuild("settings_banner") },
            xposedAvailable = xposedSettingsAvailable,
            usageAccessGranted = usageAccessGranted,
            accessibilityEnabled = nonRootSnapshot.accessibilityEnabled,
            accessibilityRuntimeState = nonRootSnapshot.accessibilityRuntimeState,
            nonRootHealthSnapshot = nonRootHealthSnapshot,
            shizukuState = shizukuState,
            protectionPresentation = protectionPresentation,
            xposedTargets = xposedDiagnosticStatuses,
            xposedFrameworkConnected = xposedSnapshot.connected,
            xposedSnapshotStale = xposedSnapshot.stale,
            scopeSyncSnapshot = scopeSyncSnapshot,
            missingBackupPackages = missingBackupPackages,
            backupStatus = backupStatus,
            onDismiss = { showSettings = false },
            onThemePreviewChange = onThemePreviewChanged,
            onDonate = {
                showSettings = false
                showDonation = true
            },
            onCheckUpdates = {
                showSettings = false
                pendingAutomaticUpdate = null
                checkingUpdate = true
                UpdateChecker.check(context) { result ->
                    checkingUpdate = false
                    updateResult = result
                }
            },
            onAbout = {
                showSettings = false
                showAbout = true
            },
            onJoinBeta = { showBetaInvite = true },
            onFeedback = {
                showSettings = false
                showFeedbackOptions = true
            },
            onCopyRecoveryCommand = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                    ClipData.newPlainText(
                        localizedText(context, "恢复应用入口", "Restore app entry"),
                        LauncherIconController.RECOVERY_COMMAND,
                    ),
                )
                Toast.makeText(
                    context,
                    localizedText(context, "恢复命令已复制", "Recovery command copied"),
                    Toast.LENGTH_SHORT,
                ).show()
            },
            onRequestUsageAccess = deviceUsageStatsRepository::openUsageAccessSettings,
            onRequestAccessibility = nonRootStatusRepository::openAccessibilitySettings,
            onRequestShizukuPermission = nonRootStatusRepository::requestShizukuPermission,
            onOpenShizukuGuide = {
                openUrl(context, "https://shizuku.rikka.app/guide/setup/")
            },
            onOpenAppSystemSettings = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}"),
                    ),
                )
            },
            onOpenOnboarding = onOpenOnboarding,
            onRefreshProtectionStatus = {
                xposedStatusRepository.initialize(context)
                xposedStatusRepository.refresh()
                scopeSyncCoordinator.syncNow()
                nonRootStatusRepository.refresh()
                usageRevision++
                if (repository.getGlobalSettings().diagnosticsEnabled) {
                    diagnosticsRepository.append(
                        "INFO",
                        context.packageName,
                        "PROTECTION_STATUS_REFRESH_REQUESTED",
                        "mode=${repository.getGlobalSettings().protectionMode}",
                    )
                }
            },
            onRequestScope = { packages ->
                scopeRequestInProgress = true
                // T-SCOPE：人工申请要先丢掉“本代次已自动申请过”的记录，
                // 否则自动申请被跳过时这个入口也救不回来。
                scopeSyncCoordinator.retryScopeRequests { result ->
                    scopeRequestInProgress = false
                    if (result.errorMessage != null) {
                        scopeReminderPackages = packages
                        Toast.makeText(
                            context,
                            localizedText(
                                context,
                                "未完成作用域授权。原有规则已保留，可重试。",
                                "Scope approval did not complete. Your rules are kept. You can retry.",
                            ),
                            Toast.LENGTH_LONG,
                        ).show()
                    } else {
                        Toast.makeText(
                            context,
                            localizedText(
                                context,
                                "作用域已确认。强停并重开目标应用以验证保护。",
                                "Scope confirmed. Force-stop and reopen target apps to verify protection.",
                            ),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            },
            onRestorePermissionPrompts = {
                // T38：清除“已忽略修复提示”的记录；丢失只是提示重新出现，属 UI 偏好，故用 apply()。
                context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit()
                    .remove(NON_ROOT_REPAIR_SUPPRESSED_SIGNATURES_KEY)
                    .remove(NON_ROOT_REPAIR_LAST_SHOWN_SIGNATURE_KEY)
                    .remove(NON_ROOT_REPAIR_LAST_SHOWN_AT_KEY)
                    .apply()
                Toast.makeText(
                    context,
                    localizedText(context, "权限提醒已恢复", "Permission reminders restored"),
                    Toast.LENGTH_SHORT,
                ).show()
                diagnosticsRepository.append(
                    "INFO",
                    context.packageName,
                    "PERMISSION_REPAIR_PROMPT_ACTION",
                    "action=restore",
                )
            },
            onEnableChildLock = {
                showSettings = false
                pendingChildLockAction = "enable"
                showChildPinSetup = true
            },
            onDisableChildLock = {
                showSettings = false
                managerUnlocked = false
                pendingChildLockAction = "disable"
                showManagerPinPrompt = true
            },
            onChangeChildPin = {
                showSettings = false
                managerUnlocked = false
                pendingChildLockAction = "change"
                showManagerPinPrompt = true
            },
            onSetBiometricRecovery = { enabled ->
                showSettings = false
                managerUnlocked = false
                pendingChildLockAction = if (enabled) "biometric_on" else "biometric_off"
                showManagerPinPrompt = true
            },
            onExportBackup = {
                showSettings = false
                val timestamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                exportBackupLauncher.launch("TimeStop-backup-$timestamp.json")
            },
            onImportBackup = {
                // Keep the originating page available when the picker or preview is dismissed.
                runCatching { importBackupLauncher.launch(arrayOf("application/json", "text/json", "text/plain")) }
                    .onFailure {
                        Toast.makeText(context, localizedText(context, "无法打开文件选择器",
                            "Could not open the file picker"), Toast.LENGTH_LONG).show()
                    }
            },
            onManageMissingBackupRules = {
                showSettings = false
                showMissingBackupRules = true
            },
            onWebDav = {
                showSettings = false
                showWebDav = true
            },
            onOpenOemCompatibilitySettings = {
                val result = OemCompatibilityNavigator.open(context)
                diagnosticsRepository.append(
                    if (result.destination == OemCompatibilityDestination.FAILED) "ERROR" else "INFO",
                    context.packageName,
                    if (result.destination == OemCompatibilityDestination.FAILED) {
                        "OEM_COMPATIBILITY_SETTINGS_FAILED"
                    } else {
                        "OEM_COMPATIBILITY_SETTINGS_OPENED"
                    },
                    "destination=${result.destination}, component=${result.component}, error=${result.error}",
                )
                if (result.destination == OemCompatibilityDestination.APP_DETAILS) {
                    Toast.makeText(
                        context,
                        localizedText(
                            context,
                            "未找到厂商专用入口，请检查后台弹出、自启动和电池无限制",
                            "No OEM-specific page was found. Check background pop-ups, auto-start, and unrestricted battery use.",
                        ),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            onSave = saveSettings@{ settings ->
                // A dispatched click can still belong to a draft that a confirmed import removed.
                val currentRevision = settingsDraftRevision
                if (!themeSession.importOrder.canSaveSettings(renderedSettingsDraftRevision, currentRevision)) {
                    if (renderedSettingsDraftRevision == currentRevision) {
                        Toast.makeText(
                            context,
                            localizedText(context, "正在导入配置，请稍后再保存", "Configuration import in progress. Try saving again shortly."),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    return@saveSettings
                }
                val previousSettings = repository.getGlobalSettings().copy(
                    launcherIconHidden = LauncherIconController.isHidden(context),
                )
                var iconResult: LauncherIconController.ChangeResult? = null
                if (settings.launcherIconHidden != previousSettings.launcherIconHidden) {
                    iconResult = runCatching {
                        LauncherIconController.setHidden(
                            context = context,
                            hidden = settings.launcherIconHidden,
                        )
                    }.getOrElse { error ->
                        Toast.makeText(
                            context,
                            localizedText(
                                context,
                                "修改桌面图标失败：${error.message}",
                                "Failed to change launcher icon: ${error.message}",
                            ),
                            Toast.LENGTH_LONG,
                        ).show()
                        return@saveSettings
                    }
                }
                if (!persistGlobalSettings(settings, previousSettings)) {
                    // Failure leaves the editor open with the same draft and preview.
                    if (iconResult != null) {
                        runCatching {
                            LauncherIconController.setHidden(
                                context,
                                previousSettings.launcherIconHidden,
                            )
                        }
                    }
                    Toast.makeText(
                        context,
                        localizedText(
                            context,
                            "设置保存失败，请重试",
                            "Failed to save settings. Try again.",
                        ),
                        Toast.LENGTH_LONG,
                    ).show()
                    return@saveSettings
                }
                val savedSettings = repository.getGlobalSettings()
                scopeSyncCoordinator.notifyConfigurationChanged()
                if (savedSettings.protectionMode != previousSettings.protectionMode) {
                    if (savedSettings.diagnosticsEnabled) {
                        diagnosticsRepository.append(
                            "INFO",
                            context.packageName,
                            "PROTECTION_MODE_TRANSITION_STARTED",
                            "from=${previousSettings.protectionMode} to=${savedSettings.protectionMode} generation=${savedSettings.protectionModeGeneration}",
                        )
                    }
                    TimeStopAccessibilityService.notifyProtectionModeChanged(
                        savedSettings.protectionMode,
                        savedSettings.protectionModeGeneration,
                    )
                    if (savedSettings.diagnosticsEnabled) {
                        diagnosticsRepository.append(
                            "INFO",
                            context.packageName,
                            "PROTECTION_MODE_TRANSITION_COMPLETED",
                            "mode=${savedSettings.protectionMode} generation=${savedSettings.protectionModeGeneration} source=settings",
                        )
                    }
                    Toast.makeText(
                        context,
                        localizedText(
                            context,
                            "保护模式已切换；下一次打开目标应用时由新模式接管",
                            "Protection mode changed. The new mode will take over the next time a target app is opened.",
                        ),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                if (settings.diagnosticsEnabled) {
                    diagnosticsRepository.append(
                        "INFO",
                        context.packageName,
                        "SETTINGS_SAVED",
                        "warning=${settings.exitWarningEnabled}, fullScreen=${settings.fullScreenExitWarningEnabled}, vibration=${settings.exitWarningVibrationEnabled}, language=${settings.languageMode}, theme=${settings.themeMode}/${settings.themeColor}, quotes=${settings.timeQuotesEnabled}/${settings.builtInTimeQuotesEnabled}/${settings.customTimeQuotes.size}, autoUpdate=${settings.automaticUpdateCheckEnabled}, protectionMode=${savedSettings.protectionMode}, protectionModeGeneration=${savedSettings.protectionModeGeneration}, nonRootCompatibility=${settings.nonRootCompatibilityMode}, extension=${settings.extensionSeconds}s, enforcement=${settings.limitEnforcementMode}, diagnostics=${settings.diagnosticsEnabled}, iconHidden=${settings.launcherIconHidden}, usageStats=${settings.usageStatsEnabled}",
                    )
                }
                usageRevision++
                nonRootStatusRepository.refresh()
                showSettings = false
                onThemeChanged(savedSettings.themeMode, savedSettings.themeColor)
                scheduleWebDavUpload(context)
                if (settings.languageMode != previousSettings.languageMode) {
                    val manualRecreate = AppLocaleController.apply(context, settings.languageMode)
                    if (manualRecreate) (context as? Activity)?.recreate()
                }
                if (iconResult != null) {
                    if (settings.launcherIconHidden) {
                        Toast.makeText(
                            context,
                            localizedText(
                                context,
                                if (iconResult.launcherResolvable) {
                                    "组件已隐藏，但桌面尚未刷新；旧图标可能暂时保留且无法点击，可手动删除或刷新桌面"
                                } else {
                                    "桌面图标已隐藏；以后可从 LSPosed 模块页打开设置"
                                },
                                if (iconResult.launcherResolvable) {
                                    "The component is hidden, but the launcher has not refreshed yet"
                                } else {
                                    "Launcher icon hidden; reopen settings from the LSPosed module page"
                                },
                            ),
                            Toast.LENGTH_LONG,
                        ).show()
                    } else {
                        Toast.makeText(
                            context,
                            localizedText(
                                context,
                                "桌面图标已恢复",
                                "Launcher icon restored",
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
        )
        }
    }

    if (checkingUpdate) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("检查更新") },
            text = { Text("正在连接 GitHub…") },
            confirmButton = {},
        )
    }

    updateResult?.let { result ->
        UpdateResultDialog(
            result = result,
            onDismiss = { updateResult = null },
            onDownload = { release ->
                runCatching { UpdateChecker.download(context, release) }
                    .onSuccess {
                        Toast.makeText(
                            context,
                            localizedText(
                                context,
                                "已加入系统下载队列；完成后点击系统通知安装",
                                "Added to the download queue; tap the system notification to install when complete",
                            ),
                            Toast.LENGTH_LONG,
                        ).show()
                        updateResult = null
                    }
                    .onFailure {
                        Toast.makeText(
                            context,
                            localizedText(
                                context,
                                "下载失败：${it.message}",
                                "Download failed: ${it.message}",
                            ),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
            },
            onOpenPage = { release -> openUrl(context, release.pageUrl) },
        )
    }

    if (showWebDav && (!childLockProtectionActive || managerUnlocked)) {
        WebDavDialog(
            onLoad = { withContext(Dispatchers.IO) { runCatching { WebDavSettingsRepository(context).load() } } },
            languageMode = currentSettings.languageMode,
            onDismiss = { showWebDav = false },
            onSave = { config ->
                withContext(Dispatchers.IO) {
                    WebDavSettingsRepository(context).save(config)
                }
            },
            onSync = { config ->
                ManagementWebDavWorker.runManual {
                    withWebDavCredentials(config) { WebDavRepository(context.applicationContext).upload(it) }
                } ?: WebDavResult.Failure("webdav_busy")
            },
            onDownload = { config ->
                ManagementWebDavWorker.runManual {
                    withWebDavCredentials(config) { WebDavRepository(context.applicationContext).download(it) }
                } ?: Result.failure(IllegalStateException("webdav_busy"))
            },
            onApplyRemote = { backup ->
                screenScope.launch {
                    val result = withContext(Dispatchers.IO) { portableBackupRepository.preview(backup) }
                    result.onSuccess { backupPreview = it; backupPreviewStale = false }
                        .onFailure {
                            val wording = com.liuml.apptimelimiter.backup.BackupPreviewText(
                                AppLocaleController.resolvedLanguage(context, currentSettings.languageMode) == SupportedLanguage.ENGLISH,
                            )
                            Toast.makeText(context, wording.text("预览失败：", "Preview failed: ") + wording.error(it.message.orEmpty()), Toast.LENGTH_LONG).show()
                        }
                }
            },
        )
    }

    backupPreview?.takeIf { !childLockProtectionActive || managerUnlocked }?.let { preview ->
        val previewConfiguration = LocalConfiguration.current
        val previewWording = remember(context, currentSettings.languageMode, previewConfiguration) {
            com.liuml.apptimelimiter.backup.BackupPreviewText(
                AppLocaleController.resolvedLanguage(context, currentSettings.languageMode) == SupportedLanguage.ENGLISH,
            )
        }
        XingzhouInfoSheet(
            title = localizedText(context, "导入配置预览", "Import configuration preview"),
            onDismiss = { backupPreview = null },
            actions = {
                Button(
                    enabled = !backupPreviewStale && backupImportOrder.active == null,
                    onClick = importClick@{
                        // This callback and the synchronous settings save both run on Main.
                        val importToken = themeSession.importOrder.tryBegin() ?: return@importClick
                        backupPreview = null
                        screenScope.launch {
                            val result = withContext(Dispatchers.IO) {
                                portableBackupRepository.import(preview).also { imported ->
                                    // The synchronous transaction has returned. Record success even if
                                    // recreation cancels delivery of the withContext result to this screen.
                                    if (imported is PortableBackupOperationResult.Success) {
                                        themeSession.importOrder.publishCommit(importToken)
                                    }
                                }
                            }
                            if (result !is PortableBackupOperationResult.Failure) return@launch
                            backupStatus = localizedText(context, "导入失败：${result.reason}", "Import failed: ${result.reason}")
                            if (com.liuml.apptimelimiter.backup.PortableBackupDiffPolicy.isStalePreview(result.reason)) {
                                backupPreview = preview
                                backupPreviewStale = true
                                backupStatus = previewWording.error(result.reason)
                            }
                            Toast.makeText(context, backupStatus.orEmpty(), Toast.LENGTH_LONG).show()
                        }.invokeOnCompletion { themeSession.importOrder.completeJob(importToken) }
                    },
                ) {
                    Text(localizedText(context, "替换并导入", "Replace and import"))
                }
                TextButton(onClick = { backupPreview = null }) {
                    Text(localizedText(context, "取消", "Cancel"))
                }
            },
        ) {
            Text(
                localizedText(
                    context,
                    "来源：${preview.backup.sourceVersionName} (${preview.backup.sourceVersionCode})",
                    "Source: ${preview.backup.sourceVersionName} (${preview.backup.sourceVersionCode})",
                ),
            )
            Text(
                localizedText(
                    context,
                    "应用规则 ${preview.backup.rules.size} 项 · 分组 ${preview.backup.groups.size} 个",
                    "${preview.backup.rules.size} app rules · ${preview.backup.groups.size} groups",
                ),
            )
            Text(
                localizedText(
                    context,
                    "已安装 ${preview.installedRuleCount} 项 · 待安装 ${preview.missingRulePackages.size} 项",
                    "${preview.installedRuleCount} installed · ${preview.missingRulePackages.size} waiting for installation",
                ),
            )
            Text(
                localizedText(
                    context,
                    "将替换本机 ${preview.existingRuleCount} 项已保存规则和 ${preview.existingGroupCount} 个分组。管控锁和当前保护方式不会改变。",
                    "This replaces ${preview.existingRuleCount} saved rules and ${preview.existingGroupCount} groups. Control Lock and the current protection mode will not change.",
                ),
                color = MaterialTheme.colorScheme.error,
            )
            com.liuml.apptimelimiter.backup.PortableBackupDiffView(preview, currentSettings.languageMode)
            if (backupPreviewStale) {
                Text(previewWording.error("stale_preview"), color = MaterialTheme.colorScheme.error)
            }
            TextButton(onClick = {
                screenScope.launch {
                    val refreshed = withContext(Dispatchers.IO) { portableBackupRepository.preview(preview.backup) }
                    refreshed.onSuccess { backupPreview = it; backupPreviewStale = false }
                        .onFailure { Toast.makeText(context, previewWording.text("刷新失败：", "Refresh failed: ") + previewWording.error(it.message.orEmpty()), Toast.LENGTH_LONG).show() }
                }
            }) { Text(previewWording.text("刷新预览", "Refresh preview")) }
        }
    }

    pendingMissingBackupRuleDelete?.let { packageName ->
        AlertDialog(
            onDismissRequest = {
                pendingMissingBackupRuleDelete = null
                showSettings = true
            },
            title = {
                Text(localizedText(context, "删除待安装规则", "Delete waiting rule"))
            },
            text = {
                Text(
                    localizedText(
                        context,
                        "将删除 $packageName 的个人规则或分组成员关系。",
                        "This removes the personal rule or group membership for $packageName.",
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val deleted = repository.deletePortableConfiguration(packageName)
                        backupStatus = localizedText(
                            context,
                            if (deleted) "待安装规则已删除" else "删除失败，请重试",
                            if (deleted) "Waiting rule deleted" else "Delete failed. Try again.",
                        )
                        if (deleted) {
                            backupRevision++
                            usageRevision++
                            scopeSyncCoordinator.notifyConfigurationChanged()
                        }
                        pendingMissingBackupRuleDelete = null
                        showSettings = true
                    },
                ) {
                    Text(localizedText(context, "删除", "Delete"))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingMissingBackupRuleDelete = null
                        showSettings = true
                    },
                ) {
                    Text(localizedText(context, "取消", "Cancel"))
                }
            },
        )
    }

    if (showMissingBackupRules) {
        AlertDialog(
            onDismissRequest = {
                showMissingBackupRules = false
                showSettings = true
            },
            title = {
                Text(localizedText(context, "待安装应用规则", "Rules waiting for installation"))
            },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(missingBackupPackages.sorted(), key = { it }) { packageName ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                packageName,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            TextButton(
                                onClick = {
                                    showMissingBackupRules = false
                                    pendingMissingBackupRuleDelete = packageName
                                },
                            ) {
                                Text(localizedText(context, "删除", "Delete"))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showMissingBackupRules = false
                        showSettings = true
                    },
                ) {
                    Text(localizedText(context, "完成", "Done"))
                }
            },
        )
    }

    if (showAbout) {
        AboutDialog(
            onDismiss = { showAbout = false },
            onOpenRepository = { openUrl(context, UpdateChecker.REPOSITORY_URL) },
            onFeedback = {
                showAbout = false
                showFeedbackOptions = true
            },
            onJoinQqGroup = { openQqGroup(context) },
        )
    }

    LaunchedEffect(showFeedbackOptions) {
        if (showFeedbackOptions) prepareFeedback()
    }

    if (showFeedbackPreview) {
        feedbackDraft?.let { draft ->
            FeedbackPreviewDialog(
                draft = draft,
                onDismiss = { showFeedbackPreview = false },
                onShare = {
                    when (FeedbackSender.share(context, draft)) {
                        FeedbackSender.ShareLaunchResult.OPENED -> Unit
                        FeedbackSender.ShareLaunchResult.ATTACHMENT_UNAVAILABLE -> {
                            showFeedbackPreview = false
                            feedbackDraft = null
                            Toast.makeText(context, localizedText(context,
                                "日志文件已失效，正在重新准备", "The log file expired. Preparing it again."),
                                Toast.LENGTH_LONG).show()
                            showFeedbackOptions = true
                        }
                        FeedbackSender.ShareLaunchResult.NO_SHARE_TARGET -> Toast.makeText(
                            context,
                            localizedText(context, "未找到支持文件分享的应用，请安装邮件或文件分享应用后重试", "No file-sharing app found. Install an email or file-sharing app and retry."),
                            Toast.LENGTH_LONG,
                        ).show()
                        FeedbackSender.ShareLaunchResult.FAILED -> Toast.makeText(
                            context,
                            localizedText(context, "系统分享无法打开，日志文件已保留，请重试", "Unable to open the share sheet. The log file is retained; please retry."),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                },
            )
        }
    }

    if (showDonation) {
        DonationDialog(
            onDismiss = {
                showDonation = false
                showGithubStarPrompt = donationOpenedFromPrompt
                donationOpenedFromPrompt = false
            },
            onOpenAlipay = {
                if (openAlipayDonation(context)) {
                    showDonation = false
                    donationOpenedFromPrompt = false
                }
            },
            onOpenWechat = {
                if (openWechatDonation(context)) {
                    showDonation = false
                    donationOpenedFromPrompt = false
                }
            },
        )
    }

    if (scopeReminderPackages.isNotEmpty()) {
        val appByPackage = remember(apps) { apps.associateBy(InstalledApp::packageName) }
        val labels = scopeReminderPackages.map { appByPackage[it]?.label ?: it }.sorted()
        val requestablePackages = scopeReminderPackages.filterTo(mutableSetOf()) { packageName ->
            xposedSnapshot.connected &&
                hookStatusByPackage[packageName] == ManagedAppHookState.NOT_IN_SCOPE
        }
        AlertDialog(
            onDismissRequest = {
                if (!scopeRequestInProgress) scopeReminderPackages = emptySet()
            },
            title = { Text("请确认 LSPosed 作用域") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(labels.joinToString("、"))
                    Text(
                        if (requestablePackages.isNotEmpty()) {
                            "检测到这些应用尚未加入时停的 LSPosed 作用域。可以向框架申请加入，确认后请强制停止并重新打开目标应用。"
                        } else {
                            "当前框架连接已变化，暂时无法申请作用域。请稍后重试或在 LSPosed 中手动检查。"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !scopeRequestInProgress,
                    onClick = {
                        if (requestablePackages.isEmpty()) {
                            scopeReminderPackages = emptySet()
                        } else {
                            scopeRequestInProgress = true
                            xposedStatusRepository.requestScope(requestablePackages) {
                                    approved,
                                    errorMessage,
                                ->
                                scopeRequestInProgress = false
                                if (repository.getGlobalSettings().diagnosticsEnabled) {
                                    diagnosticsRepository.append(
                                        if (errorMessage == null) "INFO" else "WARN",
                                        context.packageName,
                                        "PROTECTION_REPAIR_SCOPE_RESULT",
                                        "requested=${requestablePackages.size} approved=${approved.size} error=${errorMessage.orEmpty().take(160)}",
                                    )
                                }
                                if (errorMessage != null) {
                                    Toast.makeText(
                                        context,
                                        localizedText(
                                            context,
                                            "作用域申请失败：$errorMessage",
                                            "Scope request failed: $errorMessage",
                                        ),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                } else {
                                    scopeReminderPackages -= approved
                                    Toast.makeText(
                                        context,
                                        if (approved.isEmpty()) {
                                            localizedText(
                                                context,
                                                "未添加新的作用域",
                                                "No new scope was added",
                                            )
                                        } else {
                                            localizedText(
                                                context,
                                                "已批准 ${approved.size} 个应用，请强停后重开目标应用",
                                                "${approved.size} apps approved; force-stop and reopen them",
                                            )
                                        },
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                        }
                    },
                ) {
                    Text(
                        when {
                            scopeRequestInProgress -> "正在申请"
                            requestablePackages.isNotEmpty() -> "请求加入作用域"
                            else -> "我已了解"
                        },
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !scopeRequestInProgress,
                    onClick = {
                        scopeReminderPackages = emptySet()
                        showSetupGuide = true
                    },
                ) { Text("查看配置要求") }
            },
        )
    }

    if (showFeatureIntro) {
        FeatureIntroDialog(
            onClose = { doNotShowAgain ->
                if (doNotShowAgain) {
                    // T38：引导已读标记；丢失只会再看一次引导，属 UI 偏好，故用 apply()。
                    context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean(FEATURE_INTRO_DISABLED_KEY, true)
                        .apply()
                }
                showFeatureIntro = false
            },
        )
    } else if (showBetaInvite && !showNonRootRepairPrompt && !showSetupGuide) {
        BetaInviteDialog(
            onJoinTelegram = { openTelegramGroup(context) },
            onJoinQq = { openQqGroup(context) },
            onClose = { joinGroup ->
                // T38：内测邀请已读版本号；丢失只会再邀请一次，属 UI 偏好，故用 apply()。
                context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                    .edit()
                    .putInt(BETA_INVITE_LAST_VERSION_KEY, BuildConfig.VERSION_CODE)
                    .apply()
                showBetaInvite = false
            },
        )
    } else if (showNonRootRepairPrompt) {
        val primaryIssue = NonRootPermissionPolicy.primaryIssue(nonRootPermissionIssues)
        val basicProtectionAvailable =
            NonRootPermissionPolicy.basicProtectionAvailable(nonRootPermissionIssues)
        AlertDialog(
            onDismissRequest = {
                if (suppressCurrentPermissionIssue && currentPermissionPromptSignature.isNotBlank()) {
                    // T38：忽略名单（用户点过“不再提示”）；丢失只是提示重新出现，不涉及授权，故用 apply()。
                    val uiPrefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                    uiPrefs.edit().putStringSet(
                        NON_ROOT_REPAIR_SUPPRESSED_SIGNATURES_KEY,
                        PermissionRepairPromptPolicy.addSuppressed(
                            uiPrefs.getStringSet(
                                NON_ROOT_REPAIR_SUPPRESSED_SIGNATURES_KEY,
                                emptySet(),
                            ).orEmpty(),
                            currentPermissionPromptSignature,
                        ),
                    ).apply()
                }
                showNonRootRepairPrompt = false
            },
            title = { Text("保护权限需要处理") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (
                        NonRootPermissionIssue.ACCESSIBILITY_DISABLED in
                        nonRootPermissionIssues
                    ) {
                        Text("• 时停无障碍服务尚未启用")
                    }
                    if (
                        NonRootPermissionIssue.ACCESSIBILITY_DISCONNECTED in
                        nonRootPermissionIssues
                    ) {
                        Text("• 无障碍已开启，但服务尚未连接")
                    }
                    if (
                        NonRootPermissionIssue.USAGE_ACCESS_MISSING in
                        nonRootPermissionIssues
                    ) {
                        Text("• 使用情况访问权限尚未授予")
                    }
                    if (
                        NonRootPermissionIssue.SHIZUKU_PERMISSION_REQUIRED in
                        nonRootPermissionIssues
                    ) {
                        Text("• Shizuku 尚未授权，强制退出不可用")
                    }
                    if (
                        NonRootPermissionIssue.SHIZUKU_UNAVAILABLE in
                        nonRootPermissionIssues
                    ) {
                        Text("• Shizuku 未安装或服务尚未运行")
                    }
                    if (
                        NonRootPermissionIssue.SHIZUKU_FAILED in
                        nonRootPermissionIssues
                    ) {
                        Text("• Shizuku 连接失败")
                    }
                    Text(
                        if (basicProtectionAvailable) {
                            "普通保护仍会使用管控页，但在问题解决前不能通过 Shizuku 强制退出。"
                        } else {
                            "必要权限缺失时，普通保护不会生效。请完成授权后重新打开目标应用。"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            suppressCurrentPermissionIssue = !suppressCurrentPermissionIssue
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = suppressCurrentPermissionIssue,
                            onCheckedChange = { suppressCurrentPermissionIssue = it },
                        )
                        Text("不再显示此类问题")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (
                            suppressCurrentPermissionIssue &&
                            currentPermissionPromptSignature.isNotBlank()
                        ) {
                            // T38：忽略名单（用户点过“不再提示”）；丢失只是提示重新出现，不涉及授权，故用 apply()。
                            val uiPrefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                            uiPrefs.edit().putStringSet(
                                NON_ROOT_REPAIR_SUPPRESSED_SIGNATURES_KEY,
                                PermissionRepairPromptPolicy.addSuppressed(
                                    uiPrefs.getStringSet(
                                        NON_ROOT_REPAIR_SUPPRESSED_SIGNATURES_KEY,
                                        emptySet(),
                                    ).orEmpty(),
                                    currentPermissionPromptSignature,
                                ),
                            ).apply()
                        }
                        if (currentSettings.diagnosticsEnabled) {
                            diagnosticsRepository.append(
                                "INFO",
                                context.packageName,
                                "PERMISSION_REPAIR_PROMPT_ACTION",
                                "action=repair issue=$primaryIssue suppressed=$suppressCurrentPermissionIssue",
                            )
                        }
                        showNonRootRepairPrompt = false
                        when (primaryIssue) {
                            NonRootPermissionIssue.ACCESSIBILITY_DISABLED ->
                                nonRootStatusRepository.openAccessibilitySettings()
                            NonRootPermissionIssue.ACCESSIBILITY_DISCONNECTED ->
                                nonRootStatusRepository.openAccessibilitySettings()
                            NonRootPermissionIssue.USAGE_ACCESS_MISSING ->
                                deviceUsageStatsRepository.openUsageAccessSettings()
                            NonRootPermissionIssue.SHIZUKU_PERMISSION_REQUIRED ->
                                nonRootStatusRepository.requestShizukuPermission()
                            NonRootPermissionIssue.SHIZUKU_UNAVAILABLE,
                            NonRootPermissionIssue.SHIZUKU_FAILED,
                            -> openUrl(context, "https://shizuku.rikka.app/guide/setup/")
                            null -> Unit
                        }
                    },
                ) {
                    Text(
                        when (primaryIssue) {
                            NonRootPermissionIssue.ACCESSIBILITY_DISABLED ->
                                "启用无障碍"
                            NonRootPermissionIssue.ACCESSIBILITY_DISCONNECTED ->
                                "检查无障碍连接"
                            NonRootPermissionIssue.USAGE_ACCESS_MISSING ->
                                "授予使用情况访问"
                            NonRootPermissionIssue.SHIZUKU_PERMISSION_REQUIRED ->
                                "请求 Shizuku 授权"
                            NonRootPermissionIssue.SHIZUKU_UNAVAILABLE,
                            NonRootPermissionIssue.SHIZUKU_FAILED,
                            -> "查看 Shizuku 设置指南"
                            null -> "我知道了"
                        },
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    if (
                        suppressCurrentPermissionIssue &&
                        currentPermissionPromptSignature.isNotBlank()
                    ) {
                        // T38：忽略名单（用户点过“不再提示”）；丢失只是提示重新出现，不涉及授权，故用 apply()。
                        val uiPrefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                        uiPrefs.edit().putStringSet(
                            NON_ROOT_REPAIR_SUPPRESSED_SIGNATURES_KEY,
                            PermissionRepairPromptPolicy.addSuppressed(
                                uiPrefs.getStringSet(
                                    NON_ROOT_REPAIR_SUPPRESSED_SIGNATURES_KEY,
                                    emptySet(),
                                ).orEmpty(),
                                currentPermissionPromptSignature,
                            ),
                        ).apply()
                    }
                    if (currentSettings.diagnosticsEnabled) {
                        diagnosticsRepository.append(
                            "INFO",
                            context.packageName,
                            "PERMISSION_REPAIR_PROMPT_ACTION",
                            "action=later suppressed=$suppressCurrentPermissionIssue",
                        )
                    }
                    showNonRootRepairPrompt = false
                }) {
                    Text("稍后处理")
                }
            },
        )
    } else if (showSetupGuide) {
        SetupGuideDialog(
            nonRootModeEnabled = nonRootModeEnabled,
            onDismiss = {
                showSetupGuide = false
            },
        )
    } else if (showDonationPrompt) {
        DonationPromptDialog(
            onSupport = {
                showDonationPrompt = false
                donationOpenedFromPrompt = true
                showDonation = true
            },
            onLater = {
                showDonationPrompt = false
                showGithubStarPrompt = true
            },
        )
    } else if (showGithubStarPrompt) {
        GithubStarPromptDialog(
            onOpenGithub = {
                showGithubStarPrompt = false
                openUrl(context, SUPPORT_GITHUB_REPOSITORY_URL)
            },
            onDismiss = { showGithubStarPrompt = false },
        )
    }

    pendingAppDisable?.takeIf { it.requiresPin && !ruleWriteBusy }?.let { request ->
        val label = apps.firstOrNull { it.packageName == request.target.packageName }?.label
            ?: request.target.packageName
        androidx.compose.runtime.key(request) {
            ChildLockPinDialog(
                title = localizedText(context, "输入 PIN 停用「$label」", "Enter PIN to turn off control for $label"),
                repository = childLockRepository,
                onBiometricRecovery = null,
                onSuccess = {
                    if (pendingAppDisable === request && request.acceptVerifiedPin()) submitAppDisable(request)
                },
                onDismiss = { cancelAppDisable(request) },
            )
        }
    }

    if (showManagerPinPrompt && childLockSnapshot.enabled) {
        ChildLockPinDialog(
            title = localizedText(context, "验证家长 PIN", "Verify parent PIN"),
            repository = childLockRepository,
            onBiometricRecovery = if (childLockSnapshot.biometricRecoveryEnabled && biometricRecoveryManager != null) {
                {
                    val activity = context as? FragmentActivity
                    if (activity != null) {
                        biometricRecoveryManager?.authenticate(
                            activity,
                            localizedText(context, "找回管控锁", "Recover Control Lock"),
                            localizedText(
                                context,
                                "验证后只能设置新 PIN，不会显示旧 PIN",
                                "Verification only allows a new PIN; the old PIN is never shown",
                            ),
                        ) { result ->
                            when (result) {
                                BiometricRecoveryResult.Success -> {
                                    diagnosticsRepository.append(
                                        "INFO",
                                        context.packageName,
                                        "BIOMETRIC_RECOVERY_SUCCEEDED",
                                        "source=manager_unlock",
                                    )
                                    showManagerPinPrompt = false
                                    pendingChildLockAction = "recovery_setup"
                                    showChildPinSetup = true
                                }
                                BiometricRecoveryResult.Invalidated -> {
                                    childLockRepository
                                        .setBiometricRecoveryEnabledAfterAuthentication(false)
                                    childLockRevision++
                                    diagnosticsRepository.append(
                                        "WARN",
                                        context.packageName,
                                        "BIOMETRIC_RECOVERY_INVALIDATED",
                                        "source=manager_unlock",
                                    )
                                }
                                else -> diagnosticsRepository.append(
                                    "WARN",
                                    context.packageName,
                                    "BIOMETRIC_RECOVERY_FAILED",
                                    "result=${result.javaClass.simpleName}",
                                )
                            }
                        }
                    }
                }
            } else null,
            onSuccess = {
                managerUnlocked = true
                showManagerPinPrompt = false
                when (pendingChildLockAction) {
                    "disable" -> screenScope.launch {
                        // A-35：先私有清理（ParentAuthStore 可能抛 parent_auth_restore_failed），
                        // 私有全部成功后才写公有设置；失败不崩、公有值保持原样（失败关闭）。
                        val decision = withContext(Dispatchers.IO) {
                            var parentAuthError: Throwable? = null
                            runCatching {
                                ParentAuthStore.initialize(context)
                                ParentAuthStore.clear()
                            }.onFailure { parentAuthError = it }
                            val pinCleared = parentAuthError == null &&
                                childLockRepository.disableAfterAuthentication()
                            val saved = if (pinCleared) {
                                // 生物识别密钥只是找回手段，删除失败不影响关闭结果。
                                runCatching { biometricRecoveryManager?.deleteRecoveryKey() }
                                repository.saveGlobalSettings(
                                    repository.getGlobalSettings().copy(childLockEnabled = false),
                                )
                            } else {
                                false
                            }
                            ChildLockDisablePolicy.finish(parentAuthError, pinCleared, saved)
                        }
                        if (decision.succeeded) {
                            diagnosticsRepository.append(
                                "INFO",
                                context.packageName,
                                decision.diagnosticEvent,
                                decision.diagnosticMessage,
                            )
                            childLockRevision++
                            managerUnlocked = false
                        } else {
                            diagnosticsRepository.appendRateLimited(
                                "WARN",
                                context.packageName,
                                decision.diagnosticEvent,
                                decision.failure.name,
                                decision.diagnosticMessage,
                            )
                            Toast.makeText(
                                context,
                                context.getString(R.string.child_lock_disable_failed),
                                Toast.LENGTH_LONG,
                            ).show()
                            childLockRevision++
                        }
                        pendingChildLockAction = null
                        showSettings = true
                    }
                    "change" -> {
                        pendingChildLockAction = "change_setup"
                        showChildPinSetup = true
                    }
                    "biometric_on", "biometric_off" -> screenScope.launch {
                        val enabled = pendingChildLockAction == "biometric_on"
                        if (!enabled) {
                            withContext(Dispatchers.IO) {
                                biometricRecoveryManager?.deleteRecoveryKey()
                                childLockRepository.setBiometricRecoveryEnabledAfterAuthentication(false)
                                diagnosticsRepository.append(
                                    "INFO",
                                    context.packageName,
                                    "BIOMETRIC_RECOVERY_DISABLED",
                                    "source=settings",
                                )
                            }
                            childLockRevision++
                            pendingChildLockAction = null
                            showSettings = true
                        } else {
                            val activity = context as? FragmentActivity
                            val manager = biometricRecoveryManager
                            val created = activity != null && manager != null && withContext(Dispatchers.IO) { manager.createRecoveryKey() }
                            if (created && activity != null && manager != null) {
                                manager.authenticate(
                                    activity,
                                    localizedText(
                                        context,
                                        "启用强生物识别找回",
                                        "Enable strong-biometric recovery",
                                    ),
                                    localizedText(
                                        context,
                                        "验证后可在忘记 PIN 时重设 PIN",
                                        "Use it to reset a forgotten PIN",
                                    ),
                                ) { result ->
                                    screenScope.launch {
                                        withContext(Dispatchers.IO) {
                                            if (result == BiometricRecoveryResult.Success) {
                                                childLockRepository.setBiometricRecoveryEnabledAfterAuthentication(true)
                                                diagnosticsRepository.append(
                                                    "INFO",
                                                    context.packageName,
                                                    "BIOMETRIC_RECOVERY_ENABLED",
                                                    "source=settings",
                                                )
                                            } else manager.deleteRecoveryKey()
                                        }
                                        childLockRevision++
                                        pendingChildLockAction = null
                                        showSettings = true
                                    }
                                }
                            } else {
                                Toast.makeText(
                                    context,
                                    localizedText(
                                        context,
                                        "设备没有可用的强生物识别",
                                        "No strong biometric is available",
                                    ),
                                    Toast.LENGTH_LONG,
                                ).show()
                                pendingChildLockAction = null
                                showSettings = true
                            }
                        }
                    }
                    else -> {
                        pendingChildLockAction = null
                        pendingProtectedAction?.also { pendingProtectedAction = null }?.invoke()
                    }
                }
            },
            onDismiss = {
                showManagerPinPrompt = false
                pendingProtectedAction = null
                if (pendingChildLockAction != null) {
                    pendingChildLockAction = null
                    showSettings = true
                } else if (!managerUnlocked) {
                    showSettings = false
                    backupPreview = null
                    showWebDav = false
                    editApp(null)
                    editGroup(null)
                }
            },
        )
    }

    if (showManagerPinPrompt && !childLockSnapshot.enabled) {
        // T07：意图开启但没有 PIN 记录时，只能用设备凭据验证身份，之后再重建 PIN。
        ChildLockStateInconsistentDialog(
            credentialAvailable = childLockCredentialAvailable,
            onRebuild = { requestChildLockRebuild("inconsistent_prompt") },
            onDismiss = {
                showManagerPinPrompt = false
                pendingProtectedAction = null
                if (!managerUnlocked) {
                    showSettings = false
                    backupPreview = null
                    showWebDav = false
                    editApp(null)
                    editGroup(null)
                }
            },
        )
    }

    if (showChildPinSetup) {
        ChildLockPinSetupDialog(
            replacing = pendingChildLockAction in setOf("change_setup", "recovery_setup", "rebuild_setup"),
            saving = childPinSaveInProgress,
            onConfirm = { pin ->
                if (!childPinSaveInProgress) {
                    childPinSaveInProgress = true
                    val action = pendingChildLockAction
                    screenScope.launch {
                        val replacing = action in setOf("change_setup", "recovery_setup", "rebuild_setup")
                        val privateSaved = withContext(Dispatchers.Default) {
                            runCatching {
                                if (replacing) {
                                    childLockRepository.replacePinAfterAuthentication(pin)
                                } else {
                                    childLockRepository.enable(pin)
                                }
                            }.getOrDefault(false)
                        }
                        val settingsSaved = if (privateSaved) {
                            withContext(Dispatchers.IO) {
                                repository.saveGlobalSettings(
                                    repository.getGlobalSettings().copy(childLockEnabled = true),
                                )
                            }
                        } else false
                        childPinSaveInProgress = false
                        if (privateSaved && settingsSaved) {
                            diagnosticsRepository.append(
                                "INFO",
                                context.packageName,
                                when {
                                    action == "rebuild_setup" -> "CHILD_LOCK_REBUILT"
                                    replacing -> "CHILD_LOCK_PIN_CHANGED"
                                    else -> "CHILD_LOCK_ENABLED"
                                },
                                "source=settings",
                            )
                            if (action == "rebuild_setup") {
                                // 重建成功后清掉不一致签名，下次真的再出现时仍会记一条。
                                context.getSharedPreferences(UI_PREFERENCES, Context.MODE_PRIVATE)
                                    .edit()
                                    .remove(CHILD_LOCK_INCONSISTENT_SIGNATURE_KEY)
                                    .apply()
                            }
                            managerUnlocked = true
                            childLockRevision++
                            showChildPinSetup = false
                            pendingChildLockAction = null
                            showSettings = true
                        } else {
                            if (privateSaved && !replacing) {
                                withContext(Dispatchers.IO) {
                                    childLockRepository.disableAfterAuthentication()
                                }
                            }
                            childLockRevision++
                            android.util.Log.e(
                                "TimeStopChildLock",
                                "Control Lock PIN save failed; privateSaved=$privateSaved, replacing=$replacing",
                            )
                            diagnosticsRepository.append(
                                "ERROR",
                                context.packageName,
                                "CHILD_LOCK_PIN_SAVE_FAILED",
                                "privateSaved=$privateSaved, replacing=$replacing",
                            )
                            Toast.makeText(
                                context,
                                localizedText(
                                    context,
                                    if (replacing && privateSaved) {
                                        "PIN 已更新，但设置同步失败；请重新打开设置确认"
                                    } else {
                                        "管控锁保存失败，请重试"
                                    },
                                    if (replacing && privateSaved) {
                                        "The PIN changed, but settings sync failed. Reopen settings to verify."
                                    } else {
                                        "Failed to save Control Lock. Try again."
                                    },
                                ),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            },
            onDismiss = {
                if (!childPinSaveInProgress) {
                    showChildPinSetup = false
                    pendingChildLockAction = null
                    showSettings = true
                }
            },
        )
    }
}

@Composable
private fun ChildLockPinDialog(
    title: String,
    repository: ChildLockRepository,
    onBiometricRecovery: (() -> Unit)?,
    onSuccess: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    SecurePinWindowEffect()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var verificationInProgress by remember { mutableStateOf(false) }
    var lockoutLoaded by remember(repository) { mutableStateOf(false) }
    var lockoutUntilElapsedMillis by remember(repository) { mutableLongStateOf(0L) }
    var lockoutNowElapsedMillis by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    val lockoutRemainingMillis = (lockoutUntilElapsedMillis - lockoutNowElapsedMillis).coerceAtLeast(0L)
    val lockoutRemainingSeconds = (lockoutRemainingMillis + 999L) / 1_000L
    LaunchedEffect(repository) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { repository.snapshot().lockoutUntilElapsedMillis }
        }
        loaded.onSuccess { lockoutUntilElapsedMillis = it }.onFailure {
            error = localizedText(context, "无法读取等待状态，请重试验证", "Unable to read the wait state. Try verifying again.")
        }
        lockoutNowElapsedMillis = android.os.SystemClock.elapsedRealtime()
        lockoutLoaded = true
    }
    LaunchedEffect(lockoutUntilElapsedMillis) {
        while (true) {
            lockoutNowElapsedMillis = android.os.SystemClock.elapsedRealtime()
            val remaining = lockoutUntilElapsedMillis - lockoutNowElapsedMillis
            if (remaining <= 0L) break
            delay(minOf(1_000L, remaining))
        }
    }
    fun updateLockout(deadlineElapsedMillis: Long) {
        lockoutNowElapsedMillis = android.os.SystemClock.elapsedRealtime()
        lockoutUntilElapsedMillis = deadlineElapsedMillis
    }
    fun verify() {
        if (!lockoutLoaded || verificationInProgress ||
            lockoutUntilElapsedMillis > android.os.SystemClock.elapsedRealtime()
        ) return
        if (!repository.isValidPinFormat(pin)) {
            error = localizedText(context, "请输入 4–8 位数字", "Enter 4-8 digits")
            return
        }
        verificationInProgress = true
        val submittedPin = pin
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { repository.verify(submittedPin) }
                    .getOrElse { failure ->
                        PinVerificationResult.Error(failure.javaClass.simpleName.take(80))
                    }
            }
            verificationInProgress = false
            when (result) {
                PinVerificationResult.Success -> onSuccess()
                PinVerificationResult.NotConfigured -> {
                    error = localizedText(
                        context,
                        "管控锁配置不可用",
                        "Control Lock is unavailable",
                    )
                }
                is PinVerificationResult.Rejected -> {
                    updateLockout(0L)
                    error = localizedText(context, "PIN 不正确", "Incorrect PIN")
                    android.util.Log.w("TimeStopChildLock", "Manager PIN rejected")
                    DiagnosticsRepository(context).append(
                        "WARN",
                        context.packageName,
                        "MANAGER_PIN_REJECTED",
                        "reason=incorrect_pin",
                    )
                }
                is PinVerificationResult.Locked -> {
                    updateLockout(result.lockoutUntilElapsedMillis)
                    error = ""
                    android.util.Log.w(
                        "TimeStopChildLock",
                        "Manager PIN locked; remainingMs=${result.remainingMillis}",
                    )
                    DiagnosticsRepository(context).append(
                        "WARN",
                        context.packageName,
                        "MANAGER_PIN_LOCKED_OUT",
                        "remainingMs=${result.remainingMillis}",
                    )
                }
                is PinVerificationResult.Error -> {
                    error = localizedText(
                        context,
                        "PIN 验证异常，请重试",
                        "PIN verification failed. Try again.",
                    )
                    android.util.Log.e(
                        "TimeStopChildLock",
                        "Manager PIN verification failed: ${result.cause}",
                    )
                    DiagnosticsRepository(context).append(
                        "ERROR",
                        context.packageName,
                        "MANAGER_PIN_VERIFY_ERROR",
                        "cause=${result.cause.take(80)}",
                    )
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    localizedText(
                        context,
                        "请输入 4–8 位数字 PIN。连续输错会触发递增等待。",
                        "Enter the 4-8 digit PIN. Repeated failures trigger escalating delays.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                TextField(
                    value = pin,
                    onValueChange = {
                        pin = it.filter(Char::isDigit).take(ChildLockRepository.MAX_PIN_LENGTH)
                        error = ""
                    },
                    singleLine = true,
                    label = { Text("PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    keyboardActions = KeyboardActions(onDone = { verify() }),
                    isError = error.isNotBlank() || lockoutRemainingMillis > 0L,
                    supportingText = if (lockoutRemainingMillis > 0L) {
                        {
                            Text(
                                localizedText(
                                    context,
                                    "$lockoutRemainingSeconds 秒后再试",
                                    "Try again in $lockoutRemainingSeconds seconds",
                                ),
                            )
                        }
                    } else if (error.isNotBlank()) ({ Text(error) }) else null,
                    enabled = lockoutLoaded && !verificationInProgress && lockoutRemainingMillis == 0L,
                )
                if (onBiometricRecovery != null) {
                    TextButton(onClick = onBiometricRecovery) {
                        Text(
                            localizedText(
                                context,
                                "忘记 PIN？使用指纹/强生物识别重设",
                                "Forgot PIN? Reset with a strong biometric",
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = ::verify,
                enabled = lockoutLoaded && !verificationInProgress &&
                    lockoutRemainingMillis == 0L &&
                    pin.length in ChildLockRepository.MIN_PIN_LENGTH..
                    ChildLockRepository.MAX_PIN_LENGTH,
            ) {
                Text(
                    if (verificationInProgress) {
                        localizedText(context, "正在验证…", "Verifying…")
                    } else {
                        localizedText(context, "验证", "Verify")
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(localizedText(context, "取消", "Cancel")) }
        },
    )
}

/**
 * T07：管控锁意图为开启但私有 PIN 记录缺失时的阻断提示。
 * 只有设备凭据验证通过才提供重建入口；没有可用凭据时只提示联系设备管理员。
 */
@Composable
private fun ChildLockStateInconsistentDialog(
    credentialAvailable: Boolean,
    onRebuild: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.child_lock_inconsistent_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.child_lock_inconsistent_body),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    if (credentialAvailable) {
                        stringResource(R.string.child_lock_inconsistent_verify_hint)
                    } else {
                        stringResource(R.string.child_lock_inconsistent_no_credential)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            if (credentialAvailable) {
                Button(onClick = onRebuild) {
                    Text(stringResource(R.string.child_lock_rebuild_action))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun ChildLockPinSetupDialog(
    replacing: Boolean,
    saving: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    SecurePinWindowEffect()
    var pin by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    val valid = pin.length in ChildLockRepository.MIN_PIN_LENGTH..
        ChildLockRepository.MAX_PIN_LENGTH && pin == confirmation
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = {
            Text(
                localizedText(
                    context,
                    if (replacing) "设置新 PIN" else "创建管控锁 PIN",
                    if (replacing) "Set a new PIN" else "Create a Control Lock PIN",
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    localizedText(
                        context,
                        "PIN 必须为 4–8 位数字。时停不会保存或显示原 PIN。",
                        "The PIN must contain 4-8 digits. Time Stop never stores or displays the original PIN.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                TextField(
                    value = pin,
                    onValueChange = {
                        pin = it.filter(Char::isDigit).take(ChildLockRepository.MAX_PIN_LENGTH)
                    },
                    label = { Text(localizedText(context, "新 PIN", "New PIN")) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    enabled = !saving,
                )
                TextField(
                    value = confirmation,
                    onValueChange = {
                        confirmation = it.filter(Char::isDigit)
                            .take(ChildLockRepository.MAX_PIN_LENGTH)
                    },
                    label = { Text(localizedText(context, "再次输入 PIN", "Confirm PIN")) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    isError = confirmation.isNotEmpty() && confirmation != pin,
                    supportingText = if (confirmation.isNotEmpty() && confirmation != pin) {
                        { Text(localizedText(context, "两次输入不一致", "PINs do not match")) }
                    } else null,
                    enabled = !saving,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(pin) }, enabled = valid && !saving) {
                Text(
                    if (saving) {
                        localizedText(context, "正在保存…", "Saving…")
                    } else {
                        localizedText(context, "保存", "Save")
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) {
                Text(localizedText(context, "取消", "Cancel"))
            }
        },
    )
}

@Composable
private fun SecurePinWindowEffect() {
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(activity) {
        val decor = activity.window.decorView
        val previousAutofill = decor.importantForAutofill
        activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        decor.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        onDispose {
            activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            decor.importantForAutofill = previousAutofill
        }
    }
}

private enum class MainSection(val label: String) {
    HOME("首页"),
    APPS("应用"),
    GROUPS("分组"),
    STATS("统计"),
}

@Composable
private fun XingzhouNavigation(selectedSection: MainSection, onSelect: (MainSection) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column {
            Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 8.dp)) {
                MainSection.entries.forEach { section ->
                    val selected = selectedSection == section
                    Column(
                        Modifier.weight(1f).selectable(
                            selected = selected,
                            role = androidx.compose.ui.semantics.Role.Tab,
                            onClick = { onSelect(section) },
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 2.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                section.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.fillMaxWidth(.68f),
                            thickness = 2.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeDashboard(
    modifier: Modifier,
    protection: ProtectionPresentationSnapshot,
    onOpenProtection: () -> Unit,
    enabledCount: Int,
    todayTotalMillis: Long,
    statsEnabled: Boolean,
    usageAccessGranted: Boolean,
    onRequestUsageAccess: () -> Unit,
    onManageApps: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenPomodoro: () -> Unit,
) {
    val context = LocalContext.current
    var showCountHelp by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            DashboardActionCard(
                iconKey = "settings",
                title = protectionPresentationTitle(context, protection),
                description = if (protection.selectedMode == ProtectionMode.XPOSED && protection.targetCount > 0)
                    protectionVerificationCounts(context, protection)
                else localizedText(context, "查看保护状态与设置", "View protection status and settings"),
                onClick = onOpenProtection,
            )
        }
        item {
            DashboardActionCard(
                iconKey = "timer",
                title = localizedText(context, "番茄钟", "Pomodoro"),
                description = localizedText(context, "专注期间临时阻止受管控应用启动", "Temporarily block managed apps during focus sessions"),
                onClick = onOpenPomodoro,
            )
        }
        item {
            DashboardActionCard(
                iconKey = "apps",
                title = "管理应用",
                description = "选择需要管控的应用并设置时间限制",
                onClick = onManageApps,
            )
        }
        if (statsEnabled && !usageAccessGranted) {
            item {
                UsageAccessCard(onRequestUsageAccess)
            }
        }
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DashboardMetricCard(
                    modifier = Modifier.fillMaxWidth(),
                    iconKey = "timer",
                    symbolColor = MaterialTheme.colorScheme.tertiary,
                    value = formatDashboardDuration(todayTotalMillis),
                    label = "今日总使用",
                    onClick = onOpenStats,
                )
                DashboardMetricCard(
                    modifier = Modifier.fillMaxWidth(),
                    iconKey = "apps",
                    symbolColor = MaterialTheme.colorScheme.primary,
                    value = "$enabledCount 个",
                    label = "管控应用数",
                    onClick = onManageApps,
                )
            }
        }
        item {
            TextButton(onClick = { showCountHelp = !showCountHelp }) { Text(localizedText(context, "统计说明", "About these statistics")) }
            if (showCountHelp) Text(
                "今日限制触发按自然日重置；同一额度或时段事件反复进入只记录一次。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Text("快捷操作", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        item {
            DashboardActionCard(
                iconKey = "stats",
                title = "使用统计",
                description = "查看各应用今天的使用时长记录",
                onClick = onOpenStats,
            )
        }
        item {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenGuide,
                ) {
                    FunctionIcon("help", Modifier.size(20.dp)); Spacer(Modifier.size(6.dp))
                    Text(
                        localizedText(context, "使用指南", "User guide"),
                    )
                }
                OutlinedButton(
                    onClick = onOpenLogs,
                ) {
                    FunctionIcon("history", Modifier.size(20.dp)); Spacer(Modifier.size(6.dp))
                    Text("诊断日志")
                }
            }
        }
    }
}

private fun protectionVerificationCounts(context: Context, status: ProtectionPresentationSnapshot): String = localizedText(
    context,
    "已验证 ${status.verifiedCount} · 曾验证 ${status.historicalCount} · 待确认 ${status.pendingCount} · 未受保护 ${status.unprotectedCount}",
    "Verified ${status.verifiedCount} · Historical ${status.historicalCount} · Pending ${status.pendingCount} · Unprotected ${status.unprotectedCount}",
)

private fun protectionPresentationTitle(
    context: Context,
    presentation: ProtectionPresentationSnapshot,
): String = when (presentation.state) {
    ProtectionPresentationState.NO_TARGETS -> localizedText(context, "尚未配置管控应用", "No managed apps configured")
    ProtectionPresentationState.XPOSED_SCOPE_READY -> localizedText(context, "LSPosed Hook 待验证", "LSPosed Hook is awaiting verification")
    ProtectionPresentationState.XPOSED_HOOK_VERIFIED -> localizedText(context, "LSPosed Hook 已验证", "LSPosed Hook verified")
    ProtectionPresentationState.XPOSED_WAITING_VERIFICATION -> localizedText(context, "LSPosed Hook 待验证", "LSPosed Hook is awaiting verification")
    ProtectionPresentationState.XPOSED_REPAIR_REQUIRED -> localizedText(context, "LSPosed Hook 需要处理", "LSPosed Hook needs attention")
    ProtectionPresentationState.ACCESSIBILITY_RUNNING -> localizedText(context, "普通保护运行中", "Basic protection is running")
    ProtectionPresentationState.ACCESSIBILITY_SHIZUKU_RUNNING -> localizedText(context, "普通保护 + Shizuku 强停增强", "Basic protection + Shizuku force-stop")
    ProtectionPresentationState.ACCESSIBILITY_SHIZUKU_FALLBACK -> localizedText(context, "普通保护运行中", "Basic protection is running")
    ProtectionPresentationState.ACCESSIBILITY_NOT_READY -> localizedText(context, "普通保护尚未就绪", "Basic protection is not ready")
}

private fun protectionPresentationDetail(
    context: Context,
    presentation: ProtectionPresentationSnapshot,
    frameworkConnected: Boolean,
    snapshotStale: Boolean,
): String = when (presentation.state) {
    ProtectionPresentationState.NO_TARGETS -> localizedText(context, "保存规则后，这里会显示真实执行链路。", "The actual controller appears here after a rule is saved.")
    ProtectionPresentationState.XPOSED_SCOPE_READY -> localizedText(context, "目标应用已加入作用域，打开目标应用后即可验证 Hook。", "Targets are in scope. Open a target app to verify the Hook.")
    ProtectionPresentationState.XPOSED_HOOK_VERIFIED -> localizedText(context, "当前版本 Hook 已验证，普通保护不会重复接管。", "The current Hook is verified; basic protection will not take over.")
    ProtectionPresentationState.XPOSED_WAITING_VERIFICATION -> localizedText(
        context,
        when {
            snapshotStale -> "LSPosed 快照已过期，暂时无法直读；不会误报未加入作用域。"
            !frameworkConnected -> "当前无法直读作用域；打开管控应用后可通过 Hook 心跳验证。"
            else -> "等待目标应用打开并完成 Hook 验证，当前状态未知，不代表未生效。"
        },
        when {
            snapshotStale -> "The LSPosed snapshot is stale; scope is not reported missing."
            !frameworkConnected -> "Scope cannot be read directly. Open a target app to verify via Hook heartbeat."
            else -> "Waiting for a target app to open and verify the Hook. This is unknown, not inactive."
        },
    )
    ProtectionPresentationState.XPOSED_REPAIR_REQUIRED -> localizedText(context, "仅列出明确未加入作用域、Hook 版本过旧或加载失败的应用。", "Only confirmed scope omissions, outdated Hooks, or Hook load failures are listed.")
    ProtectionPresentationState.ACCESSIBILITY_RUNNING -> localizedText(context, "无障碍识别前台，使用情况访问校准计时，到限使用管控页。", "Accessibility detects foreground apps, Usage Access calibrates timing, and limits use the standalone page.")
    ProtectionPresentationState.ACCESSIBILITY_SHIZUKU_RUNNING -> localizedText(context, "普通保护负责计时，Shizuku 已就绪并优先执行强停。", "Basic protection tracks time and Shizuku is ready to force-stop.")
    ProtectionPresentationState.ACCESSIBILITY_SHIZUKU_FALLBACK -> localizedText(context, "Shizuku 未就绪，基础计时仍生效；到限后回退管控页。", "Shizuku is not ready. Basic timing works and limits fall back to the standalone page.")
    ProtectionPresentationState.ACCESSIBILITY_NOT_READY -> localizedText(context, "请完成无障碍连接和使用情况访问授权。", "Connect accessibility and grant Usage Access.")
}

@Composable
private fun UsageAccessCard(onRequestUsageAccess: () -> Unit) {
    val healthColors = LocalTimeStopExtendedColors.current
    Card(
        colors = CardDefaults.cardColors(
            containerColor = healthColors.warningContainer,
            contentColor = healthColors.onWarningContainer,
        ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("需要使用情况访问权限", fontWeight = FontWeight.Bold)
            Text(
                "授权后由 Android 系统提供今日使用时长；统计页按需读取，普通保护仅在前台切换或额度校验时读取，不需要前台常驻服务。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onRequestUsageAccess) { Text("去授权") }
        }
    }
}

@Composable
private fun FunctionIcon(
    iconKey: String,
    modifier: Modifier = Modifier.size(26.dp),
    tint: Color = MaterialTheme.colorScheme.primary,
) = com.liuml.apptimelimiter.ui.FunctionIcon(iconKey, modifier, tint)

@Composable
private fun DashboardMetricCard(
    modifier: Modifier,
    iconKey: String,
    symbolColor: Color,
    value: String,
    label: String,
    onClick: () -> Unit,
) {
    XingzhouDashboardRow(modifier, iconKey, symbolColor, label, onClick) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DashboardActionCard(
    iconKey: String,
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    XingzhouDashboardRow(Modifier.fillMaxWidth(), iconKey, MaterialTheme.colorScheme.primary, title, onClick) {
        Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun XingzhouDashboardRow(
    modifier: Modifier,
    iconKey: String,
    tint: Color,
    title: String,
    onClick: () -> Unit,
    supporting: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FunctionIcon(iconKey, Modifier.size(24.dp), tint)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    supporting()
                }
                FunctionIcon("chevron", Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun UsageStatisticsScreen(
    modifier: Modifier,
    apps: List<InstalledApp>,
    summaries: List<AppUsageSummary>,
    totalMillis: Long,
    totalSource: StatisticsTotalSource?,
    clearInProgress: Boolean,
    selectedDate: LocalDate,
    loading: Boolean,
    controlledPackages: Set<String>,
    statsEnabled: Boolean,
    usageAccessGranted: Boolean,
    statisticsError: String?,
    showSystemApps: Boolean,
    systemPackages: Set<String>,
    themeColor: AppThemeColor,
    onRequestUsageAccess: () -> Unit,
    onOpenWeeklyReport: () -> Unit,
    onToggleShowSystemApps: () -> Unit,
    onDateChange: (LocalDate) -> Unit,
    onOpenApp: (InstalledApp) -> Unit,
    onClear: () -> Unit,
) {
    val healthColors = LocalTimeStopExtendedColors.current
    val context = LocalContext.current
    val appByPackage = remember(apps, showSystemApps) {
        apps.filter { showSystemApps || !it.isSystemApp }
            .associateBy(InstalledApp::packageName)
    }
    val visibleSummaries = remember(summaries, systemPackages, showSystemApps) {
        StatisticsDisplayPolicy.filter(summaries, systemPackages, showSystemApps)
    }
    // Historical usage can outlive the launchable-app snapshot; retain package labels for
    // details. Actual bitmap availability determines whether a package joins Other.
    val chartAppsByPackage = remember(appByPackage, visibleSummaries) {
        buildMap {
            putAll(appByPackage)
            visibleSummaries.forEach { summary ->
                putIfAbsent(
                    summary.packageName,
                    InstalledApp(
                        label = summary.packageName,
                        packageName = summary.packageName,
                        isSystemApp = false,
                    ),
                )
            }
        }
    }
    val sorted = visibleSummaries.sortedWith(
        compareByDescending<AppUsageSummary> { it.packageName in controlledPackages }
            .thenByDescending { it.durationMillis }
            .thenByDescending { it.lastUsedAtMillis },
    )
    val chartColors = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.tertiary,
        healthColors.info,
        healthColors.success,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.error,
        MaterialTheme.colorScheme.outline,
    )
    val launchCount = visibleSummaries.sumOf { it.launchCount.coerceAtLeast(0) }
    val limitHitCount = visibleSummaries.sumOf { it.limitHitCount.coerceAtLeast(0) }
    val controlledCount = visibleSummaries.count { it.packageName in controlledPackages }
    val recordedCount = visibleSummaries.count { it.durationMillis > 0L || it.launchCount > 0 || it.limitHitCount > 0 }
    val today = LocalDate.now()
    val canGoPrevious = StatisticsDateRangePolicy.canSelect(selectedDate.minusDays(1L), today)
    val canGoNext = StatisticsDateRangePolicy.canSelect(selectedDate.plusDays(1L), today)
    var showDatePicker by remember { mutableStateOf(false) }
    var showDataActions by remember { mutableStateOf(false) }
    var confirmClearStatistics by remember { mutableStateOf(false) }
    var selectedChartPackage by rememberSaveable(selectedDate, showSystemApps) { mutableStateOf<String?>(null) }
    val selectedChartSummary = visibleSummaries.firstOrNull {
        it.packageName == selectedChartPackage
    }
    LaunchedEffect(showDatePicker) {
        if (!showDatePicker) return@LaunchedEffect
        val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val themedContext = ContextThemeWrapper(
            context,
            when (themeColor) {
                AppThemeColor.GREEN -> if (dark) {
                    R.style.Theme_AppTimeLimiter_TimePicker_Green_Dark
                } else {
                    R.style.Theme_AppTimeLimiter_TimePicker_Green_Light
                }
                AppThemeColor.BLUE -> if (dark) {
                    R.style.Theme_AppTimeLimiter_TimePicker_Blue_Dark
                } else {
                    R.style.Theme_AppTimeLimiter_TimePicker_Blue_Light
                }
                AppThemeColor.PURPLE -> if (dark) {
                    R.style.Theme_AppTimeLimiter_TimePicker_Purple_Dark
                } else {
                    R.style.Theme_AppTimeLimiter_TimePicker_Purple_Light
                }
            },
        )
        val dialog = DatePickerDialog(
            themedContext,
            { _, year, month, day ->
                onDateChange(LocalDate.of(year, month + 1, day))
                showDatePicker = false
            },
            selectedDate.year,
            selectedDate.monthValue - 1,
            selectedDate.dayOfMonth,
        )
        dialog.datePicker.minDate = today.minusDays(StatisticsDateRangePolicy.MAX_HISTORY_DAYS - 1L)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        dialog.datePicker.maxDate = System.currentTimeMillis()
        dialog.setOnDismissListener { showDatePicker = false }
        dialog.show()
        // Keep the platform calendar, but constrain the dialog so it does not dominate the
        // statistics page on large screens or become an oversized vendor-specific sheet.
        val density = context.resources.displayMetrics.density
        val maxWidth = (360f * density).toInt()
        val horizontalMargin = (32f * density).toInt()
        val screenWidth = context.resources.displayMetrics.widthPixels
        val dialogWidth = minOf(maxWidth, (screenWidth - horizontalMargin).coerceAtLeast(280))
        dialog.window?.apply {
            setBackgroundDrawable(
                GradientDrawable().apply {
                    cornerRadius = 24f * density
                    setColor(
                        if (dark) AndroidColor.rgb(31, 36, 33)
                        else AndroidColor.rgb(248, 251, 248),
                    )
                },
            )
            setLayout(dialogWidth, WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!statsEnabled) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = healthColors.warningContainer,
                        contentColor = healthColors.onWarningContainer,
                    ),
                ) {
                    Text(
                        "使用统计展示已关闭；应用分组仍会保留共享额度所需的内部时长。",
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else if (!usageAccessGranted) {
            item {
                UsageAccessCard(onRequestUsageAccess)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    localizedText(context, "使用统计", "Usage statistics"),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    localizedText(context, "展示所选日期的应用使用情况", "App usage for the selected date"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onOpenWeeklyReport) {
                    FunctionIcon("calendar", Modifier.size(20.dp)); Spacer(Modifier.size(6.dp))
                    Text(localizedText(context, "查看时间周报", "View weekly report"))
                }
            }
        }
        item {
            statisticsError?.let { error ->
                Text(
                    localizedText(
                        context,
                        "统计读取失败，已保留上次结果（$error）",
                        "Could not load statistics; showing the previous result ($error)",
                    ),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    localizedText(context, "显示系统应用", "Show system apps"),
                    style = MaterialTheme.typography.labelLarge,
                )
                Switch(checked = showSystemApps, onCheckedChange = { onToggleShowSystemApps() })
            }
        }
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(12.dp),
            ) {
                Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        enabled = canGoPrevious,
                        modifier = Modifier.semantics {
                            contentDescription = localizedText(context,
                                "前一天，${selectedDate.minusDays(1L)}", "Previous day, ${selectedDate.minusDays(1L)}")
                        },
                        onClick = { onDateChange(selectedDate.minusDays(1L)) },
                    ) {
                        FunctionIcon("back", Modifier.size(24.dp))
                    }
                    TextButton(
                        onClick = { showDatePicker = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                localizedText(context, "统计日期", "Statistics date"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(selectedDate.toString(), fontWeight = FontWeight.SemiBold)
                        }
                    }
                    TextButton(
                        enabled = canGoNext,
                        modifier = Modifier.semantics {
                            contentDescription = localizedText(context,
                                "后一天，${selectedDate.plusDays(1L)}", "Next day, ${selectedDate.plusDays(1L)}")
                        },
                        onClick = { onDateChange(selectedDate.plusDays(1L)) },
                    ) {
                        FunctionIcon("chevron", Modifier.size(24.dp))
                    }
                }
            }
        }
        item {
            if (loading) {
                Box(Modifier.fillMaxWidth().height(250.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                StatisticsRingOverview(
                    modifier = Modifier.fillMaxWidth(),
                    totalMillis = totalMillis,
                    summaries = visibleSummaries,
                    periodLabel = selectedDate.toString(),
                    appsByPackage = chartAppsByPackage,
                    colors = chartColors,
                    onAppClick = { selectedChartPackage = it },
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StatisticsMetric(formatDashboardDuration(totalMillis), localizedText(context, "总使用", "Usage"), Modifier.weight(1f))
                StatisticsMetric(launchCount.toString(), localizedText(context, "启动次数", "Launches"), Modifier.weight(1f))
                StatisticsMetric(limitHitCount.toString(), localizedText(context, "限制触发", "Limits"), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StatisticsMetric(controlledCount.toString(), localizedText(context, "管控应用", "Managed"), Modifier.weight(1f))
                StatisticsMetric(recordedCount.toString(), localizedText(context, "记录应用", "Recorded"), Modifier.weight(1f))
            }
            }
        }
        if (statsEnabled && !loading && statisticsError == null && totalSource != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(when (totalSource) {
                        StatisticsTotalSource.SYSTEM_EVENT_UNION -> localizedText(context,
                            "总时长按 Android 使用事件去重计算。", "Total time combines overlapping Android usage events.")
                        StatisticsTotalSource.LONGEST_APP_LOWER_BOUND -> localizedText(context,
                            "总时长至少为记录最长的单应用时长。系统事件可能缺失。", "Total time is at least the longest recorded app duration. System events may be missing.")
                        StatisticsTotalSource.SUMMED_ESTIMATE -> localizedText(context,
                            "总时长由时停记录估算。", "Total time is estimated from Time Stop records.")
                    }, style = MaterialTheme.typography.bodySmall)
                    Text(localizedText(context,
                        "分屏时应用时长可重叠。每个应用的展示时长和使用会话次数分别取两种来源中较大的值。规则配额与系统电池统计另行计算。",
                        "App durations can overlap in split screen. Displayed time and usage sessions each use the larger of the two sources. Rule quotas and Android battery statistics are calculated separately."),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { showDataActions = !showDataActions }) { Text(localizedText(context, "统计数据管理", "Manage statistics")) }
            }
            if (showDataActions) {
                Text(localizedText(context, "仅清除时停记录，不会删除系统使用记录或重置 PIN 解锁配额。", "Clears Time Stop records only; system usage and PIN quotas are unchanged."), style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = !clearInProgress, onClick = { confirmClearStatistics = true }) { Text(localizedText(context, "清除时停统计记录", "Clear Time Stop records"), color = MaterialTheme.colorScheme.error) }
            }
            }
        }
        if (sorted.isEmpty()) {
            item {
                Text(localizedText(context, "所选日期暂无应用使用记录。", "No app usage recorded for this date."), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            item {
                Text(localizedText(context, "应用明细", "App details"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            items(sorted, key = { it.packageName }) { summary ->
                val app = appByPackage[summary.packageName]
                val controlled = summary.packageName in controlledPackages
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = app != null) { app?.let(onOpenApp) }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (app != null) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { AppIcon(app) }
                        else Spacer(Modifier.size(48.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(app?.label ?: summary.packageName, Modifier.weight(1f, fill = false), fontWeight = if (controlled) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (controlled) ManagedBadge(stringResource(R.string.full_audit_rule_enabled))
                            }
                            Text(
                                localizedText(context, "启动 ${summary.launchCount} 次 · 限制触发 ${summary.limitHitCount} 次", "${summary.launchCount} launches · ${summary.limitHitCount} limits"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(formatDashboardDuration(summary.durationMillis), fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
    if (confirmClearStatistics) {
        AlertDialog(
            onDismissRequest = { confirmClearStatistics = false },
            title = { Text(localizedText(context, "清除所有时停统计记录？", "Clear all Time Stop statistics?")) },
            text = { Text(localizedText(context, "将清除全部日期的时停统计，无法撤销。系统使用记录、管控规则及 PIN 配额不受影响。", "This deletes Time Stop statistics for all dates and cannot be undone. System usage, rules and PIN quotas are unchanged.")) },
            confirmButton = { TextButton(onClick = { confirmClearStatistics = false; onClear() }) { Text(localizedText(context, "清除记录", "Clear records")) } },
            dismissButton = { TextButton(onClick = { confirmClearStatistics = false }) { Text(localizedText(context, "取消", "Cancel")) } },
        )
    }
    selectedChartSummary?.let { summary ->
        val app = appByPackage[summary.packageName]
        AlertDialog(
            onDismissRequest = { selectedChartPackage = null },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (app != null) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { AppIcon(app) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            app?.label ?: summary.packageName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            selectedDate.toString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (summary.packageName in controlledPackages) ManagedBadge(stringResource(R.string.full_audit_rule_enabled))
                }
            },
            text = {
                val usagePercent = StatisticsDisplayPolicy.ratio(
                    summary.durationMillis,
                    totalMillis,
                ) * 100f
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        summary.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatisticsDetailMetric(
                            value = formatDashboardDuration(summary.durationMillis),
                            label = localizedText(context, "使用时长", "Usage"),
                            modifier = Modifier.weight(1f),
                        )
                        StatisticsDetailMetric(
                            value = summary.launchCount.toString(),
                            label = localizedText(context, "启动次数", "Launches"),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatisticsDetailMetric(
                            value = summary.limitHitCount.toString(),
                            label = localizedText(context, "限制触发", "Limits"),
                            modifier = Modifier.weight(1f),
                        )
                        StatisticsDetailMetric(
                            value = "${usagePercent.toInt()}%",
                            label = localizedText(context, "占当日总时长", "Share of day"),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    summary.displaySources?.let { sources ->
                        Text(localizedText(context,
                            "时停统计记录 · ${formatDashboardDuration(sources.moduleRecordedMillis)} · ${sources.moduleRecordedLaunches} 次",
                            "Time Stop records · ${formatDashboardDuration(sources.moduleRecordedMillis)} · ${sources.moduleRecordedLaunches} sessions"),
                            style = MaterialTheme.typography.bodySmall)
                        val systemDuration = sources.systemEventMillis
                        val systemLaunches = sources.systemEventLaunches
                        Text(if (systemDuration != null && systemLaunches != null) localizedText(context,
                            "Android 使用事件 · ${formatDashboardDuration(systemDuration)} · ${systemLaunches} 次",
                            "Android usage events · ${formatDashboardDuration(systemDuration)} · ${systemLaunches} sessions")
                        else localizedText(context, "Android 使用事件未读到", "Android usage events unavailable"),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        localizedText(
                            context,
                            if (summary.packageName in controlledPackages) "已配置管控规则" else "未配置管控规则",
                            if (summary.packageName in controlledPackages) "Control rules configured" else "No control rules configured",
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    selectedChartPackage = null
                    app?.let(onOpenApp)
                }) { Text(localizedText(context, "查看规则", "View rules")) }
            },
            dismissButton = {
                TextButton(onClick = { selectedChartPackage = null }) { Text(localizedText(context, "关闭", "Close")) }
            },
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun WeeklyReportScreen(
    apps: List<InstalledApp>,
    controlledPackages: Set<String>,
    weekStart: LocalDate,
    usageStatsRepository: UsageStatsRepository,
    deviceUsageStatsRepository: DeviceUsageStatsRepository,
    usageAccessGranted: Boolean,
    usageRevision: Int,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    BackHandler(onBack = onBack)
    val packages = remember(apps) { apps.mapTo(linkedSetOf(), InstalledApp::packageName) }
    var showPrevious by rememberSaveable { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<WeeklyReport?>(null) }
    var selectedWeeklyPackage by rememberSaveable(showPrevious, weekStart) { mutableStateOf<String?>(null) }
    val weeklyCache = remember { WeeklyReportCache() }
    val selectedStart = if (showPrevious) weekStart.minusDays(7L) else weekStart
    val cacheIdentity = remember(selectedStart, packages, usageAccessGranted, usageRevision) {
        val packageKey = packages.sorted().joinToString(",")
        "${selectedStart}|${usageAccessGranted}|$usageRevision|$packageKey"
    }
    LaunchedEffect(selectedStart, packages, usageAccessGranted, usageRevision, cacheIdentity) {
        val cacheMaxAgeMillis = if (selectedStart == weekStart) 30_000L else Long.MAX_VALUE
        weeklyCache.get(cacheIdentity, System.currentTimeMillis(), cacheMaxAgeMillis)?.let {
            report = it
            loading = false
            error = null
            return@LaunchedEffect
        }
        loading = true
        val result = runCatching {
            withContext(Dispatchers.IO) {
                fun loadWeek(start: LocalDate): WeeklyReport {
                    val end = minOf(start.plusDays(6L), LocalDate.now())
                    val module = usageStatsRepository.summariesBetween(start, end, packages)
                    val days = (0L..6L).map { offset ->
                        val date = start.plusDays(offset)
                        if (date.isAfter(LocalDate.now())) {
                            WeeklyReportDay(date, emptyList(), 0L)
                        } else {
                            val system = if (usageAccessGranted) deviceUsageStatsRepository.statisticsSnapshot(packages, date) else CalculatedUsageSnapshot()
                            val summaries = apps.map { app ->
                                val hook = module[date].orEmpty().firstOrNull { it.packageName == app.packageName }
                                    ?: AppUsageSummary(app.packageName, 0L, 0, 0, 0L)
                                val device = system.summaries[app.packageName]
                                hook.copy(
                                    durationMillis = maxOf(hook.durationMillis, device?.durationMillis ?: 0L),
                                    launchCount = UsageSummaryMergePolicy.authoritativeLaunchCount(hook.launchCount, device?.launchCount),
                                    lastUsedAtMillis = maxOf(hook.lastUsedAtMillis, device?.lastUsedAtMillis ?: 0L),
                                )
                            }.filter { it.durationMillis > 0L || it.launchCount > 0 || it.limitHitCount > 0 || it.reminderCount > 0 || it.parentUnlockCount > 0 }
                            val total = UsageSummaryMergePolicy.authoritativeTotalDuration(
                                summaries.map(AppUsageSummary::durationMillis),
                                system.totalDurationMillis.takeIf { usageAccessGranted },
                                24L * 60L * 60L * 1000L,
                            )
                            WeeklyReportDay(date, summaries, total)
                        }
                    }
                    return WeeklyReport(start, days)
                }
                val loaded = loadWeek(selectedStart)
                val previous = loadWeek(selectedStart.minusDays(7L))
                loaded.copy(previousWeekTotalDurationMillis = previous.totalDurationMillis)
            }
        }
        result.onSuccess {
            weeklyCache.put(cacheIdentity, it, System.currentTimeMillis())
            report = it
            error = null
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            error = it.javaClass.simpleName
        }
        loading = false
    }
    val current = report
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(localizedText(context, "时间周报", "Weekly report")) },
                navigationIcon = { TextButton(onClick = onBack) {
                    FunctionIcon("back", Modifier.size(24.dp).semantics {
                        contentDescription = localizedText(context, "返回统计", "Back to statistics")
                    })
                } },
                actions = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = !showPrevious, onClick = { showPrevious = false }, label = { Text(localizedText(context, "本周", "This week")) })
                        FilterChip(selected = showPrevious, onClick = { showPrevious = true }, label = { Text(localizedText(context, "上周", "Last week")) })
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text(
                    current?.let { "${it.weekStart} - ${it.weekEnd}" } ?: "${selectedStart} - ${selectedStart.plusDays(6L)}",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (loading) item { Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            error?.let { message -> item { Text("${localizedText(context, "统计读取失败", "Could not load report")}: $message", color = MaterialTheme.colorScheme.error) } }
            current?.let { value ->
                item {
                    WeeklyReportOverview(value, apps, context) { selectedWeeklyPackage = it }
                }
                item { WeeklyReportBarChart(value, context) }
                item { WeeklyReportInsights(value, apps, context) }
                item { WeeklyReportTopList("TOP 3 使用时长", "TOP 3 usage", value, controlledPackages, apps, context) { _, summary -> summary.durationMillis } }
                item { WeeklyReportTopList("TOP 3 启动", "TOP 3 launches", value, controlledPackages, apps, context) { _, summary -> summary.launchCount.toLong() } }
                item { WeeklyReportTopList("TOP 3 限制触发", "TOP 3 limits", value, controlledPackages, apps, context) { _, summary -> summary.limitHitCount.toLong() } }
                item { WeeklyReportTopList("TOP 3 时停提醒", "TOP 3 reminders", value, controlledPackages, apps, context) { _, summary -> summary.reminderCount.toLong() } }
                item { WeeklyReportTopList("TOP 3 PIN 解锁", "TOP 3 PIN unlocks", value, controlledPackages, apps, context) { _, summary -> summary.parentUnlockCount.toLong() } }
            }
        }
    }
    val selectedWeeklySummary = current?.let { reportValue ->
        weeklyAggregateSummaries(reportValue).firstOrNull { it.packageName == selectedWeeklyPackage }
    }
    selectedWeeklySummary?.let { summary ->
        val app = apps.firstOrNull { it.packageName == summary.packageName }
        AlertDialog(
            onDismissRequest = { selectedWeeklyPackage = null },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (app != null) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { AppIcon(app) }
                    Column(Modifier.weight(1f)) {
                        Text(app?.label ?: summary.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${current?.weekStart} - ${current?.weekEnd}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (summary.packageName in controlledPackages) ManagedBadge(stringResource(R.string.full_audit_rule_enabled))
                }
            },
            text = {
                val weekTotal = current?.totalDurationMillis ?: 0L
                val share = StatisticsDisplayPolicy.ratio(summary.durationMillis, weekTotal) * 100f
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(summary.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatisticsDetailMetric(formatDashboardDuration(summary.durationMillis), localizedText(context, "所选周使用", "Selected week usage"), Modifier.weight(1f))
                        StatisticsDetailMetric(summary.launchCount.toString(), localizedText(context, "启动次数", "Launches"), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatisticsDetailMetric(summary.limitHitCount.toString(), localizedText(context, "限制触发", "Limits"), Modifier.weight(1f))
                        StatisticsDetailMetric("${share.toInt()}%", localizedText(context, "占所选周总时长", "Share of selected week"), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatisticsDetailMetric(summary.reminderCount.toString(), localizedText(context, "时停提醒", "Reminders"), Modifier.weight(1f))
                        StatisticsDetailMetric(summary.parentUnlockCount.toString(), localizedText(context, "PIN 解锁", "PIN unlocks"), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatisticsDetailMetric(summary.extensionCount.toString(), localizedText(context, "延时次数", "Extensions"), Modifier.weight(1f))
                        Spacer(Modifier.weight(1f))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedWeeklyPackage = null }) { Text(localizedText(context, "关闭", "Close")) }
            },
        )
    }
}

@Composable
private fun WeeklyReportInsights(
    report: WeeklyReport,
    apps: List<InstalledApp>,
    context: Context,
) {
    val insights = remember(report, apps) {
        WeeklyReportInsightPolicy.insights(report, apps.associate { it.packageName to it.label })
    }
    if (insights.isEmpty()) return
    Surface(
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(localizedText(context, "本期建议", "Suggestions for this week"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            insights.forEach { insight ->
                Text(
                    text = localizedText(context, insight.zh, insight.en),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun weeklyAggregateSummaries(report: WeeklyReport): List<AppUsageSummary> = report.summaries
    .groupBy(AppUsageSummary::packageName)
    .map { (packageName, values) ->
        AppUsageSummary(
            packageName = packageName,
            durationMillis = values.sumOf { it.durationMillis.coerceAtLeast(0L) },
            launchCount = values.sumOf { it.launchCount.coerceAtLeast(0) },
            limitHitCount = values.sumOf { it.limitHitCount.coerceAtLeast(0) },
            lastUsedAtMillis = values.maxOfOrNull { it.lastUsedAtMillis } ?: 0L,
            reminderCount = values.sumOf { it.reminderCount.coerceAtLeast(0) },
            parentUnlockCount = values.sumOf { it.parentUnlockCount.coerceAtLeast(0) },
            extensionCount = values.sumOf { it.extensionCount.coerceAtLeast(0) },
        )
    }

@Composable
private fun WeeklyReportOverview(
    report: WeeklyReport,
    apps: List<InstalledApp>,
    context: Context,
    onAppClick: (String) -> Unit,
) {
    val aggregate = weeklyAggregateSummaries(report)
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(localizedText(context, "使用概览", "Usage overview"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(formatDashboardDuration(report.totalDurationMillis), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            val delta = report.totalDurationMillis - report.previousWeekTotalDurationMillis
            Text(localizedText(context, "较上一周 ${if (delta >= 0L) "+" else "-"}${formatDashboardDuration(kotlin.math.abs(delta))}", "vs previous week ${if (delta >= 0L) "+" else "-"}${formatDashboardDuration(kotlin.math.abs(delta))}"))
            StatisticsRingOverview(
                modifier = Modifier.fillMaxWidth(),
                totalMillis = report.totalDurationMillis,
                summaries = aggregate,
                periodLabel = "${report.weekStart} - ${report.weekEnd}",
                appsByPackage = apps.associateBy(InstalledApp::packageName),
                colors = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.error),
                onAppClick = onAppClick,
            )
        }
    }
}

@Composable
private fun WeeklyReportBarChart(report: WeeklyReport, context: Context) {
    val maxValue = report.days.maxOfOrNull { it.totalDurationMillis }?.coerceAtLeast(1L) ?: 1L
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(localizedText(context, "每日使用", "Daily usage"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                report.days.forEach { day ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                        Box(Modifier.fillMaxWidth().height((120f * day.totalDurationMillis / maxValue).dp.coerceAtLeast(2.dp)).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
                        Text(day.date.dayOfMonth.toString(), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun WeeklyReportTopList(
    titleZh: String,
    titleEn: String,
    report: WeeklyReport,
    controlledPackages: Set<String>,
    apps: List<InstalledApp>,
    context: Context,
    selector: (WeeklyReportDay, AppUsageSummary) -> Long,
) {
    val top = WeeklyReportPolicy.top(report.days, selector)
    val appMap = apps.associateBy(InstalledApp::packageName)
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(localizedText(context, titleZh, titleEn), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (top.isEmpty()) Text(localizedText(context, "暂无记录", "No data"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            top.forEach { metric ->
                val app = appMap[metric.packageName]
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (app != null) Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) { AppIcon(app) } else Spacer(Modifier.size(38.dp))
                    Text(app?.label ?: metric.packageName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (metric.packageName in controlledPackages) FontWeight.Bold else FontWeight.Normal)
                    val displayValue = if (titleZh.contains("使用时长")) {
                        formatDashboardDuration(metric.value)
                    } else {
                        metric.value.toString()
                    }
                    Text(displayValue, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun StatisticsDetailMetric(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(value, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StatisticsMetric(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun StatisticsRingOverview(
    modifier: Modifier,
    totalMillis: Long,
    summaries: List<AppUsageSummary>,
    periodLabel: String,
    appsByPackage: Map<String, InstalledApp>,
    colors: List<Color>,
    onAppClick: (String) -> Unit,
) {
    val context = LocalContext.current
    val iconPixels = with(LocalDensity.current) { 36.dp.roundToPx() }
    val ringEntries = remember(summaries) {
        StatisticsRingPolicy.normalize(summaries.map { RingUsage(it.packageName, it.durationMillis) })
    }
    val packages = remember(ringEntries) { StatisticsRingPolicy.iconCandidates(ringEntries) }
    val ringSummaries = remember(summaries, ringEntries) {
        val byPackage = summaries.groupBy { it.packageName }
        ringEntries.map { entry ->
            val values = byPackage.getValue(entry.packageName)
            // Counters are Int; accumulating a List of nonnegative Ints in Long is safe.
            fun count(selector: (AppUsageSummary) -> Int): Int = values
                .sumOf { selector(it).coerceAtLeast(0).toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            values.first().copy(
                durationMillis = entry.durationMillis,
                launchCount = count { it.launchCount },
                limitHitCount = count { it.limitHitCount },
                reminderCount = count { it.reminderCount },
                parentUnlockCount = count { it.parentUnlockCount },
                extensionCount = count { it.extensionCount },
            )
        }
    }
    var bitmaps by remember(packages, iconPixels) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(packages, iconPixels) {
        bitmaps = withContext(Dispatchers.IO) {
            packages.mapNotNull { packageName ->
                runCatching {
                    packageName to context.packageManager.getApplicationIcon(packageName)
                        .toBitmap(iconPixels, iconPixels).asImageBitmap()
                }.getOrNull()
            }.toMap()
        }
    }
    var showOther by remember(periodLabel) { mutableStateOf(false) }
    val currentOnAppClick by rememberUpdatedState(onAppClick)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Keep enough clear space around the ring for icons. The previous radius was larger
        // than the container and used segment midpoints, so short segments collided or clipped.
        val containerSize = minOf(maxWidth, 360.dp).coerceAtLeast(0.dp)
        val iconSize = if (containerSize < 280.dp) 28.dp else 36.dp
        val ringStroke = if (containerSize < 240.dp) 18.dp else 22.dp
        // Keep the complete bitmap visibly outside the stroke. Different launcher icons have
        // different transparent padding, so a 6dp mathematical gap still looked inconsistent.
        val iconGap = if (containerSize < 280.dp) 8.dp else 16.dp
        val maxSafeChartSize = (containerSize - iconSize * 2f - ringStroke - iconGap * 2f - 8.dp)
            .coerceAtLeast(0.dp)
        val chartSize = minOf(
            (containerSize - 150.dp).coerceAtLeast(100.dp),
            maxSafeChartSize,
        )
        val baseIconRadius = chartSize / 2 + ringStroke / 2 + iconSize / 2 + iconGap
        val minimumSeparation = Math.toDegrees(2 * kotlin.math.asin(
            ((iconSize.value + 8f) / (2f * baseIconRadius.value)).toDouble().coerceIn(0.0, 1.0),
        ))
        val sectors = remember(ringEntries, bitmaps, minimumSeparation) {
            StatisticsRingPolicy.sectors(
                ringEntries,
                bitmaps.keys,
                minimumSeparationDegrees = minimumSeparation,
            )
        }
        val other = sectors.firstOrNull { it.packageName == null }
        val otherMembers = ringSummaries.filter { it.packageName in (other?.members ?: emptySet()) }
        val trackColor = MaterialTheme.colorScheme.surfaceVariant
        val otherColor = MaterialTheme.colorScheme.outline
        Box(
            Modifier.size(containerSize).semantics {
                contentDescription = localizedText(context, "应用使用圆环，$periodLabel", "App usage ring, $periodLabel")
                customActions = sectors.map { sector ->
                    CustomAccessibilityAction(
                        label = (sector.packageName?.let { appsByPackage[it]?.label ?: it }
                            ?: localizedText(context, "其他", "Other")) + " · " + formatDashboardDuration(sector.durationMillis),
                        action = {
                            val packageName = sector.packageName
                            if (packageName == null) showOther = true else currentOnAppClick(packageName)
                            true
                        },
                    )
                }
            }.pointerInput(sectors, chartSize, ringStroke) {
                detectTapGestures { position ->
                    val hit = StatisticsRingPolicy.hitTest(
                        sectors,
                        (position.x - size.width / 2f).toDouble(),
                        (position.y - size.height / 2f).toDouble(),
                        chartSize.toPx().toDouble() / 2,
                        ringStroke.toPx().toDouble(),
                    )
                    if (hit != null) {
                        val packageName = hit.packageName
                        if (packageName == null) showOther = true else currentOnAppClick(packageName)
                    }
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(chartSize), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                val stroke = ringStroke.toPx()
                drawArc(trackColor, -90f, 360f, false, style = Stroke(stroke))
                sectors.forEachIndexed { index, sector ->
                    drawArc(
                        if (sector.packageName == null) otherColor else colors[index % colors.size],
                        sector.startDegrees.toFloat(), sector.sweepDegrees.toFloat(),
                        false, style = Stroke(stroke),
                    )
                }
                }
                Text(
                    formatDashboardDuration(totalMillis),
                    modifier = Modifier.padding(horizontal = ringStroke),
                    style = if (chartSize < 160.dp) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
            }
            val displayPlacements = sectors.filter { it.packageName != null }
            Layout(
                content = {
                    displayPlacements.forEach { placement ->
                        Box(
                            Modifier
                                .size(iconSize),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                bitmap = bitmaps.getValue(requireNotNull(placement.packageName)),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().clip(CircleShape),
                            )
                        }
                    }
                },
                modifier = Modifier.size(containerSize),
            ) { measurables, constraints ->
                val iconPx = iconSize.roundToPx()
                val radiusPx = baseIconRadius.roundToPx()
                val width = constraints.maxWidth
                val height = constraints.maxHeight
                val centerX = width / 2
                val centerY = height / 2
                val placeables = measurables.map {
                    it.measure(Constraints.fixed(iconPx, iconPx))
                }
                layout(width, height) {
                    placeables.forEachIndexed { index, placeable ->
                        val radians = displayPlacements[index].midpointDegrees * PI / 180.0
                        val x = centerX + (radiusPx * cos(radians)).toInt() - placeable.width / 2
                        val y = centerY + (radiusPx * sin(radians)).toInt() - placeable.height / 2
                        placeable.place(x, y)
                    }
                }
            }
        }
        if (showOther && other != null) {
            AlertDialog(
                onDismissRequest = { showOther = false },
                title = { Text(localizedText(context, "其他", "Other")) },
                text = {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item {
                            Text(periodLabel, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(localizedText(context, "${other.members.size} 个应用 · ${formatDashboardDuration(other.durationMillis)}", "${other.members.size} apps · ${formatDashboardDuration(other.durationMillis)}"))
                            Text(localizedText(context,
                                "启动 ${otherMembers.sumOf { it.launchCount.toLong() }} 次 · 限制 ${otherMembers.sumOf { it.limitHitCount.toLong() }} 次",
                                "${otherMembers.sumOf { it.launchCount.toLong() }} launches · ${otherMembers.sumOf { it.limitHitCount.toLong() }} limits"))
                            Text(localizedText(context,
                                "提醒 ${otherMembers.sumOf { it.reminderCount.toLong() }} 次 · PIN 解锁 ${otherMembers.sumOf { it.parentUnlockCount.toLong() }} 次",
                                "${otherMembers.sumOf { it.reminderCount.toLong() }} reminders · ${otherMembers.sumOf { it.parentUnlockCount.toLong() }} PIN unlocks"))
                        }
                        items(otherMembers.sortedByDescending { it.durationMillis }, key = { it.packageName }) { member ->
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(appsByPackage[member.packageName]?.label ?: member.packageName, fontWeight = FontWeight.Medium)
                                Text(member.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(formatDashboardDuration(member.durationMillis))
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showOther = false }) { Text(localizedText(context, "关闭", "Close")) } },
            )
        }
    }
        Text(
            localizedText(context, "点击圆环查看详情 · 灰色为其他", "Tap the ring for details · Gray means Other"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun formatDashboardDuration(durationMillis: Long): String {
    val totalMinutes = durationMillis.coerceAtLeast(0L) / 60_000L
    return if (totalMinutes < 60L) {
        "${totalMinutes}分"
    } else {
        "${totalMinutes / 60L}时${totalMinutes % 60L}分"
    }
}

/** Spoken length for summary sentences: 1 小时 50 分钟 instead of 1时50分, in the UI language. */
private fun formatSpokenDuration(context: Context, durationMillis: Long): String {
    val totalMinutes = durationMillis.coerceAtLeast(0L) / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L && minutes > 0L -> context.getString(
            R.string.spoken_duration_hours_minutes, hours.toInt(), minutes.toInt(),
        )
        hours > 0L -> context.getString(R.string.spoken_duration_hours, hours.toInt())
        else -> context.getString(R.string.spoken_duration_minutes, minutes.toInt())
    }
}

private fun mergeUsageSummaries(
    apps: List<InstalledApp>,
    hookSummaries: List<AppUsageSummary>,
    systemSnapshot: CalculatedUsageSnapshot,
    usageAccessGranted: Boolean,
): List<AppUsageSummary> {
    val hookByPackage = hookSummaries.associateBy(AppUsageSummary::packageName)
    return apps.mapNotNull { app ->
        val hook = hookByPackage[app.packageName] ?: AppUsageSummary(
            packageName = app.packageName,
            durationMillis = 0L,
            launchCount = 0,
            limitHitCount = 0,
            lastUsedAtMillis = 0L,
        )
        val system = systemSnapshot.summaries[app.packageName]?.takeIf { usageAccessGranted }
        UsageSummaryMergePolicy.forDisplay(hook, system)
            .takeIf { it.durationMillis > 0L || it.launchCount > 0 || it.limitHitCount > 0 }
    }
}

private fun elapsedTodayMillis(nowMillis: Long = System.currentTimeMillis()): Long {
    val startOfDayMillis = LocalDate.now()
        .atStartOfDay(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()
    return (nowMillis - startOfDayMillis).coerceAtLeast(0L)
}

private const val STATS_REFRESH_INTERVAL_MS = 15_000L

@Composable
private fun SetupCard(
    onOpenGuide: () -> Unit,
    onOpenLogs: () -> Unit,
) {
    val healthColors = LocalTimeStopExtendedColors.current
    Card(
        colors = CardDefaults.cardColors(
            containerColor = healthColors.infoContainer,
            contentColor = healthColors.onInfoContainer,
        ),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "需要 LSPosed",
                fontWeight = FontWeight.Bold,
                color = healthColors.onInfoContainer,
            )
            Text(
                "保存规则后，请在 LSPosed 中启用本模块并勾选目标应用。首次启用或修改作用域后，需要强制停止目标应用再打开。",
                style = MaterialTheme.typography.bodyMedium,
                color = healthColors.onInfoContainer.copy(alpha = 0.82f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenGuide,
                    modifier = Modifier.weight(1f),
                ) { Text("配置要求", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Button(
                    onClick = onOpenLogs,
                    modifier = Modifier.weight(1f),
                ) { Text("诊断日志", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
private fun GroupManagementScreen(
    modifier: Modifier,
    groups: List<AppGroup>,
    apps: List<InstalledApp>,
    usageByGroupId: Map<String, SharedGroupUsage>,
    onAdd: () -> Unit,
    onEdit: (AppGroup) -> Unit,
) {
    val appByPackage = remember(apps) { apps.associateBy(InstalledApp::packageName) }
    val healthColors = LocalTimeStopExtendedColors.current
    LazyColumn(
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(
                color = healthColors.infoContainer,
                contentColor = healthColors.onInfoContainer,
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "分组额度与规则",
                        fontWeight = FontWeight.Bold,
                        color = healthColors.onInfoContainer,
                    )
                    Text(
                        "可统一设置共享每日额度、每轮使用上限、可用时段和共享冷却；加入后个人规则暂停，移出后恢复。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = healthColors.onInfoContainer.copy(alpha = 0.82f),
                    )
                    Button(onClick = onAdd) { Text("新建分组") }
                }
            }
        }
        if (groups.isEmpty()) {
            item {
                Text(
                    "暂无分组。可以把短视频、游戏等应用放入同一组共享额度。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(groups, key = AppGroup::id) { group ->
            val usage = usageByGroupId[group.id]
            val usedMillis = usage?.takeIf { it.complete }?.lowerBoundMillis
            val limitMillis = group.dailyLimitSeconds * 1000L
            val remainingMillis = usage?.remainingMillis(limitMillis)
            val ruleLabels = buildList {
                if (group.dailyEnabled) {
                    add("每日 ${formatDuration(group.dailyLimitSeconds)}")
                }
                if (group.perLaunchEnabled) {
                    add("单次 ${formatDuration(group.perLaunchLimitSeconds)}")
                }
                if (group.scheduleEnabled) add("可用时段")
                if (group.cooldownEnabled) {
                    add("冷却 ${formatDuration(group.cooldownSeconds)}")
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onEdit(group) },
                color = if (group.enabled) {
                    healthColors.managedContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
                shape = RoundedCornerShape(20.dp),
                tonalElevation = 1.dp,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(group.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        ManagedBadge(if (group.enabled) stringResource(R.string.full_audit_rule_enabled) else "已停用")
                    }
                    if (group.dailyEnabled) {
                        Text(
                            when {
                                usedMillis != null && remainingMillis != null ->
                                    "共享每日：已用 ${formatDashboardDuration(usedMillis)} / ${formatDashboardDuration(limitMillis)} · 剩余 ${formatDashboardDuration(remainingMillis)}"
                                remainingMillis == 0L -> "分组今日共享时长已用完"
                                else -> "分组今日用量待确认"
                            },
                            color = if (remainingMillis == 0L && group.enabled) {
                                MaterialTheme.colorScheme.error
                            }
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        ruleLabels.joinToString(" · ").ifBlank { "未启用规则" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "${group.packageNames.size} 个应用：" + group.packageNames
                            .map { appByPackage[it]?.label ?: it }
                            .sorted()
                            .take(5)
                            .joinToString("、") +
                            if (group.packageNames.size > 5) " 等" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val groupMemberSaver = Saver<Set<String>, ArrayList<String>>(
    save = { ArrayList(it) },
    restore = { it.toSet() },
)
private val scheduleWindowListSaver = Saver<List<ScheduleWindow>, IntArray>(
    save = { windows ->
        windows.flatMap { window ->
            listOf(window.daysOfWeek.fold(0) { bits, day -> bits or (1 shl day) },
                window.startMinute, window.endMinute)
        }.toIntArray()
    },
    restore = { values ->
        values.toList().chunked(3).mapNotNull { entry ->
            if (entry.size != 3) null else ScheduleWindow(
                daysOfWeek = (1..7).filter { day -> (entry[0] and (1 shl day)) != 0 }.toSet(),
                startMinute = entry[1],
                endMinute = entry[2],
            )
        }
    },
)

@Composable
private fun GroupEditorDialog(
    initialGroup: AppGroup,
    apps: List<InstalledApp>,
    groups: List<AppGroup>,
    rules: Map<String, AppRule>,
    onDismiss: () -> Unit,
    onSave: (AppGroup) -> Unit,
    onDelete: () -> Unit,
    saving: Boolean = false,
    saveError: String? = null,
) {
    var name by rememberSaveable(initialGroup.id, initialGroup.version) { mutableStateOf(initialGroup.name) }
    var enabled by rememberSaveable(initialGroup.id, initialGroup.version) {
        mutableStateOf(initialGroup.enabled)
    }
    var dailyEnabled by rememberSaveable(initialGroup.id, initialGroup.version) {
        mutableStateOf(initialGroup.dailyEnabled)
    }
    var dailyMinutes by rememberSaveable(initialGroup.id, initialGroup.version) {
        mutableStateOf((initialGroup.dailyLimitSeconds / 60L).coerceAtLeast(1L).toString())
    }
    var perLaunchEnabled by rememberSaveable(initialGroup.id, initialGroup.version) {
        mutableStateOf(initialGroup.perLaunchEnabled)
    }
    var perLaunchMinutes by rememberSaveable(initialGroup.id, initialGroup.version) {
        mutableStateOf((initialGroup.perLaunchLimitSeconds / 60L).coerceAtLeast(1L).toString())
    }
    var scheduleEnabled by rememberSaveable(initialGroup.id, initialGroup.version) {
        mutableStateOf(initialGroup.scheduleEnabled)
    }
    var scheduleMode by rememberSaveable(initialGroup.id, initialGroup.version) {
        mutableStateOf(initialGroup.scheduleMode)
    }
    var scheduleWindows by rememberSaveable(initialGroup.id, initialGroup.version, stateSaver = scheduleWindowListSaver) {
        mutableStateOf(initialGroup.scheduleWindows)
    }
    var cooldownEnabled by rememberSaveable(initialGroup.id, initialGroup.version) {
        mutableStateOf(initialGroup.cooldownEnabled)
    }
    var cooldownMinutes by rememberSaveable(initialGroup.id, initialGroup.version) {
        mutableStateOf((initialGroup.cooldownSeconds / 60L).coerceAtLeast(1L).toString())
    }
    var sessionPlanningEnabled by rememberSaveable(initialGroup.id, initialGroup.version) { mutableStateOf(initialGroup.sessionPlanningEnabled) }
    var preOpenWaitEnabled by rememberSaveable(initialGroup.id, initialGroup.version) { mutableStateOf(initialGroup.preOpenWaitEnabled) }
    var preOpenWaitSeconds by rememberSaveable(initialGroup.id, initialGroup.version) { mutableStateOf(initialGroup.preOpenWaitSeconds.toString()) }
    var preOpenWaitEscalationEnabled by rememberSaveable(initialGroup.id, initialGroup.version) { mutableStateOf(initialGroup.preOpenWaitEscalationEnabled) }
    var preOpenWaitStepSeconds by rememberSaveable(initialGroup.id, initialGroup.version) { mutableStateOf(initialGroup.preOpenWaitStepSeconds.toString()) }
    var preOpenWaitMaxSeconds by rememberSaveable(initialGroup.id, initialGroup.version) { mutableStateOf(initialGroup.preOpenWaitMaxSeconds.toString()) }
    var preOpenSkipAllowed by rememberSaveable(initialGroup.id, initialGroup.version) { mutableStateOf(initialGroup.preOpenSkipAllowed) }
    var selectedPackages by rememberSaveable(initialGroup.id, initialGroup.version, stateSaver = groupMemberSaver) {
        mutableStateOf(initialGroup.packageNames)
    }
    var appSearch by rememberSaveable(initialGroup.id) { mutableStateOf("") }
    var confirmDelete by remember(initialGroup.id) { mutableStateOf(false) }
    val occupiedByOtherGroup = remember(groups, initialGroup.id) {
        groups.filterNot { it.id == initialGroup.id }
            .flatMap { group -> group.packageNames.map { it to group.name } }
            .toMap()
    }
    val personalRulePackages = remember(rules) {
        rules.filterValues(AppRule::hasPersonalConfiguration).keys
    }
    val parsedDailyMinutes = parseRuleNumber(dailyMinutes, 1, 1440)
    val parsedPerLaunchMinutes = parseRuleNumber(perLaunchMinutes, 1, 1440)
    val parsedCooldownMinutes = parseRuleNumber(cooldownMinutes, 1, 1440)
    val parsedPreOpenWaitSeconds = parseRuleNumber(preOpenWaitSeconds, 0, 300)
    val parsedPreOpenStepSeconds = parseRuleNumber(preOpenWaitStepSeconds, 0, 300)
    val parsedPreOpenMaxSeconds = parseRuleNumber(preOpenWaitMaxSeconds, 0, 300)
    val scheduleValid = !scheduleEnabled ||
        (scheduleWindows.isNotEmpty() && scheduleWindows.all(ScheduleWindow::isValid))
    val cooldownAvailable = CooldownPolicy.canEnable(dailyEnabled, perLaunchEnabled)
    val hasRule = dailyEnabled || perLaunchEnabled || scheduleEnabled || sessionPlanningEnabled || preOpenWaitEnabled
    val waitErrors = waitInputErrors(preOpenWaitEnabled, preOpenWaitEscalationEnabled,
        preOpenWaitSeconds, preOpenWaitStepSeconds, preOpenWaitMaxSeconds)
    val canSave = name.trim().isNotEmpty() &&
        selectedPackages.isNotEmpty() &&
        hasRule &&
        (!dailyEnabled || parsedDailyMinutes != null) &&
        (!perLaunchEnabled || parsedPerLaunchMinutes != null) &&
        (!cooldownEnabled || parsedCooldownMinutes != null) &&
        waitErrors.valid &&
        scheduleValid
    val existing = groups.any { it.id == initialGroup.id }
    val matchingApps = remember(apps, appSearch, selectedPackages) {
        val keyword = appSearch.trim()
        apps.filter { app ->
            keyword.isEmpty() ||
                app.label.contains(keyword, ignoreCase = true) ||
                app.packageName.contains(keyword, ignoreCase = true)
        }.sortedWith(
            compareByDescending<InstalledApp> { it.packageName in selectedPackages }
                .thenBy { it.label.lowercase() },
        )
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (existing) "编辑应用分组" else "新建应用分组") },
        text = {
            RuleSavingContent(saving) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    saveError?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
                    item {
                        TextField(
                            value = name,
                            onValueChange = { name = it.take(RuleRepository.MAX_GROUP_NAME_LENGTH) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.group_name_label)) },
                            singleLine = true,
                            isError = name.isBlank(),
                            supportingText = {
                                Text(
                                    if (name.isBlank()) {
                                        stringResource(R.string.group_name_required)
                                    } else {
                                        stringResource(
                                            R.string.group_name_max_length,
                                            RuleRepository.MAX_GROUP_NAME_LENGTH,
                                        )
                                    },
                                )
                            },
                        )
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("启用分组管控", fontWeight = FontWeight.Medium)
                                Text(
                                    "停用后保留成员，个人规则仍暂停",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(checked = enabled, onCheckedChange = { enabled = it })
                        }
                    }
                    item {
                        Text(localizedText(LocalContext.current,
                            "成员只执行分组规则。个人每日额度和递减计划保留但冻结；在下方成员列表移出后恢复，手动暂停和每日限制关闭仍然保留。",
                            "Members use group rules only. Personal daily limits and reduction plans are preserved and frozen. Remove a member below to resume, unless manually paused or its daily limit is disabled."),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    items(initialGroup.packageNames.filter { rules[it]?.dailyReductionPlan != null }, key = { "paused-plan:$it" }) { pkg ->
                        val p = rules.getValue(pkg).dailyReductionPlan!!
                        Text(localizedText(LocalContext.current,
                            "$pkg：个人递减已冻结，基础额度 ${com.liuml.apptimelimiter.core.DailyReductionPolicy.view(p).limitSeconds / 60} 分钟（不可在分组内编辑）",
                            "$pkg: personal reduction frozen at ${com.liuml.apptimelimiter.core.DailyReductionPolicy.view(p).limitSeconds / 60} min; remove from group to edit"),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    item { RuleFormSection("基本时长与时段") }
                    item {
                        ThresholdEditor(
                            title = stringResource(R.string.group_daily_total_title),
                            description = stringResource(R.string.group_daily_total_description),
                            enabled = dailyEnabled,
                            minutes = dailyMinutes,
                            parsedMinutes = parsedDailyMinutes,
                            onEnabledChange = {
                                dailyEnabled = it
                                if (!it && !perLaunchEnabled) cooldownEnabled = false
                            },
                            onMinutesChange = { dailyMinutes = it },
                        )
                    }
                    item { HorizontalDivider() }
                    item {
                        ThresholdEditor(
                            title = "每轮使用上限",
                            description = "组内应用共用每轮时长，切换成员继续累计",
                            enabled = perLaunchEnabled,
                            minutes = perLaunchMinutes,
                            parsedMinutes = parsedPerLaunchMinutes,
                            onEnabledChange = {
                                perLaunchEnabled = it
                                if (!it && !dailyEnabled) cooldownEnabled = false
                            },
                            onMinutesChange = { perLaunchMinutes = it },
                        )
                    }
                    item { HorizontalDivider() }
                    item {
                        ScheduleEditor(
                            enabled = scheduleEnabled,
                            mode = scheduleMode,
                            windows = scheduleWindows,
                            onEnabledChange = { scheduleEnabled = it },
                            onModeChange = { scheduleMode = it },
                            onWindowsChange = { scheduleWindows = it },
                        )
                    }
                    item { RuleFormSection("打开前决策") }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("打开前设置本次时长", fontWeight = FontWeight.Medium)
                                Text("组内成员打开应用前可选择这次用多久。", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = sessionPlanningEnabled, onCheckedChange = { sessionPlanningEnabled = it })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("打开前等待", modifier = Modifier.weight(1f))
                            Switch(checked = preOpenWaitEnabled, onCheckedChange = { preOpenWaitEnabled = it })
                        }
                        if (preOpenWaitEnabled) {
                            WaitNumberField(preOpenWaitSeconds, { preOpenWaitSeconds = it }, "基础等待秒数", waitErrors.base)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("逐次增加等待", modifier = Modifier.weight(1f))
                                Switch(checked = preOpenWaitEscalationEnabled, onCheckedChange = { preOpenWaitEscalationEnabled = it })
                            }
                            if (preOpenWaitEscalationEnabled) {
                                WaitNumberField(preOpenWaitStepSeconds, { preOpenWaitStepSeconds = it }, "每次增加", waitErrors.step)
                            }
                            WaitNumberField(preOpenWaitMaxSeconds, { preOpenWaitMaxSeconds = it }, "最大等待", waitErrors.maximum,
                                "范围 0–300 秒，且不低于基础等待；开启逐次增加时使用")
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.group_allow_skip_once), modifier = Modifier.weight(1f))
                            Switch(checked = preOpenSkipAllowed, onCheckedChange = { preOpenSkipAllowed = it })
                        }
                    }
                    item { RuleFormSection("高级执行") }
                    item {
                        ThresholdEditor(
                            title = "到限后冷却",
                            description = "组内到限后共享冷却；全部成员离开或息屏满此时长恢复每轮额度，关闭时需休息30秒。",
                            enabled = cooldownEnabled,
                            toggleAvailable = cooldownAvailable,
                            minutes = cooldownMinutes,
                            parsedMinutes = parsedCooldownMinutes,
                            onEnabledChange = {
                                if (cooldownAvailable) cooldownEnabled = it
                            },
                            onMinutesChange = { cooldownMinutes = it },
                        )
                    }
                    if (!cooldownAvailable) {
                        item {
                            Text(
                                "需先开启每日累计或每轮使用上限，才能启用到限后冷却。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    item {
                        Text(
                            "组内应用只执行本分组规则；个人规则与本次计划在分组期间暂停。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    item { HorizontalDivider() }
                    item {
                        if (!canSave) Text(when {
                            name.isBlank() -> "请填写分组名称。草稿已保留。"
                            !waitErrors.valid -> "请修正打开前等待的标记字段。草稿已保留。"
                            !scheduleValid -> "请补全有效时段。草稿已保留。"
                            !hasRule -> "请至少开启一项分组规则。草稿已保留。"
                            selectedPackages.isEmpty() -> "请至少选择一个成员应用。草稿已保留。"
                            else -> "请修正时长字段中的错误。草稿已保留。"
                        }, color = MaterialTheme.colorScheme.error)
                        Text("选择应用（${selectedPackages.size}）", fontWeight = FontWeight.Medium)
                        MaterialText(
                            stringResource(R.string.group_member_selection_help),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    item {
                        TextField(
                            value = appSearch,
                            onValueChange = { appSearch = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("搜索应用名或包名") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                        )
                    }
                    if (matchingApps.isEmpty()) {
                        item {
                            Text(
                                "没有匹配的应用",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    }
                    items(matchingApps, key = InstalledApp::packageName) { app ->
                        val occupiedBy = occupiedByOtherGroup[app.packageName]
                        val selected = app.packageName in selectedPackages
                        val hasPersonalRule = app.packageName in personalRulePackages
                        val selectable = selected || occupiedBy == null
                        FilterChip(
                            selected = selected,
                            onClick = {
                                selectedPackages = if (selected) {
                                    selectedPackages - app.packageName
                                } else {
                                    selectedPackages + app.packageName
                                }
                            },
                            enabled = selectable,
                            label = {
                                Text(
                                    when {
                                        occupiedBy != null -> "${app.label}（已在 $occupiedBy）"
                                        hasPersonalRule && !selected ->
                                            "${app.label}（入组后暂停个人设置）"
                                        hasPersonalRule -> "${app.label}（个人设置已暂停）"
                                        else -> app.label
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!canSave || saving) return@Button
                    onSave(
                        initialGroup.copy(
                            name = name.trim(),
                            enabled = enabled,
                            sessionPlanningEnabled = sessionPlanningEnabled,
                            preOpenWaitEnabled = preOpenWaitEnabled,
                            preOpenWaitSeconds = parsedPreOpenWaitSeconds ?: initialGroup.preOpenWaitSeconds,
                            preOpenWaitEscalationEnabled = preOpenWaitEscalationEnabled,
                            preOpenWaitStepSeconds = parsedPreOpenStepSeconds ?: initialGroup.preOpenWaitStepSeconds,
                            preOpenWaitMaxSeconds = parsedPreOpenMaxSeconds ?: initialGroup.preOpenWaitMaxSeconds,
                            preOpenSkipAllowed = preOpenSkipAllowed,
                            dailyEnabled = dailyEnabled,
                            dailyLimitSeconds = (parsedDailyMinutes ?: 1L) * 60L,
                            perLaunchEnabled = perLaunchEnabled,
                            perLaunchLimitSeconds = (parsedPerLaunchMinutes ?: 1L) * 60L,
                            scheduleEnabled = scheduleEnabled,
                            scheduleMode = scheduleMode,
                            scheduleWindows = scheduleWindows,
                            cooldownEnabled = cooldownEnabled && cooldownAvailable,
                            cooldownSeconds = (parsedCooldownMinutes ?: 1L) * 60L,
                            packageNames = selectedPackages,
                        ),
                    )
                },
                enabled = canSave && !saving,
            ) { Text(if (saving) "正在保存…" else "保存") }
        },
        dismissButton = {
            Row {
                if (existing) TextButton(enabled = !saving, onClick = { confirmDelete = true }) {
                    Text(stringResource(R.string.group_delete_action))
                }
                TextButton(enabled = !saving, onClick = { if (!saving) onDismiss() }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
    )
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { if (!saving) confirmDelete = false },
            title = { Text("删除 ${initialGroup.name}？") },
            text = { Column {
                Text("只会解除分组规则，不会删除应用原有的独立规则。")
                saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = {
                Button(enabled = !saving, onClick = { if (!saving) onDelete() }) { Text(if (saving) "正在删除…" else "确认删除") }
            },
            dismissButton = {
                TextButton(enabled = !saving, onClick = { confirmDelete = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun AppRow(
    app: InstalledApp,
    rule: AppRule,
    groupName: String?,
    hasEnabledRule: Boolean,
    protectionBadge: AppRowProtectionBadge?,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val healthColors = LocalTimeStopExtendedColors.current
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = if (hasEnabledRule) {
            healthColors.managedContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = CircleShape,
                color = if (hasEnabledRule) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    AppIcon(app = app)
                }
            }
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        app.label,
                        modifier = Modifier.weight(1f, fill = false),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (groupName == null && hasEnabledRule) {
                        ManagedBadge(stringResource(R.string.full_audit_rule_enabled))
                        if (rule.preOpenGateEnabled) ManagedBadge("打开前流程")
                    }
                    if (groupName != null) ManagedBadge("分组")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    protectionBadge?.let { AppProtectionBadge(it) }
                    Text(
                        if (hasEnabledRule) {
                            listOfNotNull(
                                ruleSummary(rule).takeIf { groupName == null && rule.enabled },
                                "打开前流程".takeIf {
                                    groupName == null && rule.enabled && rule.preOpenGateEnabled
                                },
                                groupName?.let { "$it · 共享额度" },
                            ).joinToString(" · ")
                        } else {
                            app.packageName
                        },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Switch(
                checked = hasEnabledRule,
                onCheckedChange = onToggle,
            )
        }
    }
}

@Composable
private fun AppProtectionBadge(badge: AppRowProtectionBadge) {
    val healthColors = LocalTimeStopExtendedColors.current
    val label = stringResource(when (badge) {
        AppRowProtectionBadge.SCOPE_MISSING -> R.string.full_audit_hook_outside
        AppRowProtectionBadge.SCOPE_UNKNOWN -> R.string.full_audit_hook_scope_unknown
        AppRowProtectionBadge.IN_SCOPE_IDLE -> R.string.full_audit_hook_idle
        AppRowProtectionBadge.CURRENT_VERIFIED -> R.string.full_audit_hook_verified
        AppRowProtectionBadge.RESTART_NEEDED -> R.string.full_audit_hook_restart
        AppRowProtectionBadge.HOOK_FAILED -> R.string.full_audit_hook_failed
        AppRowProtectionBadge.HISTORICAL_ONLY -> R.string.full_audit_hook_historical
        AppRowProtectionBadge.PENDING -> R.string.full_audit_hook_pending
    })
    val badgeColors = when (badge) {
        AppRowProtectionBadge.CURRENT_VERIFIED -> healthColors.success to healthColors.onSuccess
        AppRowProtectionBadge.HISTORICAL_ONLY,
        AppRowProtectionBadge.IN_SCOPE_IDLE,
        -> healthColors.info to healthColors.onInfo
        AppRowProtectionBadge.SCOPE_MISSING,
        AppRowProtectionBadge.SCOPE_UNKNOWN,
        AppRowProtectionBadge.PENDING,
        -> healthColors.warning to healthColors.onWarning
        AppRowProtectionBadge.RESTART_NEEDED,
        AppRowProtectionBadge.HOOK_FAILED,
        -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.onError
    }
    Surface(
        color = badgeColors.first,
        contentColor = badgeColors.second,
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun ManagedBadge(label: String) {
    Surface(
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
internal fun AppIcon(app: InstalledApp) {
    val context = LocalContext.current
    val language = currentSupportedLanguage()
    val sizePx = with(LocalDensity.current) { 40.dp.roundToPx() }
    val bitmap = remember(app.packageName, sizePx) {
        runCatching {
            context.packageManager.getApplicationIcon(app.packageName)
                .toBitmap(sizePx, sizePx)
                .asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = UiText.translate("${app.label}图标", language),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(3.dp).clip(CircleShape),
        )
    } else {
        Text(app.label.take(1).uppercase(), fontWeight = FontWeight.Bold)
    }
}

private fun Drawable.toBitmap(width: Int, height: Int): Bitmap {
    if (this is BitmapDrawable && bitmap.width == width && bitmap.height == height) return bitmap
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { target ->
        val canvas = Canvas(target)
        setBounds(0, 0, canvas.width, canvas.height)
        draw(canvas)
    }
}

private data class FeatureIntroPage(
    val eyebrow: String,
    val title: String,
    val description: String,
    val highlights: List<String>,
)

@Composable
private fun FeatureIntroDialog(onClose: (doNotShowAgain: Boolean) -> Unit) {
    val context = LocalContext.current
    val pages = remember {
        listOf(
            FeatureIntroPage(
                eyebrow = "精细管控",
                title = "把使用边界设清楚",
                description = "每日累计、每轮使用上限、可用时段和到限后冷却可以独立开启，也可以组合生效。",
                highlights = listOf("任一规则先到即执行退出", "管理应用被清理后规则仍可继续执行"),
            ),
            FeatureIntroPage(
                eyebrow = "本次计划",
                title = "打开应用前，先决定用多久",
                description = "为应用开启“打开时制定计划”，每次新进程首次进入时选择本次前台使用时长。",
                highlights = listOf("后台和息屏期间暂停计时", "计划不能超过现有应用或分组剩余额度"),
            ),
            FeatureIntroPage(
                eyebrow = "应用分组",
                title = "一组应用，共享一套规则",
                description = "将短视频、游戏等应用归入同一组，统一配置共享每日额度、每轮使用上限、时段和冷却。",
                highlights = listOf("已选应用自动置顶，便于维护", "任一成员触发后全组共用同一冷却"),
            ),
            FeatureIntroPage(
                eyebrow = "开始之前",
                title = "选择适合你的保护方式",
                description = "有 LSPosed 时可加入模块作用域获得更稳定的进程内管控；未 Root 设备也可启用普通保护。",
                highlights = listOf(
                    "普通保护需要无障碍服务与使用情况访问",
                    "Shizuku 可选增强只负责到限强停",
                ),
            ),
        )
    }
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    var doNotShowAgain by rememberSaveable { mutableStateOf(false) }
    val lastPage = pagerState.currentPage == pages.lastIndex

    AlertDialog(
        onDismissRequest = { onClose(doNotShowAgain) },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("欢迎使用时停")
                Text(
                    "${pagerState.currentPage + 1} / ${pages.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                HorizontalPager(
                    state = pagerState,
                    pageSpacing = 16.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) { pageIndex ->
                    val page = pages[pageIndex]
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                page.eyebrow,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Text(
                                page.title,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                page.description,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            page.highlights.forEach { highlight ->
                                Text(
                                    "• $highlight",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    pages.indices.forEach { index ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .size(if (index == pagerState.currentPage) 10.dp else 7.dp)
                                .clip(CircleShape)
                                .background(
                                    if (index == pagerState.currentPage) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { doNotShowAgain = !doNotShowAgain },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = doNotShowAgain,
                        onCheckedChange = { doNotShowAgain = it },
                    )
                    Text(
                        localizedText(
                            context,
                            "不再显示功能介绍",
                            "Do not show this introduction again",
                        ),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (lastPage) {
                        onClose(doNotShowAgain)
                    } else {
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                    }
                },
            ) {
                Text(if (lastPage) "开始使用" else "下一页")
            }
        },
        dismissButton = {
            Row {
                if (pagerState.currentPage > 0) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage - 1)
                            }
                        },
                    ) { Text("上一页") }
                }
                TextButton(onClick = { onClose(doNotShowAgain) }) { Text("稍后再看") }
            }
        },
    )
}

@Composable
private fun BetaInviteDialog(
    onJoinTelegram: () -> Unit,
    onJoinQq: () -> Unit,
    onClose: (joinGroup: Boolean) -> Unit,
) {
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = { onClose(false) },
        title = {
            Text(
                localizedText(
                    context,
                    "时停内测交流群",
                    "Join the Time Stop beta group",
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            localizedText(
                                context,
                                "交流使用体验，参与版本测试",
                                "Discuss your experience and help test releases",
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            localizedText(
                                context,
                                "选择 Telegram 或 QQ 内测群，交流使用问题、反馈建议并参与新版本测试。反馈异常时，请通过“反馈问题”分享日志文件，方便定位问题。",
                                "Choose a Telegram or QQ beta group to discuss issues, share suggestions, and test new releases. For troubleshooting, share a log file via Report a problem.",
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            localizedText(
                                context,
                                "Telegram：t.me/timestop3\nQQ：$QQ_GROUP_NUMBER\n点击下方入口打开群链接，再按页面提示加入。",
                                "Telegram: t.me/timestop3\nQQ: $QQ_GROUP_NUMBER\nOpen a group link below, then follow the page instructions to join.",
                            ),
                            fontWeight = FontWeight.Medium,
                        )
                        TextButton(onClick = { onClose(true); onJoinTelegram() }) {
                            Text(localizedText(context, "打开 Telegram 内测群", "Open Telegram beta group"))
                        }
                        TextButton(onClick = { onClose(true); onJoinQq() }) {
                            Text(localizedText(context, "打开 QQ 内测群", "Open QQ beta group"))
                        }
                    }
                }
                Text(
                    localizedText(
                        context,
                        "每个版本首次打开时推荐一次，也可随时从设置打开。",
                        "Recommended once per version; also available anytime in Settings.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onClose(false) }) {
                Text(
                    localizedText(
                        context,
                        "关闭",
                        "Close",
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { onClose(false) }) {
                Text(
                    localizedText(
                        context,
                        "暂不加入",
                        "Not now",
                    ),
                )
            }
        },
    )
}

@Composable
private fun SetupGuideDialog(
    nonRootModeEnabled: Boolean,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("运行前需要完成") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (nonRootModeEnabled) {
                    Text("普通保护需要启用时停无障碍服务，并授予使用情况访问权限。")
                    Text("Shizuku 是可选增强，仅负责到限后强停第三方应用；不可用时自动回退管控页。")
                } else {
                    Text("启用时停模块，将目标应用加入作用域，保存规则后强停并重开目标应用。")
                    Text("只有检测到应用未加入作用域或运行异常时，时停才会显示修复提示。")
                }
                Text(
                    if (nonRootModeEnabled) {
                        "普通保护不会读取页面文字或输入内容，也不会持续轮询；关闭权限、停止或卸载时停后无法继续保护。"
                    } else {
                        "规则保存后由目标应用执行；若实际未生效，请在诊断日志中检查运行状态。"
                    },
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("我知道了") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsDialog(
    selectedCategory: Int,
    onCategoryChange: (Int) -> Unit,
    initialSettings: GlobalSettings,
    childLockSnapshot: ChildLockSnapshot,
    childLockStateInconsistent: Boolean,
    childLockRebuildAvailable: Boolean,
    onRebuildChildLock: () -> Unit,
    xposedAvailable: Boolean,
    usageAccessGranted: Boolean,
    accessibilityEnabled: Boolean,
    accessibilityRuntimeState: AccessibilityRuntimeState,
    nonRootHealthSnapshot: NonRootHealthSnapshot,
    shizukuState: ShizukuExecutionState,
    protectionPresentation: ProtectionPresentationSnapshot,
    xposedTargets: List<TargetProtectionStatus>,
    xposedFrameworkConnected: Boolean,
    xposedSnapshotStale: Boolean,
    scopeSyncSnapshot: ScopeSyncSnapshot,
    missingBackupPackages: Set<String>,
    backupStatus: String?,
    onDismiss: () -> Unit,
    onThemePreviewChange: (SettingsTheme?) -> Unit,
    onDonate: () -> Unit,
    onCheckUpdates: () -> Unit,
    onAbout: () -> Unit,
    onJoinBeta: () -> Unit,
    onFeedback: () -> Unit,
    onCopyRecoveryCommand: () -> Unit,
    onRequestUsageAccess: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onOpenShizukuGuide: () -> Unit,
    onOpenAppSystemSettings: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onRefreshProtectionStatus: () -> Unit,
    onRequestScope: (Set<String>) -> Unit,
    onRestorePermissionPrompts: () -> Unit,
    onOpenOemCompatibilitySettings: () -> Unit,
    onEnableChildLock: () -> Unit,
    onDisableChildLock: () -> Unit,
    onChangeChildPin: () -> Unit,
    onSetBiometricRecovery: (Boolean) -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onManageMissingBackupRules: () -> Unit,
    onWebDav: () -> Unit,
    onSave: (GlobalSettings) -> Unit,
) {
    val context = LocalContext.current
    // 最近 31 天家长验证账本：只读内存计数器，不触发 I/O；每日上限语义不受影响。
    val unlockLedger = remember { ParentAuthStore.ledgerReport() }
    var protectionMode by rememberSaveable { mutableStateOf(initialSettings.protectionMode) }
    var nonRootCompatibilityMode by rememberSaveable {
        mutableStateOf(initialSettings.nonRootCompatibilityMode)
    }
    var pendingProtectionMode by remember { mutableStateOf<ProtectionMode?>(null) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    var warningEnabled by rememberSaveable { mutableStateOf(initialSettings.exitWarningEnabled) }
    var replanEnabled by rememberSaveable { mutableStateOf(initialSettings.sessionReplan.enabled) }
    val fullScreenWarningEnabled by remember {
        mutableStateOf(initialSettings.fullScreenExitWarningEnabled)
    }
    var vibrationEnabled by rememberSaveable {
        mutableStateOf(initialSettings.exitWarningVibrationEnabled)
    }
    var usageMilestoneReminderEnabled by rememberSaveable {
        mutableStateOf(initialSettings.usageMilestoneReminderEnabled)
    }
    var openUsageTipEnabled by rememberSaveable { mutableStateOf(initialSettings.openUsageTipEnabled) }
    var languageMode by rememberSaveable { mutableStateOf(initialSettings.languageMode) }
    var themeMode by rememberSaveable { mutableStateOf(initialSettings.themeMode) }
    var themeColor by rememberSaveable { mutableStateOf(initialSettings.themeColor) }
    // The settings draft is saveable, while its preview is local to this mounted settings page.
    val themePreview = if (themeMode != initialSettings.themeMode || themeColor != initialSettings.themeColor) {
        SettingsTheme(themeMode, themeColor)
    } else null
    DisposableEffect(themePreview) {
        onThemePreviewChange(themePreview)
        onDispose { onThemePreviewChange(null) }
    }
    var timeQuotesEnabled by rememberSaveable { mutableStateOf(initialSettings.timeQuotesEnabled) }
    var builtInTimeQuotesEnabled by rememberSaveable {
        mutableStateOf(initialSettings.builtInTimeQuotesEnabled)
    }
    var customTimeQuotesText by rememberSaveable {
        mutableStateOf(TimeQuotePolicy.encode(initialSettings.customTimeQuotes))
    }
    var automaticUpdateCheckEnabled by rememberSaveable {
        mutableStateOf(initialSettings.automaticUpdateCheckEnabled)
    }
    var diagnosticsEnabled by rememberSaveable { mutableStateOf(initialSettings.diagnosticsEnabled) }
    var launcherIconHidden by rememberSaveable { mutableStateOf(initialSettings.launcherIconHidden) }
    var hideRecentsPreview by remember {
        mutableStateOf(
            context.getSharedPreferences(UI_PREFERENCES, Context.MODE_PRIVATE)
                .getBoolean(HIDE_RECENTS_CARD_KEY, false),
        )
    }
    var usageStatsEnabled by rememberSaveable { mutableStateOf(initialSettings.usageStatsEnabled) }
    var limitEnforcementMode by rememberSaveable {
        mutableStateOf(initialSettings.limitEnforcementMode)
    }
    var rootEnhancementEnabled by rememberSaveable {
        mutableStateOf(initialSettings.xposedRootEnhancementEnabled)
    }
    var accessibilityEnhancement by rememberSaveable {
        mutableStateOf(initialSettings.accessibilityForceStopEnhancement)
    }
    var rootAuthorizationRequest by remember { mutableIntStateOf(0) }
    var rootAuthorizationMode by remember { mutableStateOf<ProtectionMode?>(null) }
    var rootAuthorizationPending by remember { mutableStateOf(false) }
    var rootAuthorizationMessage by remember { mutableStateOf("") }
    LaunchedEffect(rootAuthorizationRequest, protectionMode) {
        if (rootAuthorizationRequest == 0 || rootAuthorizationMode != protectionMode) {
            rootAuthorizationPending = false
            return@LaunchedEffect
        }
        rootAuthorizationPending = true
        rootAuthorizationMessage = localizedText(context, "请在 Root 管理器中授权时停…", "Authorize Time Stop in your root manager…")
        val available = withContext(Dispatchers.IO) { RootExecutor(context).requestAuthorization() }
        if (!available) {
            if (protectionMode == ProtectionMode.XPOSED) rootEnhancementEnabled = false
            else accessibilityEnhancement = ForceStopEnhancement.NONE
        }
        rootAuthorizationPending = false
        rootAuthorizationMessage = if (available) {
            localizedText(context, "Root 已授权，保存后生效。", "Root authorized. Save to apply.")
        } else {
            localizedText(context, "未获得 Root 或授权超时，已关闭 Root 增强，继续使用原有管控。", "Root denied, unavailable or timed out. Enhancement disabled; normal protection remains active.")
        }
        rootAuthorizationRequest = 0
    }
    var extensionEnabled by rememberSaveable { mutableStateOf(initialSettings.extensionEnabled) }
    val initialExtensionMinutes = (initialSettings.extensionSeconds / 60L).coerceAtLeast(1L).toString()
    var extensionMinutes by rememberSaveable { mutableStateOf(initialExtensionMinutes) }
    var extensionDailyLimitText by rememberSaveable {
        mutableStateOf(initialSettings.extensionDailyLimit.toString())
    }
    val parsedMinutes = extensionMinutes.toLongOrNull()?.takeIf {
        it in (RuleRepository.MIN_EXTENSION_SECONDS / 60L)..(RuleRepository.MAX_EXTENSION_SECONDS / 60L)
    }
    val parsedExtensionDailyLimit = extensionDailyLimitText.toIntOrNull()
        ?.takeIf { it in 1..ExtensionQuotaPolicy.MAX_DAILY_LIMIT }
    val healthColors = LocalTimeStopExtendedColors.current
    val settingsVisibility = ProtectionSettingsPolicy.resolve(
        xposedAvailable = xposedAvailable,
        nonRootEnabled = protectionMode.usesNonRoot,
        shizukuSelected = accessibilityEnhancement == ForceStopEnhancement.SHIZUKU,
        launcherIconHidden = launcherIconHidden,
    )
    val modeStatus = ProtectionModeRequirementsPolicy.resolve(
        mode = protectionMode,
        hookState = null,
        accessibilityState = accessibilityRuntimeState,
        usageAccessGranted = usageAccessGranted,
        shizukuState = shizukuState,
        xposedRootEnhancementEnabled = rootEnhancementEnabled,
        accessibilityEnhancement = accessibilityEnhancement,
    )
    val showNonRootRequirements = modeStatus.items.any {
        it.requirement == ProtectionRequirement.ACCESSIBILITY_SERVICE
    }
    val displayedProtectionPresentation = if (
        protectionMode == initialSettings.protectionMode
    ) {
        protectionPresentation
    } else {
        ProtectionPresentationPolicy.resolve(
            selectedMode = protectionMode,
            targets = xposedTargets,
            accessibilityState = accessibilityRuntimeState,
            usageAccessGranted = usageAccessGranted,
            shizukuState = shizukuState,
            accessibilityEnhancement = accessibilityEnhancement,
        )
    }
    val missingScopePackages = xposedTargets.filter {
        it.scopeState == ScopeState.NOT_IN_SCOPE
    }.mapTo(linkedSetOf(), TargetProtectionStatus::packageName)

    val draftSettings = initialSettings.copy(
                            exitWarningEnabled = warningEnabled,
                            sessionReplan = initialSettings.sessionReplan.copy(enabled = replanEnabled),
                            fullScreenExitWarningEnabled = fullScreenWarningEnabled,
                            exitWarningVibrationEnabled = vibrationEnabled,
                            usageMilestoneReminderEnabled = usageMilestoneReminderEnabled,
                            openUsageTipEnabled = openUsageTipEnabled,
                            languageMode = languageMode,
                            themeMode = themeMode,
                            themeColor = themeColor,
                            timeQuotesEnabled = timeQuotesEnabled,
                            builtInTimeQuotesEnabled = builtInTimeQuotesEnabled,
                            customTimeQuotes = TimeQuotePolicy.parseCustomQuotes(
                                customTimeQuotesText,
                            ),
                            automaticUpdateCheckEnabled = automaticUpdateCheckEnabled,
                            protectionMode = protectionMode,
                            nonRootCompatibilityMode = nonRootCompatibilityMode,
                            extensionEnabled = extensionEnabled,
                            extensionSeconds = if (extensionMinutes != initialExtensionMinutes && parsedMinutes != null) {
                                parsedMinutes * 60L
                            } else {
                                initialSettings.extensionSeconds
                            },
                            extensionDailyLimit = parsedExtensionDailyLimit
                                ?: initialSettings.extensionDailyLimit,
                            extensionSessionLimit = ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT,
                            extensionFreeDailyLimit = initialSettings.extensionFreeDailyLimit,
                            limitEnforcementMode = limitEnforcementMode,
                            xposedRootEnhancementEnabled = rootEnhancementEnabled,
                            accessibilityForceStopEnhancement = accessibilityEnhancement,
                            diagnosticsEnabled = diagnosticsEnabled,
                            launcherIconHidden = launcherIconHidden,
                            usageStatsEnabled = usageStatsEnabled,
                        )
    var confirmDiscard by remember { mutableStateOf(false) }
    val settingsListState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(selectedCategory) { settingsListState.scrollToItem(0) }
    val dismissSettings: () -> Unit = {
        if (draftSettings != initialSettings) confirmDiscard = true else onDismiss()
    }
    SettingsPageShell(
        onDismissRequest = dismissSettings,
        selectedCategory = selectedCategory,
        onCategoryChange = onCategoryChange,
        title = { Text(context.getString(R.string.full_audit_settings)) },
        text = {
            LazyColumn(
                state = settingsListState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // T07：管控锁意图与私有 PIN 记录不一致时的顶部阻断横幅。
                if (childLockStateInconsistent) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    stringResource(R.string.child_lock_inconsistent_title),
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    stringResource(R.string.child_lock_inconsistent_banner_body),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (childLockRebuildAvailable) {
                                    TextButton(onClick = onRebuildChildLock) {
                                        Text(stringResource(R.string.child_lock_rebuild_banner_action))
                                    }
                                } else {
                                    Text(
                                        stringResource(R.string.child_lock_inconsistent_no_credential),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                }
                if (selectedCategory == 0) {
                    item { Text(localizedText(context, "本页安全操作单独确认后立即生效，不受“放弃未保存修改”影响。", "Security actions take effect immediately after their own confirmation and are not reverted by discarding unsaved changes."), style = MaterialTheme.typography.bodySmall) }
                item {
                    SettingsSectionTitle(
                        localizedText(context, "安全与管控锁", "Security and Control Lock"),
                    )
                }
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        localizedText(context, "管控锁", "Control Lock"),
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        if (childLockSnapshot.enabled) {
                                            localizedText(
                                                context,
                                                "已锁定时停规则、分组和设置",
                                                "Time Stop rules, groups and settings are locked",
                                            )
                                        } else {
                                            localizedText(
                                                context,
                                                "使用 4–8 位数字 PIN 保护管控设置",
                                                "Protect management settings with a 4-8 digit PIN",
                                            )
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Switch(
                                    checked = childLockSnapshot.enabled,
                                    onCheckedChange = { enabled ->
                                        if (enabled) onEnableChildLock() else onDisableChildLock()
                                    },
                                )
                            }
                            Text(
                                localizedText(context,
                                    "PIN 只锁定时停内的管理操作，不能阻止在系统或 LSPosed 中修改权限与作用域。",
                                    "The PIN locks management inside Time Stop. Android and LSPosed can still change permissions and scope."),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (childLockSnapshot.enabled) {
                                PinDailyLimitSetting()
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = onChangeChildPin) {
                                        Text(localizedText(context, "修改 PIN", "Change PIN"))
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            onSetBiometricRecovery(
                                                !childLockSnapshot.biometricRecoveryEnabled,
                                            )
                                        },
                                    ) {
                                        Text(
                                            if (childLockSnapshot.biometricRecoveryEnabled) {
                                                localizedText(
                                                    context,
                                                    "关闭生物识别找回",
                                                    "Disable biometric recovery",
                                                )
                                            } else {
                                                localizedText(
                                                    context,
                                                    "开启生物识别找回",
                                                    "Enable biometric recovery",
                                                )
                                            },
                                        )
                                    }
                                }
                                Text(
                                    localizedText(
                                        context,
                                        "每次验证可选择 1–60 分钟，默认 5 分钟且不记忆上次选择；授权在固定截止时间前有效，退出重进、息屏或应用进程结束不会延长或撤销授权。清除时停数据、撤销权限或关闭模块仍可绕过，本功能不是设备所有者级家长控制。",
                                        "Each verification allows 1-60 minutes, defaults to 5 minutes, and does not remember the previous choice. The allowance keeps its fixed deadline across re-entry, screen lock and app process restarts. Clearing Time Stop data, revoking permissions, or disabling the module can bypass it; this is not device-owner parental control.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.parent_auth_ledger_title), fontWeight = FontWeight.Medium)
                        Text(
                            stringResource(
                                R.string.parent_auth_ledger_summary,
                                if (unlockLedger.requestsAreLowerBound) "≥${unlockLedger.requests}" else unlockLedger.requests.toString(),
                                if (unlockLedger.approvalsAreLowerBound) "≥${unlockLedger.approvals}" else unlockLedger.approvals.toString(),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (unlockLedger.requestsAreLowerBound || unlockLedger.approvalsAreLowerBound) {
                            Text(
                                stringResource(R.string.parent_auth_ledger_lower_bound),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item { HorizontalDivider() }

                }
                if (selectedCategory == 1) {
                item {
                    SettingsSectionTitle("保护方式")
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            localizedText(
                                context,
                                "所有管控应用统一使用所选链路，模式之间不会自动混合接管。",
                                "All managed apps use the selected controller. Modes never take over from one another automatically.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        ProtectionMode.values().forEach { mode ->
                            val label = when (mode) {
                                ProtectionMode.XPOSED -> "LSPosed"
                                ProtectionMode.ACCESSIBILITY -> "普通保护"
                            }
                            val description = when (mode) {
                                ProtectionMode.XPOSED -> "由目标应用内 Hook 精确计时并执行限制"
                                ProtectionMode.ACCESSIBILITY ->
                                    "无障碍识别前台，UsageStats 校准，到限显示管控页"
                            }
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    if (mode.usesNonRoot) {
                                        val accepted = context.getSharedPreferences(
                                            "ui",
                                            Context.MODE_PRIVATE,
                                        ).getBoolean(NON_ROOT_DISCLOSURE_ACCEPTED_KEY, false)
                                        if (!accepted) {
                                            pendingProtectionMode = mode
                                            showAccessibilityDisclosure = true
                                        } else {
                                            protectionMode = mode
                                        }
                                    } else {
                                        protectionMode = mode
                                    }
                                },
                                color = if (protectionMode == mode) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        if (protectionMode == mode) "●" else "○",
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(label, fontWeight = FontWeight.SemiBold)
                                        Text(description, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    val healthy = displayedProtectionPresentation.severity ==
                        ProtectionPresentationSeverity.HEALTHY
                    Surface(
                        color = if (healthy) {
                            healthColors.successContainer
                        } else {
                            healthColors.warningContainer
                        },
                        contentColor = if (healthy) {
                            healthColors.onSuccessContainer
                        } else {
                            healthColors.onWarningContainer
                        },
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Text(
                                protectionPresentationTitle(
                                    context,
                                    displayedProtectionPresentation,
                                ),
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                protectionPresentationDetail(
                                    context,
                                    displayedProtectionPresentation,
                                    xposedFrameworkConnected,
                                    xposedSnapshotStale,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = onRefreshProtectionStatus) {
                                    Text("刷新状态")
                                }
                                if (protectionMode == ProtectionMode.XPOSED) {
                                    TextButton(
                                        onClick = {
                                            onRequestScope(
                                                scopeSyncSnapshot.desiredPackages.ifEmpty {
                                                    missingScopePackages
                                                },
                                            )
                                        },
                                        enabled = !scopeSyncSnapshot.syncing &&
                                            (scopeSyncSnapshot.desiredPackages.isNotEmpty() ||
                                                missingScopePackages.isNotEmpty()),
                                    ) {
                                        Text(
                                            if (scopeSyncSnapshot.syncing) {
                                                localizedText(
                                                    context,
                                                    "等待作用域确认",
                                                    "Waiting for scope confirmation",
                                                )
                                            } else if (scopeSyncSnapshot.requestState != null ||
                                                scopeSyncSnapshot.revokedPackages.isNotEmpty()) {
                                                localizedText(
                                                    context,
                                                    "重新申请作用域",
                                                    "Request scope again",
                                                )
                                            } else {
                                                localizedText(
                                                    context,
                                                    "重新同步作用域",
                                                    "Resync scope",
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                            if (protectionMode == ProtectionMode.XPOSED) {
                                Text(
                                    protectionVerificationCounts(context, displayedProtectionPresentation),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    scopeSyncStatusText(context, scopeSyncSnapshot),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (
                                displayedProtectionPresentation.explicitIssuePackages.isNotEmpty()
                            ) {
                                val issuePackages = displayedProtectionPresentation.explicitIssuePackages.sorted()
                                // Package names are unreadable in a settings list; show the app label.
                                val issueLabels = remember(issuePackages) {
                                    issuePackages.take(3).map { packageName ->
                                        runCatching {
                                            context.packageManager.getApplicationLabel(
                                                context.packageManager.getApplicationInfo(packageName, 0),
                                            ).toString()
                                        }.getOrDefault(packageName)
                                    }
                                }
                                Text(
                                    localizedText(
                                        context,
                                        "明确异常：${displayedProtectionPresentation.explicitIssuePackages.size} 个应用",
                                        "Confirmed issues: ${displayedProtectionPresentation.explicitIssuePackages.size} apps",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    issueLabels.joinToString("\n"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (protectionMode == ProtectionMode.XPOSED) {
                                HookReloadControls(
                                    packages = com.liuml.apptimelimiter.core.HookReloadTargetPolicy.packages(xposedTargets),
                                    targets = xposedTargets,
                                    onRequestScope = onRequestScope,
                                    onRefreshStatus = onRefreshProtectionStatus,
                                )
                            }
                        }
                    }
                }
                if (protectionMode == ProtectionMode.XPOSED || protectionMode == ProtectionMode.ACCESSIBILITY) {
                    if (protectionMode == ProtectionMode.XPOSED) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        localizedText(context, "Root 强停增强", "Root force-stop enhancement"),
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        localizedText(
                                            context,
                                            if (protectionMode == ProtectionMode.XPOSED) {
                                                "LSPosed 无法完全停止时，可用 Root 强停整个应用包；失败仍执行原有退出逻辑。"
                                            } else {
                                                "普通保护可用。首次达到限制时请求 Root；失败会回退管控页。"
                                            },
                                            if (protectionMode == ProtectionMode.XPOSED) {
                                                "Use Root to stop the whole package when LSPosed cannot fully stop it; failures keep the existing exit behavior."
                                            } else {
                                                "Available for basic protection. Root is requested on the first limit; failures fall back to the restriction page."
                                            },
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Switch(
                                    checked = rootEnhancementEnabled,
                                    enabled = !rootAuthorizationPending,
                                    onCheckedChange = { enabled ->
                                        rootEnhancementEnabled = enabled
                                        if (enabled) {
                                            rootAuthorizationMode = protectionMode
                                            rootAuthorizationPending = true
                                            rootAuthorizationRequest++
                                        }
                                    },
                                )
                            }
                        }
                    } else {
                        rootEnhancementEnabled = false
                    }
                    if (protectionMode == ProtectionMode.ACCESSIBILITY) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    localizedText(context, "普通保护到限执行", "Basic protection limit action"),
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    localizedText(
                                        context,
                                        "无障碍始终负责识别和计时；强停失败会回退管控页。",
                                        "Accessibility always owns detection and timing. Failed force-stops fall back to the restriction page.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ForceStopEnhancement.entries.forEach { enhancement ->
                                        FilterChip(
                                            selected = accessibilityEnhancement == enhancement,
                                            enabled = !rootAuthorizationPending,
                                            onClick = {
                                                accessibilityEnhancement = enhancement
                                                if (enhancement == ForceStopEnhancement.ROOT) {
                                                    rootAuthorizationMode = protectionMode
                                                    rootAuthorizationPending = true
                                                    rootAuthorizationRequest++
                                                }
                                            },
                                            label = {
                                                Text(
                                                    when (enhancement) {
                                                        ForceStopEnhancement.NONE -> localizedText(context, "管控页", "Restriction page")
                                                        ForceStopEnhancement.ROOT -> "Root"
                                                        ForceStopEnhancement.SHIZUKU -> "Shizuku"
                                                    },
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (rootAuthorizationMessage.isNotBlank() && rootAuthorizationMode == protectionMode) {
                        item { Text(rootAuthorizationMessage, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (showNonRootRequirements) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    localizedText(
                                        context,
                                        "增强兼容检测",
                                        "Enhanced compatibility detection",
                                    ),
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    localizedText(
                                        context,
                                        "仅在部分系统漏发窗口事件时开启；增加包名级内容变化事件，但仍不读取页面节点、文字或输入内容。",
                                        "Use only when the system misses window events. It adds package-only content-change events without reading nodes, text, or input.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked =
                                    nonRootCompatibilityMode ==
                                        NonRootCompatibilityMode.ENHANCED_EVENTS,
                                onCheckedChange = { enabled ->
                                    nonRootCompatibilityMode = if (enabled) {
                                        NonRootCompatibilityMode.ENHANCED_EVENTS
                                    } else {
                                        NonRootCompatibilityMode.STANDARD
                                    }
                                },
                            )
                        }
                    }
                    item {
                        Surface(
                            color = if (accessibilityEnabled && usageAccessGranted) {
                                healthColors.successContainer
                            } else {
                                healthColors.warningContainer
                            },
                            contentColor = if (accessibilityEnabled && usageAccessGranted) {
                                healthColors.onSuccessContainer
                            } else {
                                healthColors.onWarningContainer
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    when (accessibilityRuntimeState) {
                                        AccessibilityRuntimeState.DISABLED ->
                                            localizedText(context, "无障碍服务尚未启用", "Accessibility service is disabled")
                                        AccessibilityRuntimeState.ENABLED_DISCONNECTED ->
                                            localizedText(context, "无障碍已开启，但服务尚未连接", "Accessibility is enabled, but the service is not connected")
                                        AccessibilityRuntimeState.CONNECTED ->
                                            localizedText(context, "无障碍服务已连接运行", "Accessibility service is connected and running")
                                    },
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    if (usageAccessGranted) {
                                        localizedText(context, "使用情况访问已授予", "Usage Access is granted")
                                    } else {
                                        localizedText(context, "使用情况访问尚未授予", "Usage Access is not granted")
                                    },
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    localizedText(
                                        context,
                                        "只读取当前前台应用包名，不读取页面节点、文字或输入内容；达到限制时显示管控页，启动失败才返回桌面。",
                                        "Only the foreground package name is used. Page nodes, text, and input are never read. Limits use the standalone restriction page and return Home only if it cannot open.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    localizedText(
                                        context,
                                        if (
                                            nonRootHealthSnapshot.lastForegroundAcceptedAtMillis > 0L
                                        ) {
                                            "最近识别：${foregroundSourceLabel(context, nonRootHealthSnapshot.lastForegroundSource)}"
                                        } else {
                                            "最近识别：等待目标应用事件"
                                        },
                                        if (
                                            nonRootHealthSnapshot.lastForegroundAcceptedAtMillis > 0L
                                        ) {
                                            "Last detection: ${foregroundSourceLabel(context, nonRootHealthSnapshot.lastForegroundSource)}"
                                        } else {
                                            "Last detection: waiting for a target-app event"
                                        },
                                    ),
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    localizedText(
                                        context,
                                        "界面状态：${nonRootHealthSnapshot.uiState.name}",
                                        "UI state: ${nonRootHealthSnapshot.uiState.name}",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (
                                        accessibilityRuntimeState !=
                                        AccessibilityRuntimeState.CONNECTED
                                    ) {
                                        TextButton(onClick = {
                                            val accepted = context.getSharedPreferences(
                                                "ui",
                                                Context.MODE_PRIVATE,
                                            ).getBoolean(
                                                NON_ROOT_DISCLOSURE_ACCEPTED_KEY,
                                                false,
                                            )
                                            if (accepted) {
                                                onRequestAccessibility()
                                            } else {
                                                showAccessibilityDisclosure = true
                                            }
                                        }) {
                                            Text(
                                                if (
                                                    accessibilityRuntimeState ==
                                                    AccessibilityRuntimeState.DISABLED
                                                ) {
                                                    localizedText(context, "启用无障碍", "Enable accessibility")
                                                } else {
                                                    localizedText(context, "检查无障碍连接", "Check accessibility connection")
                                                },
                                            )
                                        }
                                    }
                                    if (!usageAccessGranted) {
                                        TextButton(onClick = onRequestUsageAccess) {
                                            Text(localizedText(context, "授予使用情况访问", "Grant Usage Access"))
                                        }
                                    }
                                    TextButton(onClick = onOpenAppSystemSettings) {
                                        Text("自启动与电池设置")
                                    }
                                    TextButton(onClick = onRestorePermissionPrompts) {
                                        Text("恢复权限提醒")
                                    }
                                }
                            }
                        }
                    }
                    item {
                        val compatibility = nonRootHealthSnapshot.breakPageCompatibility
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("管控页兼容性", fontWeight = FontWeight.Medium)
                                Text(
                                    if (compatibility.lastFailureAtMillis > 0L) {
                                        localizedText(
                                            context,
                                            "最近失败：${formatWallClock(compatibility.lastFailureAtMillis)} · ${compatibility.lastFailureStage} · ${compatibility.lastFailureManufacturer}",
                                            "Latest failure: ${formatWallClock(compatibility.lastFailureAtMillis)} · ${compatibility.lastFailureStage} · ${compatibility.lastFailureManufacturer}",
                                        )
                                    } else {
                                        localizedText(
                                            context,
                                            "暂未检测到限制页被系统拦截",
                                            "No restriction-page blocking has been detected.",
                                        )
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (compatibility.lastFailureDetail.isNotBlank()) {
                                    Text(
                                        compatibility.lastFailureDetail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    localizedText(
                                        context,
                                        "若到限后不能打开限制页，请检查后台弹出界面、自启动和电池无限制。",
                                        "If the page cannot open at the limit, check background pop-ups, auto-start, and unrestricted battery use.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = onOpenOemCompatibilitySettings) {
                                    Text("打开兼容设置")
                                }
                            }
                        }
                    }
                    }
                    if (settingsVisibility.showShizukuDetails) {
                        item {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        when (shizukuState) {
                                            ShizukuExecutionState.READY ->
                                                "Shizuku 已连接并授权"
                                            ShizukuExecutionState.CONNECTING ->
                                                "正在连接 Shizuku"
                                            ShizukuExecutionState.PERMISSION_REQUIRED ->
                                                "Shizuku 等待授权"
                                            ShizukuExecutionState.UNAVAILABLE ->
                                                "未检测到运行中的 Shizuku"
                                            ShizukuExecutionState.FAILED ->
                                                "Shizuku 连接失败"
                                            ShizukuExecutionState.DISABLED ->
                                                "保存设置后启用 Shizuku 强制退出"
                                        },
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        "强停会丢失目标应用当前页面；Shizuku 非 Root 模式通常需要在重启后重新启动。",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    if (shizukuState != ShizukuExecutionState.READY) {
                                        FlowRow(
                                            horizontalArrangement =
                                                Arrangement.spacedBy(8.dp),
                                        ) {
                                            TextButton(onClick = onRequestShizukuPermission) {
                                                Text("请求 Shizuku 授权")
                                            }
                                            if (
                                                shizukuState ==
                                                ShizukuExecutionState.UNAVAILABLE ||
                                                shizukuState ==
                                                ShizukuExecutionState.FAILED
                                            ) {
                                                TextButton(onClick = onOpenShizukuGuide) {
                                                    Text("安装与启动指南")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item { HorizontalDivider() }

                }
                if (selectedCategory == 2) {
                item {
                    SettingsSectionTitle("外观")
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("颜色主题", fontWeight = FontWeight.Medium)
                        Text(
                            "所有管理页、管控弹窗和限制页同步使用",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppThemeColor.entries.forEach { color ->
                                FilterChip(
                                    selected = themeColor == color,
                                    onClick = {
                                        themeColor = color
                                    },
                                    label = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Surface(
                                                modifier = Modifier.size(14.dp),
                                                shape = CircleShape,
                                                color = themePreviewColor(color),
                                            ) {}
                                            Text(
                                                when (color) {
                                                    AppThemeColor.GREEN -> "健康绿"
                                                    AppThemeColor.BLUE -> "宁静蓝"
                                                    AppThemeColor.PURPLE -> "专注紫"
                                                },
                                            )
                                        }
                                    },
                                )
                            }
                        }
                        Text("明暗模式", fontWeight = FontWeight.Medium)
                        Text(
                            "选择舒适的浅色或深色界面",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppThemeMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = themeMode == mode,
                                    onClick = {
                                        themeMode = mode
                                    },
                                    label = {
                                        Text(
                                            when (mode) {
                                                AppThemeMode.SYSTEM -> "跟随系统"
                                                AppThemeMode.LIGHT -> "浅色"
                                                AppThemeMode.DARK -> "深色"
                                            },
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("时间短句", fontWeight = FontWeight.Medium)
                                Text(
                                    "在计划、全屏提醒和管控页显示",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked = timeQuotesEnabled,
                                onCheckedChange = { timeQuotesEnabled = it },
                            )
                        }
                        if (timeQuotesEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("使用内置短句")
                                Switch(
                                    checked = builtInTimeQuotesEnabled,
                                    onCheckedChange = { builtInTimeQuotesEnabled = it },
                                )
                            }
                            TextField(
                                value = customTimeQuotesText,
                                onValueChange = {
                                    customTimeQuotesText = it
                                        .lineSequence()
                                        .take(TimeQuotePolicy.MAX_CUSTOM_QUOTES)
                                        .joinToString("\n")
                                },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("自定义短句（每行一句）") },
                                supportingText = {
                                    val count = TimeQuotePolicy.parseCustomQuotes(
                                        customTimeQuotesText,
                                    ).size
                                    Text(
                                        "$count/${TimeQuotePolicy.MAX_CUSTOM_QUOTES} 句，" +
                                            "每句最多${TimeQuotePolicy.MAX_QUOTE_CODE_POINTS}字",
                                    )
                                },
                                minLines = 3,
                                maxLines = 6,
                            )
                            if (
                                !builtInTimeQuotesEnabled &&
                                TimeQuotePolicy.parseCustomQuotes(customTimeQuotesText).isEmpty()
                            ) {
                                Text(
                                    "当前没有可显示的短句",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }

                }
                if (selectedCategory == 3) {
                    item { SettingsSectionTitle(localizedText(context, "提醒与延时", "Reminders and extensions")) }
                if (settingsVisibility.showXposedExecution) {
                    item { HorizontalDivider() }
                    item {
                        SettingsSectionTitle("LSPosed 提醒与退出")
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("LSPosed 到限方式", fontWeight = FontWeight.Medium)
                            Text(
                                "只影响已被 Hook 接管的目标应用",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = limitEnforcementMode ==
                                        LimitEnforcementMode.FORCE_EXIT,
                                    onClick = {
                                        limitEnforcementMode =
                                            LimitEnforcementMode.FORCE_EXIT
                                    },
                                    label = { Text("强制退出（默认）") },
                                )
                                FilterChip(
                                    selected = limitEnforcementMode ==
                                        LimitEnforcementMode.EXTERNAL_BREAK_PAGE,
                                    onClick = {
                                        limitEnforcementMode =
                                            LimitEnforcementMode.EXTERNAL_BREAK_PAGE
                                    },
                                    label = { Text("管控页") },
                                )
                            }
                            if (
                                limitEnforcementMode ==
                                LimitEnforcementMode.EXTERNAL_BREAK_PAGE
                            ) {
                                Text(
                                    "达到限制后打开管控页，使目标界面自然暂停，并尽力暂停常见媒体。是否可以延时取决于当前规则和剩余次数；单次额度配合冷却时，结束后可继续原页面。切换方式后请强停并重开目标应用。",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            } else {
                                Text(
                                    "强制退出会关闭目标任务并结束当前 Hook 进程；多进程应用的独立后台服务可能继续运行，需要停止整个应用时可开启本模式的 Root 强停增强，失败保留基础限制。",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (protectionMode == ProtectionMode.XPOSED &&
                                    !com.liuml.apptimelimiter.security.PomodoroAlarmScheduler.canScheduleExact(context)) {
                                    Text(
                                        if (UiLanguage.isEnglish(context)) "Without Alarms & reminders access, background schedule enforcement may be delayed."
                                        else "未授予「闹钟和提醒」权限，后台时段强停可能延后。",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(stringResource(R.string.settings_allow_session_replan), Modifier.weight(1f))
                        Switch(checked = replanEnabled, onCheckedChange = { replanEnabled = it })
                    }
                }
                run {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(localizedText(context, "到限前提醒", "Reminder before the limit"), fontWeight = FontWeight.Medium)
                                Text(
                                    localizedText(context, "到限前约 30 秒显示一条顶部提示", "Show a small tip about 30 seconds before the limit"),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked = warningEnabled,
                                onCheckedChange = { warningEnabled = it },
                            )
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(localizedText(context, "震动提醒", "Vibration"), fontWeight = FontWeight.Medium)
                                Text(
                                    localizedText(context, "顶部提示显示时震动一次", "Vibrate once when the tip appears"),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked = vibrationEnabled,
                                onCheckedChange = { vibrationEnabled = it },
                                enabled = warningEnabled,
                            )
                        }
                    }
                }
                run {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(localizedText(context, "进入应用时提示用时", "Usage tip on app entry"), fontWeight = FontWeight.Medium)
                                Text(localizedText(context, "进入管控应用时短暂显示今日使用与剩余时间。", "Briefly show today's usage and remaining time on entry."), style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = openUsageTipEnabled, onCheckedChange = { openUsageTipEnabled = it })
                        }
                    }
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(localizedText(context, "今日累计每满 30 分钟提醒", "Remind after each 30 minutes used today"), fontWeight = FontWeight.Medium)
                                Text(
                                    localizedText(
                                        context,
                                        "每个管控应用在前台累计达到 30、60、90 分钟等档位时提醒。退出前预警和管控操作优先。普通模式需允许通知。",
                                        "Remind at each 30-minute milestone of daily usage for each managed app, showing actual usage and available remaining time. Group allowances are shared by members. Normal mode requires notification permission.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked = usageMilestoneReminderEnabled,
                                onCheckedChange = { enabled ->
                                    usageMilestoneReminderEnabled = enabled
                                    if (
                                        enabled &&
                                            protectionMode.usesNonRoot &&
                                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                                            android.content.pm.PackageManager.PERMISSION_GRANTED
                                    ) {
                                        (context as? Activity)?.requestPermissions(
                                            arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                                            USAGE_MILESTONE_NOTIFICATION_PERMISSION_REQUEST,
                                        )
                                    }
                                },
                            )
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(localizedText(context, "延时功能", "Time extensions"), fontWeight = FontWeight.Medium)
                                Text(
                                    localizedText(
                                        context,
                                        "到达限制提醒时允许免费延长使用，仍受每日和每轮次数限制；关闭后不显示延时入口。",
                                        "Allow free extensions from the limit reminder, subject to daily and per-session limits. Turn this off to hide the extension option.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked = extensionEnabled,
                                onCheckedChange = { extensionEnabled = it },
                            )
                        }
                    }
                    item {
                        TextField(
                            value = extensionMinutes,
                            onValueChange = {
                                extensionMinutes = it.filter(Char::isDigit).take(2)
                            },
                            label = { Text(localizedText(context, "单次最长延时（分钟）", "Maximum extension (minutes)")) },
                            supportingText = {
                                val max = RuleRepository.MAX_EXTENSION_SECONDS / 60L
                                Text(localizedText(context, "可设置 1–${max} 分钟", "Choose 1–$max minutes"))
                            },
                            keyboardOptions =
                                KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = extensionMinutes.isNotEmpty() &&
                                parsedMinutes == null,
                            enabled = extensionEnabled,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    item {
                        TextField(
                            value = extensionDailyLimitText,
                            onValueChange = {
                                extensionDailyLimitText = it.filter(Char::isDigit).take(2)
                            },
                            label = { Text(localizedText(context, "每日共享延时次数", "Shared daily extension count")) },
                            supportingText = {
                                val max = ExtensionQuotaPolicy.MAX_DAILY_LIMIT
                                Text(localizedText(context, "可设置 1–$max 次，全部应用共享", "Choose 1–$max; shared by all apps"))
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = extensionDailyLimitText.isNotEmpty() &&
                                parsedExtensionDailyLimit == null,
                            enabled = extensionEnabled,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    item {
                        if (extensionEnabled) {
                            Text(
                                localizedText(context, "每轮可延时一次，分组成员共享这次机会。", "One extension per round, shared by apps in a group."),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (protectionMode == ProtectionMode.XPOSED &&
                                OemCompatibilityNavigator.vendorFamily(Build.MANUFACTURER) == "XIAOMI"
                            ) {
                                Text(
                                    localizedText(
                                        context,
                                        "如果时停未运行时看不到延时入口，请在应用信息中允许时停自启动。",
                                        "If Extend is missing when Time Stop is not running, allow autostart for Time Stop in App info.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = onOpenAppSystemSettings) {
                                    Text(localizedText(context, "自启动与电池设置", "Autostart and battery settings"))
                                }
                            }
                        }
                    }
                }
                item { HorizontalDivider() }

                }
                if (selectedCategory == 4) {
                item {
                    SettingsSectionTitle("统计与诊断")
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("使用时长统计", fontWeight = FontWeight.Medium)
                            Text(
                                "统计页按需读取系统数据；共享额度会保留必要的内部计时",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(
                            checked = usageStatsEnabled,
                            onCheckedChange = { usageStatsEnabled = it },
                        )
                    }
                }
                if (usageStatsEnabled) {
                    item {
                        Surface(
                            color = if (usageAccessGranted) {
                                healthColors.successContainer
                            } else {
                                healthColors.warningContainer
                            },
                            contentColor = if (usageAccessGranted) {
                                healthColors.onSuccessContainer
                            } else {
                                healthColors.onWarningContainer
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (usageAccessGranted) "使用情况访问权限已授予" else "尚未授予使用情况访问权限",
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        "仅在查看统计或校验每日限额时按需读取，不会常驻后台",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                if (!usageAccessGranted) {
                                    TextButton(onClick = onRequestUsageAccess) { Text("去授权") }
                                }
                            }
                        }
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("诊断日志", fontWeight = FontWeight.Medium)
                            Text(
                                localizedText(context, "记录包名、时间、管控阶段及结果；事件时间线保留 7 天、最多 10,000 条，仅主动反馈时导出，不记录 PIN 或授权令牌。", "Stores package names, times, control stages and outcomes. Timeline retains up to 10,000 records for 7 days, exported only when you share feedback. PINs and authorization tokens are excluded."),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(
                            checked = diagnosticsEnabled,
                            onCheckedChange = { diagnosticsEnabled = it },
                        )
                    }
                }
                item { HorizontalDivider() }

                }
                if (selectedCategory == 5) {
                item {
                    SettingsSectionTitle("应用设置")
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(context.getString(R.string.full_audit_language), fontWeight = FontWeight.Medium)
                        Text(context.getString(R.string.full_audit_display_language),
                            style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppLanguageMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = languageMode == mode,
                                    onClick = { languageMode = mode },
                                    label = {
                                        Text(
                                            when (mode) {
                                                AppLanguageMode.SYSTEM -> context.getString(R.string.full_audit_follow_system)
                                                AppLanguageMode.SIMPLIFIED_CHINESE -> "简体中文"
                                                AppLanguageMode.ENGLISH -> "English"
                                            },
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
                if (settingsVisibility.showLauncherIconControl) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (settingsVisibility.launcherControlIsRecoveryOnly) {
                                        "恢复桌面图标"
                                    } else {
                                        "隐藏桌面图标"
                                    },
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    if (settingsVisibility.launcherControlIsRecoveryOnly) {
                                        "当前无法确认 LSPosed 设置入口，请恢复图标避免无法打开时停"
                                    } else {
                                        "仅在 LSPosed 设置入口可用时提供；隐藏后从模块页打开"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked = launcherIconHidden,
                                onCheckedChange = { hidden ->
                                    if (!settingsVisibility.launcherControlIsRecoveryOnly ||
                                        !hidden
                                    ) {
                                        launcherIconHidden = hidden
                                    }
                                },
                            )
                        }
                    }
                }
                if (launcherIconHidden && settingsVisibility.showLauncherIconControl) {
                    item {
                        Surface(
                            color = healthColors.dangerContainer,
                            contentColor = healthColors.onDangerContainer,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    if (settingsVisibility.launcherControlIsRecoveryOnly) {
                                        "当前未检测到可用的 LSPosed 设置入口，请关闭上方开关恢复桌面图标；也可连接电脑执行："
                                    } else {
                                        "隐藏后桌面缓存图标可能短暂残留。可从 LSPosed 模块页进入；也可连接电脑执行："
                                    },
                                    color = healthColors.onDangerContainer,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    LauncherIconController.RECOVERY_COMMAND,
                                    color = healthColors.onDangerContainer.copy(alpha = 0.82f),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                TextButton(onClick = onCopyRecoveryCommand) {
                                    Text("复制恢复命令")
                                }
                            }
                        }
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("隐藏后台任务卡片", fontWeight = FontWeight.Medium)
                            Text(
                                "离开时停后从最近任务中移除时停卡片；重新打开时自动创建新的任务",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = hideRecentsPreview,
                            onCheckedChange = { hidden ->
                                hideRecentsPreview = hidden
                                context.getSharedPreferences(UI_PREFERENCES, Context.MODE_PRIVATE)
                                    .edit()
                                    .putBoolean(HIDE_RECENTS_CARD_KEY, hidden)
                                    .apply()
                            },
                        )
                    }
                }
                item { HorizontalDivider() }

                }
                if (selectedCategory == 6) {
                item {
                    SettingsSectionTitle(
                        localizedText(context, "数据与备份", "Data and backup"),
                    )
                }
                item {
                    SettingsEntry(
                        title = localizedText(context, "导出配置", "Export configuration"),
                        description = localizedText(
                            context,
                            "导出明文 JSON，包含规则、分组和便携设置；不包含 PIN、统计或运行状态",
                            "Export plaintext JSON with rules, groups, and portable settings. PIN, statistics, and runtime state are excluded.",
                        ),
                        action = localizedText(context, "导出 ›", "Export ›"),
                        onClick = onExportBackup,
                    )
                }
                item {
                    SettingsEntry(
                        title = localizedText(context, "导入配置", "Import configuration"),
                        description = localizedText(
                            context,
                            "预览后全量替换当前规则；设备保护方式和管控锁保持不变",
                            "Preview, then replace all current rules. Device protection mode and Control Lock remain unchanged.",
                        ),
                        action = localizedText(context, "选择文件 ›", "Choose file ›"),
                        onClick = onImportBackup,
                    )
                }
                item {
                    SettingsEntry(
                        title = localizedText(context, "WebDAV 同步", "WebDAV sync"),
                        description = localizedText(
                            context,
                            "加密上传和下载便携配置，不包含管控锁、统计或运行状态",
                            "Encrypted portable configuration sync. Control Lock, statistics, and runtime state are excluded.",
                        ),
                        action = localizedText(context, "配置 ›", "Configure ›"),
                        onClick = onWebDav,
                    )
                }
                if (missingBackupPackages.isNotEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    localizedText(
                                        context,
                                        "待安装应用规则 ${missingBackupPackages.size} 项",
                                        "${missingBackupPackages.size} rules waiting for app installation",
                                    ),
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    missingBackupPackages.sorted().take(3).joinToString("\n") +
                                        if (missingBackupPackages.size > 3) "\n…" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = onManageMissingBackupRules) {
                                    Text(localizedText(context, "查看与删除 ›", "View and delete ›"))
                                }
                            }
                        }
                    }
                }
                backupStatus?.let { status ->
                    item {
                        Text(
                            status,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item {
                    Text(
                        localizedText(
                            context,
                            "备份文件是明文，可能包含受管应用包名和时间规则，请勿随意分享。",
                            "Backup files are plaintext and may reveal managed app package names and time rules. Do not share them casually.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item { HorizontalDivider() }

                }
                if (selectedCategory == 7) {
                item {
                    SettingsSectionTitle(stringResource(R.string.audit_support_section))
                }
                item {
                    SettingsEntry(
                        title = localizedText(context, "重新打开首次引导", "Reopen setup guide"),
                        description = localizedText(
                            context,
                            "重新检查保护方式、权限和目标应用；不会清空现有规则",
                            "Review protection mode, permissions, and target app without clearing existing rules",
                        ),
                        action = localizedText(context, "开始 ›", "Start ›"),
                        onClick = onOpenOnboarding,
                    )
                }
                item {
                    SettingsEntry(
                        title = "检查更新",
                        description = "从 GitHub Releases 检查并下载新版 APK",
                        action = "检查 ›",
                        onClick = onCheckUpdates,
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("自动检查更新", fontWeight = FontWeight.Medium)
                            Text(
                                localizedText(context, "每次打开时停检查；同一新版每日最多提醒一次", "Check whenever you open Time Stop; remind once a day per release"),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(
                            checked = automaticUpdateCheckEnabled,
                            onCheckedChange = { automaticUpdateCheckEnabled = it },
                        )
                    }
                }
                item {
                    SettingsEntry(
                        title = localizedText(context, "内测交流群", "Beta community"),
                        description = localizedText(context, "选择 Telegram 或 QQ 群，交流使用问题与建议；异常反馈请附日志文件", "Choose Telegram or QQ to discuss issues and suggestions; include a log file when reporting a problem"),
                        action = localizedText(context, "选择群聊 ›", "Choose group ›"),
                        onClick = onJoinBeta,
                    )
                }
                item {
                    SettingsEntry(
                        title = stringResource(R.string.audit_support_feedback_title),
                        description = stringResource(R.string.audit_support_feedback_description),
                        action = stringResource(R.string.audit_support_feedback_action),
                        onClick = onFeedback,
                    )
                }
                item {
                    SettingsEntry(
                        title = "关于",
                        description = "版本、项目主页和联系方式",
                        action = "查看 ›",
                        onClick = onAbout,
                    )
                }
                item { HorizontalDivider() }
                item {
                    SettingsEntry(
                        title = "支持开发",
                        description = "支付宝或微信扫码支持开发",
                        action = "查看收款码 ›",
                        onClick = onDonate,
                    )
                }
                }

            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(draftSettings)
                },
                enabled = !rootAuthorizationPending &&
                    (!extensionEnabled || (parsedMinutes != null && parsedExtensionDailyLimit != null)),
            ) { Text(localizedText(context, "保存", "Save")) }
        },
        dismissButton = { TextButton(onClick = dismissSettings) { Text(localizedText(context, "返回", "Back")) } },
    )

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(localizedText(context, "放弃未保存的修改？", "Discard unsaved changes?")) },
            text = { Text(localizedText(context, "普通设置尚未保存；已单独确认的 PIN、安全和系统授权操作不会撤销。", "Setting changes have not been saved. PIN, security and system permission actions already confirmed separately will remain in effect.")) },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; onDismiss() }) { Text(localizedText(context, "放弃修改", "Discard changes")) } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(localizedText(context, "继续编辑", "Keep editing")) } },
        )
    }

    if (showAccessibilityDisclosure) {
        AlertDialog(
            onDismissRequest = {
                showAccessibilityDisclosure = false
                pendingProtectionMode = null
            },
            title = {
                Text(
                    localizedText(
                        context,
                        "无障碍服务用途说明",
                        "Accessibility service disclosure",
                    ),
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        localizedText(
                            context,
                            "时停使用无障碍服务识别当前前台应用，并在用户保存的时间规则触发时显示计划选择浮层或管控页；限制页启动失败时返回桌面。",
                            "Time Stop uses accessibility events to identify the foreground app and show the saved session-plan picker or restriction page. It returns Home only if the restriction page cannot open.",
                        ),
                    )
                    Text(
                        localizedText(
                            context,
                            "标准模式只接收窗口变化；可选增强兼容模式还接收包名级内容变化事件。两种模式都不会读取页面节点、文字、账号、输入内容或通知，也不会上传无障碍事件。",
                            "Standard mode receives window changes only. Optional enhanced compatibility mode also receives package-only content-change events. Neither mode reads nodes, text, accounts, input, or notifications, and accessibility events are never uploaded.",
                        ),
                    )
                    Text(
                        localizedText(
                            context,
                            "普通保护属于自我时间管理。你可以随时在系统设置中关闭服务；关闭后非 Root 管控将停止。",
                            "Basic protection is intended for self-management. You can disable the service in system settings at any time; non-root protection then stops.",
                        ),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        // T38：无障碍声明“已知悉”标记；丢失只会让声明重新弹出（更保守的方向），它不是授权凭据，故用 apply()。
                        context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                            .edit()
                            .putBoolean(NON_ROOT_DISCLOSURE_ACCEPTED_KEY, true)
                            .apply()
                        showAccessibilityDisclosure = false
                        protectionMode = pendingProtectionMode ?: ProtectionMode.ACCESSIBILITY
                        pendingProtectionMode = null
                        onRequestAccessibility()
                    },
                ) {
                    Text(
                        localizedText(
                            context,
                            "同意并前往启用",
                            "Agree and enable",
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showAccessibilityDisclosure = false
                        pendingProtectionMode = null
                    },
                ) {
                    Text(localizedText(context, "暂不开启", "Not now"))
                }
            },
        )
    }
}

@Composable
private fun SettingsSectionTitle(title: String) {
    Text(
        title,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.titleSmall,
    )
}

private fun themePreviewColor(color: AppThemeColor): Color = when (color) {
    AppThemeColor.GREEN -> Color(0xFF276B4E)
    AppThemeColor.BLUE -> Color(0xFF315F91)
    AppThemeColor.PURPLE -> Color(0xFF6B4EA0)
}

@Composable
private fun SettingsEntry(
    title: String,
    description: String,
    action: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(action, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun UpdateResultDialog(
    result: UpdateCheckResult,
    onDismiss: () -> Unit,
    onDownload: (ReleaseInfo) -> Unit,
    onOpenPage: (ReleaseInfo) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (result) {
                    is UpdateCheckResult.Available -> "发现新版本 ${result.release.version}"
                    is UpdateCheckResult.UpToDate -> "已是最新版本"
                    is UpdateCheckResult.Error -> "检查更新失败"
                },
            )
        },
        text = {
            when (result) {
                is UpdateCheckResult.Available -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("当前版本：${BuildConfig.VERSION_NAME}")
                        Text(
                            result.release.notes.ifBlank { "该版本没有填写更新说明。" },
                            modifier = Modifier.heightIn(max = 360.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = { onOpenPage(result.release) }) {
                            Text("在 GitHub 查看发布页")
                        }
                    }
                }
                is UpdateCheckResult.UpToDate -> Text(
                    "当前版本 ${BuildConfig.VERSION_NAME}，GitHub 最新版本 ${result.latestVersion}。",
                )
                is UpdateCheckResult.Error -> Text(
                    "${result.message}\n请检查网络连接，或稍后重试。",
                )
            }
        },
        confirmButton = {
            if (result is UpdateCheckResult.Available) {
                Button(onClick = { onDownload(result.release) }) { Text("下载 APK") }
            } else {
                Button(onClick = onDismiss) { Text("确定") }
            }
        },
        dismissButton = {
            if (result is UpdateCheckResult.Available) {
                TextButton(onClick = onDismiss) { Text("稍后") }
            }
        },
    )
}

@Composable
private fun FeedbackPreviewDialog(
    draft: FeedbackSender.Draft,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedText(context, "诊断日志文件已准备", "Diagnostic file ready")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    localizedText(context,
                        "通过系统分享面板发送日志文件。选择邮件时将预填收件人 ${FeedbackSender.EMAIL}、主题和问题说明，请补充复现步骤后自行发送。",
                        "Share the log file using the system share sheet. Email receives ${FeedbackSender.EMAIL}, a subject and an issue template. Add reproduction steps and send when ready."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "${draft.attachment.name} (${draft.attachmentBytes} bytes)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onShare,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(localizedText(context, "分享日志文件", "Share log file")) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(localizedText(context, "关闭", "Close")) } },
    )
}

private enum class DonationChannel {
    ALIPAY,
    WECHAT,
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun DonationPromptDialog(
    onSupport: () -> Unit,
    onLater: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onLater,
        title = {
            Text(
                localizedText(
                    context,
                    "如果时停帮到了你",
                    "If Time Stop has helped you",
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    localizedText(
                        context,
                        "时停不包含广告，并持续适配新的 Android 与 LSPosed 版本。",
                        "Time Stop contains no ads and keeps adapting to new Android and LSPosed versions.",
                    ),
                )
                Text(
                    localizedText(
                        context,
                        "如果它帮你少刷了一会儿、按计划休息，欢迎请开发者喝杯咖啡。每一份支持都会鼓励我继续修复兼容问题、完善使用体验。",
                        "If it helped you scroll less or rest on time, you can buy the developer a coffee. Every contribution encourages continued compatibility fixes and improvements.",
                    ),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    localizedText(
                        context,
                        "捐助完全自愿。",
                        "Donations are entirely optional.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = onSupport) {
                Text(localizedText(context, "看看支持方式", "View support options"))
            }
        },
        dismissButton = {
            TextButton(onClick = onLater) {
                Text(localizedText(context, "稍后再说", "Maybe later"))
            }
        },
    )
}

@Composable
private fun GithubStarPromptDialog(onOpenGithub: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedText(context, "在 GitHub 收藏时停", "Star Time Stop on GitHub")) },
        text = {
            Text(localizedText(
                context,
                "如果时停对你有帮助，欢迎在 GitHub 仓库点一下 Star，免费支持开发。",
                "If Time Stop has helped you, give it a Star on GitHub to support development for free.",
            ))
        },
        confirmButton = {
            Button(onClick = onOpenGithub) {
                Text(localizedText(context, "去 GitHub 收藏", "Open GitHub to star"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(localizedText(context, "关闭", "Close"))
            }
        },
    )
}

/**
 * Maps a WebDAV failure reason to a readable sentence.
 *
 * The raw reason is a protocol-level code (`webdav_strong_etag_required`, …); it stays in the log
 * so support can grep it, while the dialog only shows text a user can act on.
 */
private fun webDavFailureMessage(context: Context, reason: String?): String {
    if (reason.isNullOrBlank()) return context.getString(com.liuml.apptimelimiter.R.string.webdav_error_generic)
    android.util.Log.w("AppTimeLimiter", "webdav_failure reason=$reason")
    val id = when (reason) {
        "webdav_strong_etag_required" -> com.liuml.apptimelimiter.R.string.webdav_error_strong_etag
        "webdav_conflict" -> com.liuml.apptimelimiter.R.string.webdav_error_conflict
        "webdav_verify_failed" -> com.liuml.apptimelimiter.R.string.webdav_error_verify_failed
        "webdav_https_required" -> com.liuml.apptimelimiter.R.string.webdav_error_https_required
        "webdav_busy" -> com.liuml.apptimelimiter.R.string.webdav_error_busy
        else -> com.liuml.apptimelimiter.R.string.webdav_error_generic
    }
    return context.getString(id)
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun WebDavDialog(
    onLoad: suspend () -> Result<SavedWebDavConfig>,
    languageMode: AppLanguageMode,
    onDismiss: () -> Unit,
    onSave: suspend (SavedWebDavConfig) -> Boolean,
    onSync: suspend (SavedWebDavConfig) -> WebDavResult,
    onDownload: suspend (SavedWebDavConfig) -> Result<PortableBackupV1>,
    onApplyRemote: (PortableBackupV1) -> Unit,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val wording = remember(context, languageMode, configuration) {
        com.liuml.apptimelimiter.backup.BackupPreviewText(
            AppLocaleController.resolvedLanguage(context, languageMode) == SupportedLanguage.ENGLISH,
        )
    }
    val scope = rememberCoroutineScope()
    var endpoint by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var syncPassword by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var syncPasswordVisible by remember { mutableStateOf(false) }
    var autoSync by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var loadRevision by remember { mutableIntStateOf(0) }
    var remoteBackup by remember { mutableStateOf<PortableBackupV1?>(null) }
    var remoteError by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(loadRevision) {
        loading = true
        try {
            onLoad().onSuccess {
                endpoint = it.endpoint
                username = it.username
                password = it.password
                syncPassword = it.syncPassword
                autoSync = it.autoSync
                loaded = true
                remoteError = null
            }.onFailure { remoteError = wording.text("配置读取失败，请重试", "Could not load configuration. Try again.") }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            remoteError = wording.text("配置读取失败，请重试", "Could not load configuration. Try again.")
        } finally {
            loading = false
        }
    }
    val config = SavedWebDavConfig(endpoint.trim(), username, password, syncPassword, autoSync)
    fun perform(action: suspend () -> Unit) {
        if (busy || !loaded) return
        busy = true
        remoteError = null
        status = null
        scope.launch {
            try { action() }
            catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                remoteError = wording.text("操作失败，输入已保留，请重试", "Operation failed. Your input is retained; try again.")
            } finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(wording.text("WebDAV 同步", "WebDAV sync")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(wording.text("备份使用 AES-GCM 加密。同步密码不会上传云端，请牢记。", "Backups are encrypted with AES-GCM. Your sync password is never uploaded. Keep it safe."), style = MaterialTheme.typography.bodySmall)
                if (loading || busy) CircularProgressIndicator(Modifier.size(24.dp))
                if (!loaded && !loading) TextButton(onClick = { loadRevision++ }) { Text(wording.text("重新读取", "Reload")) }
                OutlinedTextField(endpoint, { endpoint = it }, enabled = loaded && !busy, label = { Text(wording.text("WebDAV 地址", "WebDAV URL")) }, singleLine = true)
                OutlinedTextField(username, { username = it }, enabled = loaded && !busy, label = { Text(wording.text("用户名", "Username")) }, singleLine = true)
                OutlinedTextField(password, { password = it }, enabled = loaded && !busy,
                    label = { Text(wording.text("WebDAV 密码", "WebDAV password")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { TextButton(enabled = loaded && !busy, onClick = { passwordVisible = !passwordVisible }) {
                        Text(if (passwordVisible) wording.text("隐藏", "Hide") else wording.text("显示", "Show"))
                    } })
                OutlinedTextField(syncPassword, { syncPassword = it }, enabled = loaded && !busy,
                    label = { Text(wording.text("同步密码", "Sync password")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (syncPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { TextButton(enabled = loaded && !busy, onClick = { syncPasswordVisible = !syncPasswordVisible }) {
                        Text(if (syncPasswordVisible) wording.text("隐藏", "Hide") else wording.text("显示", "Show"))
                    } })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(wording.text("打开时自动同步", "Sync automatically on launch"), Modifier.weight(1f))
                    Switch(checked = autoSync, onCheckedChange = { autoSync = it }, enabled = loaded && !busy)
                }
                remoteError?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error)
                }
                status?.let { Text(it) }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = loaded && !busy, onClick = { perform {
                    onDownload(config).onSuccess { remoteBackup = it }.onFailure {
                        remoteError = webDavFailureMessage(context, it.message)
                    }
                } }) { Text(wording.text("下载", "Download")) }
                TextButton(enabled = loaded && !busy, onClick = { perform {
                    when (val result = onSync(config)) {
                        is WebDavResult.Success -> status = wording.text("WebDAV 上传成功", "WebDAV upload succeeded")
                        is WebDavResult.Conflict -> remoteError = wording.text("云端配置已变化，请先下载并预览差异", "Cloud configuration changed. Download and review the differences first.")
                        is WebDavResult.Failure -> remoteError = webDavFailureMessage(context, result.reason)
                    }
                } }) { Text(wording.text("上传", "Upload")) }
                Button(enabled = loaded && !busy, onClick = { perform {
                    if (onSave(config)) {
                        Toast.makeText(context, wording.text("WebDAV 配置已保存", "WebDAV configuration saved"), Toast.LENGTH_SHORT).show()
                        onDismiss()
                    } else remoteError = wording.text("配置保存失败，输入已保留，请重试", "Save failed. Your input is retained; try again.")
                } }) { Text("保存") }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } },
    )
    remoteBackup?.let { backup ->
        AlertDialog(
            onDismissRequest = { remoteBackup = null },
            title = { Text(wording.text("发现云端配置", "Cloud configuration found")) },
            text = { Text(wording.text(
                "包含 ${backup.rules.size} 项规则和 ${backup.groups.size} 个分组。下一步查看差异，确认后整体替换本机便携配置。",
                "Contains ${backup.rules.size} rules and ${backup.groups.size} groups. Review the differences next, then confirm to replace the local portable configuration.",
            )) },
            confirmButton = {
                Button(onClick = { onApplyRemote(backup); remoteBackup = null; onDismiss() }) {
                    Text(wording.text("预览差异", "Preview differences"))
                }
            },
            dismissButton = { TextButton(onClick = { remoteBackup = null }) { Text(wording.text("取消", "Cancel")) } },
        )
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun DonationDialog(
    onDismiss: () -> Unit,
    onOpenAlipay: () -> Unit,
    onOpenWechat: () -> Unit,
) {
    val context = LocalContext.current
    var channel by rememberSaveable { mutableStateOf(DonationChannel.ALIPAY) }
    val isAlipay = channel == DonationChannel.ALIPAY
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(localizedText(context, "支持时停开发", "Support Time Stop development"))
        },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = isAlipay,
                            onClick = { channel = DonationChannel.ALIPAY },
                            label = { Text("支付宝") },
                        )
                        FilterChip(
                            selected = !isAlipay,
                            onClick = { channel = DonationChannel.WECHAT },
                            label = { Text("微信支付") },
                        )
                    }
                }
                item {
                    Image(
                        painter = painterResource(
                            if (isAlipay) {
                                R.drawable.donation_alipay_qr
                            } else {
                                R.drawable.donation_wechat_qr
                            },
                        ),
                        contentDescription = localizedText(
                            context,
                            if (isAlipay) "支付宝收款码" else "微信收款码",
                            if (isAlipay) "Alipay payment QR code" else "WeChat Pay QR code",
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 430.dp)
                            .clip(RoundedCornerShape(18.dp)),
                        contentScale = ContentScale.Fit,
                    )
                }
                item {
                    Text(
                        localizedText(
                            context,
                            if (isAlipay) {
                                "点击下方按钮可直接尝试打开该支付宝收款页。付款前请核对收款人 TAVPR（**亮）。"
                            } else {
                                "微信可能阻止外部应用直接打开个人收款码；若无法跳转，请截图后在微信扫一扫中从相册识别。付款前请核对收款人懒云（**亮）。"
                            },
                            if (isAlipay) {
                                "Tap below to open this Alipay payment page. Verify the recipient before paying."
                            } else {
                                "WeChat may block direct personal payment links. If so, take a screenshot and scan it from the WeChat album."
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = if (isAlipay) onOpenAlipay else onOpenWechat) {
                Text(
                    localizedText(
                        context,
                        if (isAlipay) "打开支付宝付款" else "尝试打开微信付款",
                        if (isAlipay) "Open Alipay" else "Try WeChat Pay",
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(localizedText(context, "关闭", "Close"))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun XingzhouInfoSheet(
    title: String,
    onDismiss: () -> Unit,
    actions: @Composable () -> Unit,
    body: @Composable () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(horizontal = 20.dp)) {
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                HorizontalDivider()
                body()
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) { actions() }
        }
    }
}

@Composable
private fun AboutDialog(
    onDismiss: () -> Unit,
    onOpenRepository: () -> Unit,
    onFeedback: () -> Unit,
    onJoinQqGroup: () -> Unit,
) {
    var showSoftwareNotice by remember { mutableStateOf(false) }
    if (showSoftwareNotice) {
        SoftwareNoticeDialog(onDismiss = { showSoftwareNotice = false })
        return
    }

    XingzhouInfoSheet(title = "关于时停", onDismiss = onDismiss, actions = {
        Button(onClick = onDismiss) { Text("关闭") }
    }) {
        Text("版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        Text("Android / LSPosed 应用前台使用时长限制模块。")
        Text("每轮使用上限、每日累计、每周可用时段和到限后冷却可以组合使用。")
        Text("反馈邮箱：${FeedbackSender.EMAIL}")
        TextButton(onClick = onOpenRepository) { Text("打开 GitHub 项目主页") }
        TextButton(onClick = onJoinQqGroup) { Text("加入 QQ 群：$QQ_GROUP_NUMBER") }
        TextButton(onClick = onFeedback) { Text("发送问题反馈") }
        TextButton(onClick = { showSoftwareNotice = true }) { Text("查看软件声明") }
    }
}

@Composable
private fun SoftwareNoticeDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("软件声明") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("时停项目原创内容保留全部权利。公开可见不代表授予复制、修改、再发布或商业销售许可。")
                Text("未经项目作者书面授权，不得抄袭、改名冒充、打包倒卖、收费分发或将本软件用于其他商业产品。")
                Text("第三方开源组件仍分别遵循其原有许可证；法律规定的合理使用及其他法定权利不受本声明限制。")
                Text(
                    "完整条款见项目仓库根目录 LICENSE 文件。",
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("我已了解") } },
    )
}

private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        .onFailure {
            val copy = localizedText(context, "复制链接", "Copy link")
            android.app.AlertDialog.Builder(context)
                .setTitle(localizedText(context, "无法打开链接", "Could not open link"))
                .setMessage(url)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(copy) { _, _ ->
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText(copy, url))
                }
                .show()
        }
}

private fun openAlipayDonation(context: Context): Boolean {
    val transferUri = Uri.Builder()
        .scheme("alipays")
        .authority("platformapi")
        .appendPath("startapp")
        .appendQueryParameter("saId", "10000007")
        .appendQueryParameter("qrcode", DonationLinkPolicy.ALIPAY_QR_CONTENT)
        .build()
    val transferIntent = Intent(Intent.ACTION_VIEW, transferUri)
        .setPackage(DonationLinkPolicy.ALIPAY_PACKAGE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    return runCatching {
        context.startActivity(transferIntent)
        true
    }.getOrElse {
        Toast.makeText(
            context,
            localizedText(
                context,
                "无法直接打开支付宝收款页，请使用页面中的收款码",
                "Could not open the Alipay payment page. Please use the QR code.",
            ),
            Toast.LENGTH_LONG,
        ).show()
        false
    }
}

private fun openWechatDonation(context: Context): Boolean {
    val transferIntent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse(DonationLinkPolicy.WECHAT_QR_CONTENT),
    )
        .setPackage(DonationLinkPolicy.WECHAT_PACKAGE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching {
        context.startActivity(transferIntent)
        true
    }.getOrElse {
        Toast.makeText(
            context,
            localizedText(
                context,
                "微信不允许直接打开此个人收款码，请截图后在微信扫一扫中从相册识别",
                "WeChat blocked this personal payment link. Take a screenshot and scan it from the WeChat album.",
            ),
            Toast.LENGTH_LONG,
        ).show()
        false
    }
}

private fun openTelegramGroup(context: Context) {
    val link = "https://t.me/timestop3"
    val opened = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    if (!opened) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
            ClipData.newPlainText("Time Stop Telegram", link),
        )
        Toast.makeText(context, localizedText(context,
            "没有可打开此链接的应用，内测群链接已复制：$link",
            "No app can open this link. Beta group link copied: $link"), Toast.LENGTH_LONG).show()
    }
}

private fun openQqGroup(context: Context) {
    val groupUri = Uri.parse(
        "mqqapi://card/show_pslcard" +
            "?src_type=internal&version=1&uin=$QQ_GROUP_NUMBER&card_type=group&source=qrcode",
    )
    val opened = QQ_PACKAGES.any { packageName ->
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, groupUri)
                    .setPackage(packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.isSuccess
    }
    if (opened) return

    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
        ClipData.newPlainText(
            localizedText(context, "时停 QQ 群", "Time Stop QQ group"),
            QQ_GROUP_NUMBER,
        ),
    )
    QQ_PACKAGES.firstNotNullOfOrNull { packageName ->
        context.packageManager.getLaunchIntentForPackage(packageName)
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { launchIntent ->
        runCatching { context.startActivity(launchIntent) }
    }
    Toast.makeText(
        context,
        localizedText(
            context,
            "无法直接打开群资料，群号已复制：$QQ_GROUP_NUMBER",
            "Could not open the group directly. Group number copied: $QQ_GROUP_NUMBER",
        ),
        Toast.LENGTH_LONG,
    ).show()
}

private const val QQ_GROUP_NUMBER = "1009712674"
private val QQ_PACKAGES = listOf("com.tencent.mobileqq", "com.tencent.tim")
private const val UI_PREFERENCES = "ui"
private const val USAGE_MILESTONE_NOTIFICATION_PERMISSION_REQUEST = 7601
private const val HIDE_RECENTS_CARD_KEY = "hide_recents_card"
private const val CHILD_LOCK_INCONSISTENT_SIGNATURE_KEY = "child_lock_inconsistent_signature"
private const val FEATURE_INTRO_DISABLED_KEY = "feature_intro_disabled"
private const val PROTECTION_DEGRADED_SIGNATURE_KEY = "protection_degraded_signature"
private const val NON_ROOT_REPAIR_SUPPRESSED_SIGNATURES_KEY =
    "non_root_repair_suppressed_signatures"
private const val NON_ROOT_REPAIR_LAST_SHOWN_SIGNATURE_KEY =
    "non_root_repair_last_shown_signature"
private const val NON_ROOT_REPAIR_LAST_SHOWN_AT_KEY =
    "non_root_repair_last_shown_at"
private const val BETA_INVITE_LAST_VERSION_KEY = "beta_invite_last_version"
private const val NON_ROOT_DISCLOSURE_ACCEPTED_KEY =
    "non_root_accessibility_disclosure_accepted"
private const val DONATION_PROMPT_LAST_VERSION_KEY = "donation_prompt_last_version"
private const val DONATION_PROMPT_LAST_SHOWN_AT_KEY = "donation_prompt_last_shown_at"
private const val DONATION_PROMPT_LAST_DRAW_AT_KEY = "donation_prompt_last_draw_at"
private const val SUPPORT_GITHUB_REPOSITORY_URL = "https://github.com/TACPR/com.liuml.apptimelimiter"
private const val AUTOMATIC_UPDATE_LAST_CHECK_AT_KEY = "automatic_update_last_check_at"
private const val AUTOMATIC_UPDATE_FAILURE_COUNT_KEY = "automatic_update_failure_count"
private const val AUTOMATIC_UPDATE_LAST_PROMPT_VERSION_KEY =
    "automatic_update_last_prompt_version"
private const val AUTOMATIC_UPDATE_LAST_PROMPT_AT_KEY = "automatic_update_last_prompt_at"

/**
 * [localizedText] is called from composition at hundreds of call sites, and building a
 * [RuleRepository] re-runs storage initialization. Cache the language mode briefly instead of
 * touching storage on every recomposition.
 */
private object LocalizedTextLanguageCache {
    fun mode(context: Context): AppLanguageMode = UiLanguage.mode(context)
}

private fun localizedText(context: Context, chinese: String, english: String): String {
    val mode = LocalizedTextLanguageCache.mode(context)
    return if (AppLocaleController.resolvedLanguage(context, mode) == SupportedLanguage.ENGLISH) {
        english
    } else {
        chinese
    }
}

private fun scopeSyncStatusText(
    context: Context,
    snapshot: ScopeSyncSnapshot,
): String = when {
    !snapshot.connected || snapshot.stale -> localizedText(
        context,
        "框架暂不可读，将保留规则并等待服务重连；不会误报为未加入作用域。",
        "The framework is temporarily unreadable. Rules are kept while waiting for reconnection; apps are not falsely marked out of scope.",
    )
    snapshot.syncing -> localizedText(
        context,
        "等待 LSPosed 确认作用域变更。",
        "Waiting for LSPosed to confirm the scope change.",
    )
    snapshot.requestState == ScopeRequestState.FAILED -> localizedText(
        context,
        "作用域申请失败：${snapshot.lastError ?: "部分应用未批准"}。可点“重新申请作用域”再试一次。",
        "Scope request failed: ${snapshot.lastError ?: "some apps were not approved"}. Tap \"Request scope again\" to retry.",
    )
    snapshot.requestState == ScopeRequestState.AWAITING_APPROVAL -> localizedText(
        context,
        "${snapshot.pendingPackages.size} 个应用已申请加入作用域，等待 LSPosed 批准：请在系统通知里点“允许”，再回到本页重新同步。",
        "${snapshot.pendingPackages.size} apps have been requested. Approve the LSPosed notification, then resync on this page.",
    )
    snapshot.requestState == ScopeRequestState.NOT_REQUESTED -> localizedText(
        context,
        "${snapshot.pendingPackages.size} 个应用还没申请加入作用域，点“重新申请作用域”即可发起申请。",
        "${snapshot.pendingPackages.size} apps have not been requested yet. Tap \"Request scope again\" to ask LSPosed.",
    )
    snapshot.revokedPackages.isNotEmpty() -> localizedText(
        context,
        "${snapshot.revokedPackages.size} 个应用的作用域已撤销，规则仍保留。可重新申请作用域。",
        "Scope was revoked for ${snapshot.revokedPackages.size} apps. Their rules are kept. You can request scope again.",
    )
    snapshot.failedPackages.isNotEmpty() -> localizedText(
        context,
        "${snapshot.failedPackages.size} 个应用同步失败，可点击重新同步。",
        "${snapshot.failedPackages.size} apps failed to sync. Tap resync to retry.",
    )
    snapshot.pendingPackages.isNotEmpty() -> localizedText(
        context,
        "${snapshot.pendingPackages.size} 个应用等待确认。拒绝后不会在同一规则集合中反复弹窗。",
        "${snapshot.pendingPackages.size} apps are awaiting confirmation. A rejection will not repeatedly prompt for the same rule set.",
    )
    snapshot.desiredPackages.isEmpty() -> localizedText(
        context,
        "当前没有需要同步的管控应用。",
        "There are currently no managed apps to synchronize.",
    )
    else -> localizedText(
        context,
        "作用域已同步。正在运行的目标应用需强停并重开后加载新状态。",
        "Scope is synchronized. Force-stop and reopen running target apps to load the new state.",
    )
}

private fun foregroundSourceLabel(
    context: Context,
    source: ForegroundSignalSource?,
): String = when (source) {
    ForegroundSignalSource.ACCESSIBILITY_WINDOW_STATE ->
        localizedText(context, "窗口状态事件", "window-state event")
    ForegroundSignalSource.ACCESSIBILITY_WINDOWS_CHANGED ->
        localizedText(context, "窗口列表事件", "windows-changed event")
    ForegroundSignalSource.ACCESSIBILITY_CONTENT_COMPAT ->
        localizedText(context, "增强兼容事件", "enhanced compatibility event")
    ForegroundSignalSource.USAGE_STATS_RECOVERY ->
        localizedText(context, "系统使用记录恢复", "UsageStats recovery")
    ForegroundSignalSource.USAGE_STATS_RECONCILE ->
        localizedText(context, "系统使用记录纠偏", "UsageStats reconciliation")
    null -> localizedText(context, "未知", "unknown")
}

@Composable
private fun DiagnosticLogDialog(
    repository: DiagnosticsRepository,
    onFeedback: () -> Unit,
    onClear: (() -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    com.liuml.apptimelimiter.diagnostics.DiagnosticTimelineDialog(
        repository = repository,
        english = localizedText(context, "zh", "en") == "en",
        onFeedback = onFeedback,
        onClear = onClear,
        onDismiss = onDismiss,
    )
}

private data class EditorWriteResult<T>(val persisted: Boolean, val value: T? = null, val followUpComplete: Boolean = true) {
    fun error(context: Context, actionRes: Int): String? = when {
        !persisted -> context.getString(R.string.editor_change_not_persisted, context.getString(actionRes))
        value == null || !followUpComplete ->
            context.getString(R.string.editor_change_not_synced, context.getString(actionRes))
        else -> null
    }
}

/** Storage, read-back, diagnostics and propagation all stay off the Compose thread. */
private suspend fun <T : Any> persistEditorChange(
    write: () -> Boolean,
    reload: () -> T,
    afterWrite: () -> Unit,
): EditorWriteResult<T> = withContext(Dispatchers.IO) {
    if (!runCatching(write).getOrDefault(false)) return@withContext EditorWriteResult<T>(persisted = false)
    val value = runCatching(reload).getOrNull()
    val propagated = runCatching(afterWrite).isSuccess
    EditorWriteResult(persisted = true, value = value, followUpComplete = propagated)
}

@Composable
private fun RuleSavingContent(saving: Boolean, content: @Composable () -> Unit) {
    val focusManager = LocalFocusManager.current
    LaunchedEffect(saving) { if (saving) focusManager.clearFocus(force = true) }
    Box {
        content()
        if (saving) {
            Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                .clickable { }, contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text("正在保存，请稍候…")
                }
            }
        }
    }
}

/** Full-screen second level editor used when a rule is opened from the app list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RuleSettingsPage(
    title: String,
    subtitle: String,
    saving: Boolean,
    canSave: Boolean,
    saveLabel: String,
    onBack: () -> Unit,
    onSave: () -> Unit,
    debugAction: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    BackHandler(enabled = !saving) { onBack() }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    TextButton(onClick = onBack, enabled = !saving) {
                        FunctionIcon("back", Modifier.size(20.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(
                        modifier = Modifier
                            .widthIn(max = 760.dp)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (debugAction != null) {
                            TextButton(onClick = debugAction, enabled = canSave && !saving) { Text("10 秒") }
                        }
                        OutlinedButton(onClick = onBack, enabled = !saving, modifier = Modifier.weight(1f)) { Text("取消") }
                        Button(onClick = onSave, enabled = canSave && !saving, modifier = Modifier.weight(2f)) { Text(saveLabel) }
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) { content() }
    }
}

/** Collapsible group of related rule settings; the expansion state survives rotation. */
@Composable
private fun RuleSectionCard(
    title: String,
    subtitle: String,
    storageKey: String,
    initiallyExpanded: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable(storageKey) { mutableStateOf(initiallyExpanded) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.size(8.dp))
                Text(
                    if (expanded) "收起" else "展开",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content,
                )
            }
        }
    }
}

/** 次级说明默认收在「更多信息」里，避免主界面堆满术语。 */
@Composable
private fun MoreInfoDisclosure(
    summary: String,
    storageKey: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable(storageKey) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("更多信息", fontWeight = FontWeight.Medium)
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.size(8.dp))
                Text(
                    if (expanded) "收起" else "展开",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
            }
        }
    }
}

private fun ruleNumberError(value: String, label: String, minimum: Long, maximum: Long): String? = when {
    value.isBlank() -> "请填写$label"
    value.any { it !in '0'..'9' } || value.toLongOrNull() == null -> "$label 必须是整数"
    value.toLong() !in minimum..maximum -> "$label 必须在 $minimum–$maximum 范围内"
    else -> null
}

private fun parseRuleNumber(value: String, minimum: Long, maximum: Long): Long? =
    value.takeIf { ruleNumberError(it, "数值", minimum, maximum) == null }?.toLongOrNull()

private data class WaitInputErrors(val base: String?, val step: String?, val maximum: String?) {
    val valid: Boolean get() = base == null && step == null && maximum == null
}

private fun waitInputErrors(enabled: Boolean, escalating: Boolean, base: String, step: String, maximum: String): WaitInputErrors {
    if (!enabled) return WaitInputErrors(null, null, null)
    val minimum = PreOpenDecisionGatePolicy.MIN_WAIT_SECONDS
    val upper = PreOpenDecisionGatePolicy.MAX_WAIT_SECONDS
    val baseError = ruleNumberError(base, "基础等待", minimum, upper)
    val maximumError = ruleNumberError(maximum, "最大等待", minimum, upper)
        ?: if (baseError == null && maximum.toLong() < base.toLong()) "最大等待不能低于基础等待（$base 秒）" else null
    return WaitInputErrors(baseError,
        if (escalating) ruleNumberError(step, "每次增加", minimum, upper) else null, maximumError)
}

@Composable
private fun WaitNumberField(value: String, onChange: (String) -> Unit, label: String, error: String?, hint: String = "范围 0–300 秒") {
    OutlinedTextField(value, onChange, label = { Text(label) }, suffix = { Text("秒") },
        isError = error != null, supportingText = { Text(error ?: hint) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun RuleFormSection(title: String) {
    HorizontalDivider()
    Text(title, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp))
}

private data class SavedRuleSummary(
    val rule: AppRule,
    val group: AppGroup?,
    val dailyUsedMillis: Long?,
    val dailyLaunchUsed: Int?,
    val ordinaryExtensionAllowed: Boolean,
    val extensionSeconds: Long,
    val focus: PomodoroState?,
    val evaluatedAt: ZonedDateTime,
    val groupUsageComplete: Boolean,
)

/**
 * Names every value the preview had to assume. An unlabelled guess reads as a measured fact, which is
 * exactly the confusion "the preview says I still have time but the app blocks me" comes from.
 */
private fun simulationAssumptionLine(context: Context, unknown: Set<SimulationField>): String {
    val labels = unknown.joinToString(context.getString(R.string.simulation_label_separator)) { field ->
        context.getString(
            when (field) {
                SimulationField.DAILY_USAGE -> R.string.simulation_unknown_daily_usage
                SimulationField.GROUP_DAILY_USAGE -> R.string.simulation_unknown_group_daily_usage
                SimulationField.SESSION_USAGE -> R.string.simulation_unknown_session_usage
                SimulationField.GROUP_SESSION_USAGE -> R.string.simulation_unknown_group_session_usage
                SimulationField.DAILY_LAUNCH_USAGE -> R.string.simulation_unknown_daily_launch_usage
                SimulationField.COOLDOWN -> R.string.simulation_unknown_cooldown
            },
        )
    }
    return context.getString(R.string.simulation_assumption_zero_usage, labels)
}

/** Saved configuration and a bounded preview; runtime decisions remain in the shared policies. */
@Composable
private fun EffectiveRuleSummary(
    packageName: String,
    clock: RulePreviewClock = rememberRulePreviewClock(packageName),
) {
    val context = LocalContext.current
    val english = currentSupportedLanguage() == SupportedLanguage.ENGLISH
    fun t(chinese: String, englishText: String): String = if (english) englishText else chinese
    fun duration(seconds: Long): String {
        val amount = if (seconds < 60L) seconds else seconds / 60L
        val unit = if (seconds < 60L) t("秒", "s") else t("分钟", "min")
        return "$amount $unit"
    }
    var summary by remember(packageName) { mutableStateOf<SavedRuleSummary?>(null) }
    var failed by remember(packageName) { mutableStateOf(false) }
    var refreshRevision by remember(packageName) { mutableIntStateOf(0) }
    var loadedRevision by remember(clock) { mutableStateOf<Pair<Int, Int>?>(null) }
    val requestedRevision = refreshRevision to clock.revision
    val resumed = clock.resumed
    LaunchedEffect(clock, resumed, requestedRevision) {
        if (!resumed) return@LaunchedEffect
        summary = null
        failed = false
        val result = withContext(Dispatchers.IO) { runCatching {
            val measurementDay = LocalDate.now()
            val repository = RuleRepository(context)
            val rule = repository.getRule(packageName)
            val group = repository.groupForPackage(packageName)
            val settings = repository.getGlobalSettings()
            val packages = setOf(packageName)
            val groupUsage = group?.takeIf { it.dailyEnabled }?.let {
                SharedGroupUsageReader.read(context, it.packageNames, measurementDay, settings.usageStatsEnabled)
            }
            val used = if (group != null) groupUsage?.lowerBoundMillis?.takeIf {
                groupUsage.remainingMillis(group.dailyLimitSeconds * 1000L) != null
            } else runCatching {
                val usage = UsageStatsRepository(context)
                val system = DeviceUsageStatsRepository(context).todayUsageSummaries(packages.toList())
                check(packages.all(system::containsKey)) { "usage_snapshot_unavailable" }
                GroupUsagePolicy.authoritativeTotalMillis(packages,
                    system.mapValues { it.value.durationMillis },
                    packages.associateWith { usage.controlUsageForDay(it, measurementDay).durationMillis })
            }.getOrNull()
            // A-34：-1 表示这条记录读不出来（未知），不能当成"今天启动 0 次"参与估算或显示。
            val launches = runCatching { ManagerControlDatabase.get(context).dailyLaunchCount(packageName, LocalDate.now()) }
                .getOrNull()
                ?.takeIf { !DailyLaunchCountReadPolicy.isUnknown(it) }
            val focus = runCatching { PomodoroRuntimeRepository(context).state() }.getOrNull()
            val sameDay = LocalDate.now() == measurementDay
            SavedRuleSummary(rule, group, used.takeIf { sameDay }, launches.takeIf { sameDay }, repository.ordinaryExtensionAllowed(packageName),
                settings.extensionSeconds, focus, ZonedDateTime.now(), groupUsage?.complete == true)
        } }
        summary = result.getOrNull()
        failed = result.isFailure
        loadedRevision = requestedRevision
    }
    val savedPreview = remember(summary) {
        summary?.let { saved ->
            val rule = saved.rule
            val group = saved.group
            val daily = group?.dailyEnabled ?: rule.dailyEnabled
            val launchLimit = group == null && rule.dailyLaunchLimitEnabled
            if (!RuleActivationPolicy.hasEffectiveRule(rule, group) ||
                (daily && saved.dailyUsedMillis == null) || (launchLimit && saved.dailyLaunchUsed == null)
            ) return@let null
            // The factory owns "known vs assumed"; this screen must never invent a zero.
            val build = RuleSimulationInputFactory.build(
                rule = if (group == null) rule else AppRule(packageName),
                group = group,
                usage = SimulationInputs(
                    dailyUsedMillis = saved.dailyUsedMillis,
                    groupDailyUsedMillis = saved.dailyUsedMillis,
                    dailyLaunchUsed = saved.dailyLaunchUsed,
                ),
                now = saved.evaluatedAt,
            )
            build to RuleSimulationPolicy.evaluate(build.input)
        }
    }
    val nextScheduleBoundary = savedPreview?.second?.nextScheduleTransition?.toInstant()?.toEpochMilli()
    RulePreviewBoundaryEffect(clock, nextScheduleBoundary.takeIf { loadedRevision == requestedRevision }, requestedRevision) {
        refreshRevision++
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.rule_current_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(enabled = summary != null || failed, onClick = { refreshRevision++ }) {
                    Text(stringResource(R.string.action_refresh))
                }
            }
            val saved = summary
            if (saved == null) {
                MaterialText(
                    if (failed) t("读取失败，草稿未丢。", "Could not load the saved rule. Your draft is still here.")
                    else t("正在读取…", "Loading…"),
                )
            } else {
                val rule = saved.rule
                val group = saved.group
                val active = RuleActivationPolicy.hasEffectiveRule(rule, group)
                val source = if (group == null) t("个人规则", "Personal rule") else t(
                    "分组「${group.name}」· 个人规则暂停",
                    "Group “${group.name}” · Personal rule paused",
                )
                val checkedAt = saved.evaluatedAt.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                MaterialText(
                    "$source · $checkedAt",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (group != null) {
                    MaterialText(
                        t("分组停用后个人规则不恢复。", "Disabling the group keeps the personal rule paused."),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (!active) {
                    MaterialText(
                        if (group != null) t("分组未启用，个人规则暂停。", "The group is disabled. The personal rule is paused.")
                        else t("未启用管控。", "No active rule."),
                    )
                } else {
                    val daily = group?.dailyEnabled ?: rule.dailyEnabled
                    val perLaunch = group?.perLaunchEnabled ?: rule.perLaunchEnabled
                    val schedule = group?.scheduleEnabled ?: rule.scheduleEnabled
                    val cooldown = group?.cooldownEnabled ?: rule.cooldownEnabled
                    val plan = group?.sessionPlanningEnabled ?: rule.sessionPlanningEnabled
                    val wait = group?.preOpenWaitEnabled ?: rule.preOpenWaitEnabled
                    if (daily) {
                        val seconds = group?.dailyLimitSeconds ?: rule.effectiveDailyLimitSeconds
                        val fixed = rule.dailyLimitSeconds
                        val note = when {
                            group != null -> ""
                            rule.dailyReductionPlan == null -> ""
                            seconds != fixed -> t("（递减；固定 ${duration(fixed)}）", " (reducing; fixed limit ${duration(fixed)})")
                            else -> t("（递减）", " (reducing)")
                        }
                        val allowance = duration(seconds)
                        MaterialText(t("今日 $allowance", "Today $allowance") + note +
                            when {
                                group != null && !saved.groupUsageComplete && saved.dailyUsedMillis != null ->
                                    t(" · 分组今日共享时长已用完", " · Today's shared group allowance is used up")
                                group != null && saved.dailyUsedMillis == null ->
                                    t(" · 分组今日用量待确认", " · Today's group usage is unconfirmed")
                                else -> saved.dailyUsedMillis?.let {
                                    val used = formatSpokenDuration(context, it)
                                    t(" · 已用 $used", " · $used used")
                                }.orEmpty()
                            })
                    }
                    val launchLimit = group == null && rule.dailyLaunchLimitEnabled
                    val details = buildList {
                        if (perLaunch) {
                            val limit = duration(group?.perLaunchLimitSeconds ?: rule.perLaunchLimitSeconds)
                            add(t("每轮 $limit", "Per session $limit"))
                        }
                        if (schedule) add(
                            if ((group?.scheduleMode ?: rule.scheduleMode) == ScheduleMode.ALLOW_ONLY)
                                t("仅限设定时段", "Allowed only during scheduled times")
                            else t("设定时段禁用", "Blocked during scheduled times"),
                        )
                        if (cooldown) {
                            val rest = duration(group?.cooldownSeconds ?: rule.cooldownSeconds)
                            add(t("休息 $rest", "Cool-down $rest"))
                        }
                        if (plan) add(
                            if (group?.preOpenSkipAllowed ?: rule.preOpenSkipAllowed)
                                t("打开前可跳过", "Plan optional before opening")
                            else t("打开前需定计划", "Plan required before opening"),
                        )
                        if (wait) {
                            val waitSeconds = group?.preOpenWaitSeconds ?: rule.preOpenWaitSeconds
                            val escalation = if (group?.preOpenWaitEscalationEnabled ?: rule.preOpenWaitEscalationEnabled) {
                                val step = group?.preOpenWaitStepSeconds ?: rule.preOpenWaitStepSeconds
                                val max = group?.preOpenWaitMaxSeconds ?: rule.preOpenWaitMaxSeconds
                                t("（每次 +$step，上限 $max）", " (+$step s each time, max $max s)")
                            } else ""
                            add(t("打开前等 $waitSeconds 秒", "Wait $waitSeconds s before opening") + escalation)
                        }
                        if (launchLimit) {
                            val launches = saved.dailyLaunchUsed?.toString() ?: t("未读取", "unknown")
                            val max = rule.dailyLaunchLimit
                            add(t("今日启动 $launches/$max", "Launches today $launches/$max"))
                        }
                        add(if (saved.ordinaryExtensionAllowed) {
                            val extension = duration(saved.extensionSeconds)
                            t("可延时 $extension", "Extension allowed: $extension")
                        } else t("延时关闭", "Extensions off"))
                    }
                    MaterialText(details.joinToString(" · "))
                    if (savedPreview != null) {
                        val (build, preview) = savedPreview
                        MaterialText(when (preview.reason) {
                            RuleSimulationReason.ALLOWED -> t("预估：仍有余量（非实时）", "Estimate: time remains (not live)")
                            RuleSimulationReason.SCHEDULE -> t("预估：不在允许时段", "Estimate: blocked at this time")
                            RuleSimulationReason.DAILY_QUOTA -> t("预估：今日额度已用完", "Estimate: today's allowance is used up")
                            RuleSimulationReason.DAILY_LAUNCH_QUOTA -> t("预估：今日启动已用完", "Estimate: no launches remain today")
                            RuleSimulationReason.SESSION_QUOTA -> t("预估：本轮已满", "Estimate: session limit reached")
                            RuleSimulationReason.COOLDOWN -> t("预估：休息中", "Estimate: cooling down")
                            RuleSimulationReason.PLAN -> t("预估：计划已结束", "Estimate: planned time has ended")
                        }, color = MaterialTheme.colorScheme.primary)
                        if (build.mayOverestimateAvailability) {
                            MaterialText(
                                simulationAssumptionLine(context, build.unknown),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    } else MaterialText(t("用量未读取，无法预估。", "Usage is unavailable, so no estimate can be shown."))
                }
                val focus = saved.focus
                when {
                    focus == null -> MaterialText(
                        t("专注状态未读取。", "Focus status is unavailable."),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    PomodoroPolicy.blocksApps(focus, packageName, active) ->
                        MaterialText(t("专注拦截中；结束后恢复上述规则。", "Blocked during focus. These rules resume when focus ends."))
                    else -> Unit
                }
                MaterialText(
                    t("显示已保存规则；实时状态以应用内为准。", "Shows the saved rule. Open the app to see the current status."),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun GroupMemberDetailsDialog(app: InstalledApp, group: AppGroup, onDismiss: () -> Unit, onEditGroup: () -> Unit) {
    val english = currentSupportedLanguage() == SupportedLanguage.ENGLISH
    XingzhouInfoSheet(title = app.label, onDismiss = onDismiss, actions = {
        Button(onClick = onEditGroup) {
            MaterialText(if (english) "Edit group rules" else "编辑分组规则")
        }
        TextButton(onClick = onDismiss) { Text("关闭") }
    }) {
        Text(app.packageName, style = MaterialTheme.typography.bodySmall)
        EffectiveRuleSummary(app.packageName)
        MaterialText(
            if (english) {
                "This app belongs to “${group.name}”. Changes to group rules apply to all members. " +
                    "When removed from the group, the app returns to its previous personal rule settings. " +
                    "The daily limit's on/off setting and any manual pause of the reduction plan are kept."
            } else {
                "此应用属于「${group.name}」。修改分组规则会影响组内成员；移出后按个人规则原有启用状态恢复，递减的每日开关和手动暂停仍保留。"
            },
        )
    }
}

@Composable
internal fun RuleDialog(
    app: InstalledApp,
    initialRule: AppRule,
    onDismiss: () -> Unit,
    onSave: (AppRule) -> Unit,
    onDraftChange: (AppRule) -> Unit = {},
    saving: Boolean = false,
    saveError: String? = null,
    asPage: Boolean = false,
) {
    var dailyEnabled by rememberSaveable(app.packageName) { mutableStateOf(initialRule.dailyEnabled) }
    var dailyMinutes by rememberSaveable(app.packageName) {
        mutableStateOf((initialRule.dailyLimitSeconds / 60L).coerceAtLeast(1L).toString())
    }
    var reductionDraftValue by rememberSaveable(app.packageName) {
        mutableStateOf(com.liuml.apptimelimiter.core.DailyReductionPolicy.encode(initialRule.dailyReductionPlan))
    }
    var reductionPlanEnabled by rememberSaveable(app.packageName) {
        mutableStateOf(initialRule.dailyReductionPlan != null)
    }
    val reductionDraft = remember(reductionDraftValue) { com.liuml.apptimelimiter.core.DailyReductionPolicy.decode(reductionDraftValue) }
    var reductionValid by rememberSaveable(app.packageName) { mutableStateOf(true) }
    var allowOrdinaryExtension by rememberSaveable(app.packageName) { mutableStateOf(initialRule.allowOrdinaryExtension) }
    var todayUsedMillis by remember(app.packageName) { mutableStateOf<Long?>(null) }
    var dailyLaunchUsed by remember(app.packageName) { mutableStateOf<Int?>(null) }
    var ordinaryExtensionSeconds by remember(app.packageName) { mutableStateOf<Long?>(null) }
    var pendingImpact by remember(app.packageName) { mutableStateOf<AppRule?>(null) }
    var pendingImpactDay by remember(app.packageName) { mutableStateOf<LocalDate?>(null) }
    var localSaveError by remember(app.packageName) { mutableStateOf<String?>(null) }
    val reductionToday = com.liuml.apptimelimiter.ui.rememberReductionEditorDate()
    val context = LocalContext.current
    val previewClock = rememberRulePreviewClock(app.packageName)
    val previewZone = remember(previewClock, previewClock.revision) { java.time.ZoneId.systemDefault() }
    val usageScope = reductionToday to previewZone
    var measuredScope by remember(app.packageName) { mutableStateOf<Pair<LocalDate, java.time.ZoneId>?>(null) }
    val englishReduction = UiLanguage.isEnglish(context)
    LaunchedEffect(app.packageName, usageScope) {
        measuredScope = null
        todayUsedMillis = null
        dailyLaunchUsed = null
        ordinaryExtensionSeconds = withContext(Dispatchers.IO) { runCatching {
            RuleRepository(context).getGlobalSettings().let { if (it.extensionEnabled) it.extensionSeconds else 0L }
        }.getOrNull() }
        todayUsedMillis = withContext(Dispatchers.IO) { runCatching {
            val local = UsageStatsRepository(context).controlUsageForDay(app.packageName, reductionToday).durationMillis
            val system = com.liuml.apptimelimiter.statistics.DeviceUsageStatsRepository(context)
                .todayUsageSummaries(listOf(app.packageName))[app.packageName]?.durationMillis
                ?: error("usage_snapshot_unavailable")
            maxOf(local, system).takeIf { LocalDate.now() == reductionToday && java.time.ZoneId.systemDefault() == previewZone }
        }.getOrNull() }
        dailyLaunchUsed = withContext(Dispatchers.IO) { runCatching {
            ManagerControlDatabase.get(context).dailyLaunchCount(app.packageName, reductionToday)
                .takeIf { LocalDate.now() == reductionToday && !DailyLaunchCountReadPolicy.isUnknown(it) }
        }.getOrNull() }
        measuredScope = usageScope
    }
    var perLaunchEnabled by rememberSaveable(app.packageName) { mutableStateOf(initialRule.perLaunchEnabled) }
    var perLaunchMinutes by rememberSaveable(app.packageName) {
        mutableStateOf((initialRule.perLaunchLimitSeconds / 60L).coerceAtLeast(1L).toString())
    }
    var scheduleEnabled by rememberSaveable(app.packageName) { mutableStateOf(initialRule.scheduleEnabled) }
    var scheduleMode by rememberSaveable(app.packageName) { mutableStateOf(initialRule.scheduleMode) }
    var scheduleWindows by rememberSaveable(app.packageName, stateSaver = scheduleWindowListSaver) { mutableStateOf(initialRule.scheduleWindows) }
    var cooldownEnabled by rememberSaveable(app.packageName) { mutableStateOf(initialRule.cooldownEnabled) }
    var sessionPlanningEnabled by rememberSaveable(app.packageName) {
        mutableStateOf(initialRule.sessionPlanningEnabled)
    }
    var preOpenWaitEnabled by rememberSaveable(app.packageName) { mutableStateOf(initialRule.preOpenWaitEnabled) }
    var preOpenWaitSeconds by rememberSaveable(app.packageName) {
        mutableStateOf(initialRule.preOpenWaitSeconds.toString())
    }
    var preOpenWaitEscalationEnabled by rememberSaveable(app.packageName) {
        mutableStateOf(initialRule.preOpenWaitEscalationEnabled)
    }
    var preOpenWaitStepSeconds by rememberSaveable(app.packageName) {
        mutableStateOf(initialRule.preOpenWaitStepSeconds.toString())
    }
    var preOpenWaitMaxSeconds by rememberSaveable(app.packageName) {
        mutableStateOf(initialRule.preOpenWaitMaxSeconds.toString())
    }
    var preOpenSkipAllowed by rememberSaveable(app.packageName) { mutableStateOf(initialRule.preOpenSkipAllowed) }
    var dailyLaunchLimitEnabled by rememberSaveable(app.packageName) { mutableStateOf(initialRule.dailyLaunchLimitEnabled) }
    var dailyLaunchLimit by rememberSaveable(app.packageName) { mutableStateOf(initialRule.dailyLaunchLimit.toString()) }
    var cooldownMinutes by rememberSaveable(app.packageName) {
        mutableStateOf((initialRule.cooldownSeconds / 60L).coerceAtLeast(1L).toString())
    }
    val parsedDailyMinutes = parseRuleNumber(dailyMinutes, 1, 1440)
    val parsedPerLaunchMinutes = parseRuleNumber(perLaunchMinutes, 1, 1440)
    val parsedCooldownMinutes = parseRuleNumber(cooldownMinutes, 1, 1440)
    val scheduleValid = !scheduleEnabled ||
        (scheduleWindows.isNotEmpty() && scheduleWindows.all(ScheduleWindow::isValid))
    val cooldownAvailable = CooldownPolicy.canEnable(dailyEnabled, perLaunchEnabled)
    val parsedPreOpenWaitSeconds = parseRuleNumber(preOpenWaitSeconds, 0, 300)
    val parsedPreOpenStepSeconds = parseRuleNumber(preOpenWaitStepSeconds, 0, 300)
    val parsedPreOpenMaxSeconds = parseRuleNumber(preOpenWaitMaxSeconds, 0, 300)
    val parsedDailyLaunchLimit = parseRuleNumber(dailyLaunchLimit, 1, 50)?.toInt()
    val waitErrors = waitInputErrors(preOpenWaitEnabled, preOpenWaitEscalationEnabled,
        preOpenWaitSeconds, preOpenWaitStepSeconds, preOpenWaitMaxSeconds)
    val canSave = (dailyEnabled || perLaunchEnabled || scheduleEnabled || sessionPlanningEnabled || preOpenWaitEnabled || dailyLaunchLimitEnabled || initialRule.hasPersonalConfiguration()) &&
        reductionValid &&
        (!dailyEnabled || parsedDailyMinutes != null) &&
        (!perLaunchEnabled || parsedPerLaunchMinutes != null) &&
        (!cooldownEnabled || parsedCooldownMinutes != null) &&
        waitErrors.valid &&
        (!dailyLaunchLimitEnabled || parsedDailyLaunchLimit != null) &&
        scheduleValid
    fun validateSaveDate(candidate: AppRule, confirmedDay: LocalDate = reductionToday): Boolean {
        val currentDay = LocalDate.now()
        val plan = candidate.dailyReductionPlan
        val invalidNewPlan = plan?.takeIf { it.id != initialRule.dailyReductionPlan?.id }?.let {
            it.checkpointDay != currentDay.toEpochDay() || it.startDay < currentDay.toEpochDay()
        } == true
        val expired = confirmedDay != currentDay || reductionToday != currentDay ||
            invalidNewPlan
        if (expired) {
            localSaveError = "设备日期已变化，递减草稿或当天影响需重新核对；当前输入已保留。"
            pendingImpact = null
            return false
        }
        return true
    }
    fun submitRule(candidate: AppRule, confirmedDay: LocalDate = reductionToday) {
        if (saving || !validateSaveDate(candidate, confirmedDay) || !canSave) return
        localSaveError = null
        pendingImpact = null
        onSave(candidate)
    }
    fun requestReductionSave(candidate: AppRule) {
        if (saving || !validateSaveDate(candidate) || !canSave) return
        localSaveError = null
        val raises = candidate.dailyEnabled && candidate.effectiveDailyLimitSeconds > initialRule.effectiveDailyLimitSeconds
        val reached = candidate.dailyEnabled && todayUsedMillis?.let { it >= candidate.effectiveDailyLimitSeconds * 1000 } == true
        val adjusted = initialRule.dailyReductionPlan != null &&
            candidate.dailyReductionPlan?.id != initialRule.dailyReductionPlan.id
        if (raises || reached || adjusted || (candidate.dailyEnabled && todayUsedMillis == null)) {
            pendingImpactDay = LocalDate.now()
            pendingImpact = candidate
        } else submitRule(candidate)
    }
    fun currentRuleDraft(): AppRule = initialRule.copy(
        enabled = com.liuml.apptimelimiter.core.RuleActivationPolicy.shouldEnablePersonalRule(
            dailyEnabled = dailyEnabled,
            perLaunchEnabled = perLaunchEnabled,
            scheduleEnabled = scheduleEnabled,
            sessionPlanningEnabled = sessionPlanningEnabled,
            preOpenWaitEnabled = preOpenWaitEnabled,
            dailyLaunchLimitEnabled = dailyLaunchLimitEnabled,
        ),
        sessionPlanningEnabled = sessionPlanningEnabled,
        preOpenWaitEnabled = preOpenWaitEnabled,
        preOpenWaitSeconds = parsedPreOpenWaitSeconds ?: initialRule.preOpenWaitSeconds,
        preOpenWaitEscalationEnabled = preOpenWaitEscalationEnabled,
        preOpenWaitStepSeconds = parsedPreOpenStepSeconds ?: initialRule.preOpenWaitStepSeconds,
        preOpenWaitMaxSeconds = parsedPreOpenMaxSeconds ?: initialRule.preOpenWaitMaxSeconds,
        preOpenSkipAllowed = preOpenSkipAllowed,
        dailyLaunchLimitEnabled = dailyLaunchLimitEnabled,
        dailyLaunchLimit = parsedDailyLaunchLimit ?: initialRule.dailyLaunchLimit,
        dailyEnabled = dailyEnabled,
        dailyLimitSeconds = (parsedDailyMinutes ?: initialRule.dailyLimitSeconds / 60L) * 60L,
        dailyReductionPlan = reductionDraft,
        allowOrdinaryExtension = allowOrdinaryExtension,
        perLaunchEnabled = perLaunchEnabled,
        perLaunchLimitSeconds = (parsedPerLaunchMinutes ?: initialRule.perLaunchLimitSeconds / 60L) * 60L,
        scheduleEnabled = scheduleEnabled,
        scheduleMode = scheduleMode,
        scheduleWindows = scheduleWindows,
        cooldownEnabled = cooldownEnabled && cooldownAvailable,
        cooldownSeconds = (parsedCooldownMinutes ?: initialRule.cooldownSeconds / 60L) * 60L,
    )
    val draftCallback by rememberUpdatedState(onDraftChange)
    LaunchedEffect(
        dailyEnabled, parsedDailyMinutes, reductionDraft, allowOrdinaryExtension,
        perLaunchEnabled, parsedPerLaunchMinutes, scheduleEnabled, scheduleMode,
        scheduleWindows, cooldownEnabled, parsedCooldownMinutes, sessionPlanningEnabled,
        preOpenWaitEnabled, parsedPreOpenWaitSeconds, preOpenWaitEscalationEnabled,
        parsedPreOpenStepSeconds, parsedPreOpenMaxSeconds, preOpenSkipAllowed,
        dailyLaunchLimitEnabled, parsedDailyLaunchLimit, canSave,
    ) {
        if (canSave) draftCallback(currentRuleDraft())
    }
    val healthColors = LocalTimeStopExtendedColors.current
    var previewBoundaryRevision by remember(previewClock) { mutableIntStateOf(0) }
    val draftUsage = todayUsedMillis.takeIf { measuredScope == usageScope }
    val draftLaunches = dailyLaunchUsed.takeIf { measuredScope == usageScope }
    val rulePreviewBuild = remember(
        previewClock, previewClock.revision, previewBoundaryRevision, usageScope, initialRule,
        dailyEnabled, parsedDailyMinutes, perLaunchEnabled, parsedPerLaunchMinutes,
        reductionDraft,
        scheduleEnabled, scheduleMode, scheduleWindows, cooldownEnabled, parsedCooldownMinutes,
        dailyLaunchLimitEnabled, parsedDailyLaunchLimit, draftLaunches, draftUsage,
    ) {
        RuleSimulationInputFactory.build(
            rule = initialRule.copy(
                dailyEnabled = dailyEnabled,
                dailyLimitSeconds = (parsedDailyMinutes ?: 1L) * 60L,
                dailyReductionPlan = reductionDraft,
                perLaunchEnabled = perLaunchEnabled,
                perLaunchLimitSeconds = (parsedPerLaunchMinutes ?: 1L) * 60L,
                scheduleEnabled = scheduleEnabled && scheduleValid,
                scheduleMode = scheduleMode,
                scheduleWindows = scheduleWindows,
                cooldownEnabled = cooldownEnabled && cooldownAvailable,
                cooldownSeconds = (parsedCooldownMinutes ?: 1L) * 60L,
                dailyLaunchLimitEnabled = dailyLaunchLimitEnabled,
                dailyLaunchLimit = parsedDailyLaunchLimit ?: initialRule.dailyLaunchLimit,
            ),
            group = null,
            usage = SimulationInputs(
                dailyUsedMillis = draftUsage,
                dailyLaunchUsed = draftLaunches,
            ),
            now = ZonedDateTime.now(),
        )
    }
    val rulePreview = remember(rulePreviewBuild) { RuleSimulationPolicy.evaluate(rulePreviewBuild.input) }
    RulePreviewBoundaryEffect(
        previewClock,
        rulePreview.nextScheduleTransition?.toInstant()?.toEpochMilli(),
        previewBoundaryRevision,
    ) { previewBoundaryRevision++ }

    fun submitDebugRule() {
        requestReductionSave(
            currentRuleDraft().copy(
                enabled = true,
                dailyEnabled = false,
                perLaunchEnabled = true,
                perLaunchLimitSeconds = 10L,
                scheduleEnabled = false,
                cooldownEnabled = false,
            ),
        )
    }
    val sectionContent: @Composable ColumnScope.() -> Unit = {
        if (!asPage) Text(app.packageName, style = MaterialTheme.typography.bodySmall)
        (saveError ?: localSaveError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        RuleSectionCard(
            title = "概览",
            subtitle = "当前规则与保存前预估",
            storageKey = "${app.packageName}:overview",
            initiallyExpanded = true,
        ) {
            EffectiveRuleSummary(app.packageName, previewClock)
            if (app.isSystemApp) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = healthColors.warningContainer,
                    contentColor = healthColors.onWarningContainer,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        "系统应用：到限仅关闭界面，不结束进程。",
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = healthColors.onWarningContainer,
                    )
                }
            }
            val previewText = when (rulePreview.reason) {
                RuleSimulationReason.ALLOWED -> "今日仍有余量"
                RuleSimulationReason.SCHEDULE -> "不在允许时段"
                RuleSimulationReason.COOLDOWN -> "休息中"
                RuleSimulationReason.DAILY_QUOTA -> "今日额度已用完"
                RuleSimulationReason.SESSION_QUOTA -> "本轮已满"
                RuleSimulationReason.DAILY_LAUNCH_QUOTA -> "今日启动已用完"
                RuleSimulationReason.PLAN -> "计划已结束"
            }
            val previewHeadline = when {
                !canSave -> "表单有误"
                rulePreviewBuild.unknown.isNotEmpty() -> "用量未读取"
                rulePreview.allowed -> "当前不限"
                else -> "当前受限"
            }
            MoreInfoDisclosure(
                summary = previewHeadline,
                storageKey = "${app.packageName}:more",
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = if (rulePreview.allowed) healthColors.successContainer else healthColors.warningContainer,
                    contentColor = if (rulePreview.allowed) healthColors.onSuccessContainer else healthColors.onWarningContainer,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("保存后", fontWeight = FontWeight.Medium)
                        Text(
                            if (!canSave) "表单有误，无法预估。"
                            else if (rulePreviewBuild.mayOverestimateAvailability) "用量或启动次数未读取，无法预估。"
                            else previewText,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (canSave && rulePreviewBuild.mayOverestimateAvailability) {
                            Text(
                                simulationAssumptionLine(context, rulePreviewBuild.unknown),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            "仅按已填内容估算；不含专注、休息与临时延时。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Text(
                    "保存后生效。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        RuleSectionCard(
            title = "时间限制",
            subtitle = "每日与每轮额度",
            storageKey = "${app.packageName}:limits",
            initiallyExpanded = true,
        ) {
            // 固定额度与递减计划互斥：合并成一个入口，避免“每日总时长”在计划开启时被静默忽略。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("每日额度", fontWeight = FontWeight.Medium)
                    Text(
                        when {
                            !dailyEnabled -> "已关闭，递减暂停"
                            reductionPlanEnabled -> "递减计划生效"
                            else -> "固定每日额度"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = dailyEnabled,
                    onCheckedChange = { dailyEnabled = it; if (!it && !perLaunchEnabled) cooldownEnabled = false },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !reductionPlanEnabled,
                    // Switching the source never rewrites the fixed allowance: the plan's daily
                    // value is a computed result, and copying it here made 85 and 120 alternate.
                    onClick = { reductionPlanEnabled = false },
                    label = { Text("固定时长") },
                )
                FilterChip(
                    selected = reductionPlanEnabled,
                    onClick = { reductionPlanEnabled = true },
                    label = { Text("递减计划") },
                )
            }
            TextField(
                value = dailyMinutes,
                onValueChange = { dailyMinutes = it },
                label = { Text("每日总时长（分钟）") },
                supportingText = {
                    Text(
                        if (reductionPlanEnabled) {
                            val planMinutes = reductionDraft?.let {
                                runCatching {
                                    com.liuml.apptimelimiter.core.DailyReductionPolicy
                                        .view(it, reductionToday).limitSeconds / 60
                                }.getOrNull()
                            }
                            "今日按 ${planMinutes ?: "—"} 分钟计算；关闭递减后按此处计算"
                        } else {
                            ruleNumberError(dailyMinutes, "每日总时长", 1, 1440) ?: "范围 1–1440 分钟"
                        },
                    )
                },
                isError = dailyEnabled && !reductionPlanEnabled && parsedDailyMinutes == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                enabled = dailyEnabled && !reductionPlanEnabled,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            com.liuml.apptimelimiter.ui.DailyReductionEditor(
                initialRule, dailyEnabled,
                { dailyEnabled = it; if (!it && !perLaunchEnabled) cooldownEnabled = false },
                dailyMinutes, { dailyMinutes = it }, todayUsedMillis,
                { plan, valid ->
                    reductionDraftValue = com.liuml.apptimelimiter.core.DailyReductionPolicy.encode(plan)
                    reductionValid = valid
                },
                planEnabled = reductionPlanEnabled,
                today = reductionToday,
            )
            HorizontalDivider()
            ThresholdEditor(
                title = "每轮使用上限",
                description = "切换应用可能延续本轮；休息后开始新一轮",
                enabled = perLaunchEnabled,
                minutes = perLaunchMinutes,
                parsedMinutes = parsedPerLaunchMinutes,
                onEnabledChange = {
                    perLaunchEnabled = it
                    if (!it && !dailyEnabled) cooldownEnabled = false
                },
                onMinutesChange = { perLaunchMinutes = it },
            )
            Text(
                "两项可同时启用，先触发者生效。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        RuleSectionCard(
            title = "可用时段",
            subtitle = if (scheduleEnabled) "已启用 · 仅限设定时段" else "未启用 · 不限时段",
            storageKey = "${app.packageName}:schedule",
            initiallyExpanded = scheduleEnabled,
        ) {
            ScheduleEditor(
                enabled = scheduleEnabled,
                mode = scheduleMode,
                windows = scheduleWindows,
                onEnabledChange = { scheduleEnabled = it },
                onModeChange = { scheduleMode = it },
                onWindowsChange = { scheduleWindows = it },
            )
        }
        RuleSectionCard(
            title = "打开前流程",
            subtitle = "本次时长、等待与每日次数",
            storageKey = "${app.packageName}:preopen",
            initiallyExpanded = sessionPlanningEnabled || preOpenWaitEnabled || dailyLaunchLimitEnabled,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("打开前设置本次时长", fontWeight = FontWeight.Medium)
                    Text(
                        "打开应用前选择这次用多久。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = sessionPlanningEnabled,
                    onCheckedChange = { sessionPlanningEnabled = it },
                )
            }
            if (sessionPlanningEnabled) {
                Text(
                    if (app.isSystemApp) {
                        "计划到期仅关闭界面，不结束进程。"
                    } else if (preOpenSkipAllowed) {
                        "仅计前台时间；可跳过，退出前可改。"
                    } else {
                        "仅计前台时间；需先定计划，退出前可改。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("打开前等待", fontWeight = FontWeight.Medium)
                    Text("等待结束后需确认打开", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = preOpenWaitEnabled, onCheckedChange = { preOpenWaitEnabled = it })
            }
            if (preOpenWaitEnabled) {
                WaitNumberField(preOpenWaitSeconds, { preOpenWaitSeconds = it }, "基础等待秒数", waitErrors.base)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("逐次增加等待", modifier = Modifier.weight(1f))
                    Switch(checked = preOpenWaitEscalationEnabled, onCheckedChange = { preOpenWaitEscalationEnabled = it })
                }
                if (preOpenWaitEscalationEnabled) {
                    WaitNumberField(preOpenWaitStepSeconds, { preOpenWaitStepSeconds = it }, "每次增加", waitErrors.step)
                }
                WaitNumberField(preOpenWaitMaxSeconds, { preOpenWaitMaxSeconds = it }, "最大等待", waitErrors.maximum,
                    "范围 0–300 秒，且不低于基础等待；开启逐次增加时使用")
            }
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("允许本次不计划", fontWeight = FontWeight.Medium)
                    Text("跳过仍受每日、单轮与时段限制", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = preOpenSkipAllowed, onCheckedChange = { preOpenSkipAllowed = it })
            }
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("单日启动次数限制", fontWeight = FontWeight.Medium)
                    Text("只算这个应用；应用归到分组时这条不生效。", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = dailyLaunchLimitEnabled, onCheckedChange = { dailyLaunchLimitEnabled = it })
            }
            if (dailyLaunchLimitEnabled) {
                OutlinedTextField(
                    value = dailyLaunchLimit,
                    onValueChange = { dailyLaunchLimit = it },
                    label = { Text("每日允许打开次数") },
                    suffix = { Text("次") },
                    singleLine = true,
                    isError = parsedDailyLaunchLimit == null,
                    supportingText = { Text(ruleNumberError(dailyLaunchLimit, "每日允许打开次数", 1, 50) ?: "1–50 次；每天按本地日期重置") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        }
        RuleSectionCard(
            title = "高级",
            subtitle = "休息、延时与兼容",
            storageKey = "${app.packageName}:advanced",
            initiallyExpanded = cooldownEnabled,
        ) {
            ThresholdEditor(
                title = "到限后冷却",
                description = "到限后需休息，离开或息屏也计时；不影响每日额度与时段限制。",
                enabled = cooldownEnabled,
                toggleAvailable = cooldownAvailable,
                minutes = cooldownMinutes,
                parsedMinutes = parsedCooldownMinutes,
                onEnabledChange = {
                    if (cooldownAvailable) cooldownEnabled = it
                },
                onMinutesChange = { cooldownMinutes = it },
            )
            if (!cooldownAvailable) {
                Text(
                    "需先启用每日或每轮限制。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (cooldownEnabled) {
                Text(
                    "休息期间重复打开不延长。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            HorizontalDivider()
            com.liuml.apptimelimiter.ui.ReductionToggle(
                if (englishReduction) "Allow extensions for this app" else "此应用允许延时",
                allowOrdinaryExtension, { allowOrdinaryExtension = it })
            Text(if (englishReduction) "Requires the global extension switch. PIN temporary unlocks and the reduction plan are unaffected."
                else "需开启全局延时开关。不影响 PIN 临时解锁或递减进度。", style = MaterialTheme.typography.bodySmall)
            ordinaryExtensionSeconds?.let { seconds ->
                Text(if (seconds == 0L) {
                    if (englishReduction) "Ordinary extensions are disabled globally." else "全局已关闭普通延时。"
                } else if (englishReduction) "Extra time: ${seconds / 60} min per extension; counts are separate from the base allowance."
                else "每次 +${seconds / 60} 分钟，次数单独计算，不占每日额度。",
                    style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
        if (!canSave) {
            Text(when {
                !waitErrors.valid -> "请修正打开前等待的标记字段，最大等待不能低于基础等待。"
                !reductionValid -> "请修正每日递减计划中的标记字段。"
                !scheduleValid -> "请至少添加一个有效时段，并填写日期和不同的起止时间。"
                dailyLaunchLimitEnabled && parsedDailyLaunchLimit == null -> "每日允许打开次数必须是 1–50 的整数。"
                dailyEnabled && parsedDailyMinutes == null -> "每日总时长必须是 1–1440 分钟的整数。"
                perLaunchEnabled && parsedPerLaunchMinutes == null -> "每轮使用上限必须是 1–1440 分钟的整数。"
                cooldownEnabled && parsedCooldownMinutes == null -> "冷却时长必须是 1–1440 分钟的整数。"
                else -> "请至少开启一项管控规则。"
            } + "当前输入已保留。", color = MaterialTheme.colorScheme.error)
        }
    }
    val saveButtonLabel = if (saving) {
        if (englishReduction) "Saving…" else "正在保存…"
    } else {
        if (englishReduction) "Save" else "保存"
    }
    if (asPage) {
        RuleSettingsPage(
            title = app.label,
            subtitle = app.packageName,
            saving = saving,
            canSave = canSave,
            saveLabel = saveButtonLabel,
            onBack = { if (!saving) onDismiss() },
            onSave = { requestReductionSave(currentRuleDraft()) },
            debugAction = if (BuildConfig.DEBUG) ({ submitDebugRule() }) else null,
        ) {
            RuleSavingContent(saving) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 760.dp)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        content = sectionContent,
                    )
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = { if (!saving) onDismiss() },
            title = { Text(app.label) },
            text = {
                RuleSavingContent(saving) {
                    Column(
                        modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        content = sectionContent,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { requestReductionSave(currentRuleDraft()) },
                    enabled = canSave && !saving,
                ) { Text(saveButtonLabel) }
            },
            dismissButton = {
                Row {
                    if (BuildConfig.DEBUG) {
                        TextButton(onClick = { submitDebugRule() }, enabled = canSave && !saving) { Text("10 秒测试") }
                    }
                    TextButton(enabled = !saving, onClick = { if (!saving) onDismiss() }) { Text("取消") }
                }
            },
        )
    }
    pendingImpact?.let { candidate ->
        val oldMinutes = initialRule.effectiveDailyLimitSeconds / 60
        val newMinutes = candidate.effectiveDailyLimitSeconds / 60
        val oldNext = initialRule.dailyReductionPlan?.let { com.liuml.apptimelimiter.core.DailyReductionPolicy.view(it).nextDay }
        val next = candidate.dailyReductionPlan?.let { com.liuml.apptimelimiter.core.DailyReductionPolicy.view(it).nextDay }
        AlertDialog(onDismissRequest = { if (!saving) pendingImpact = null },
            title = { Text(if (englishReduction) "Confirm today's impact" else "确认当天生效影响") },
            text = { Text(buildString {
                if (pendingImpactDay != reductionToday || !reductionValid) append("日期或递减草稿有效性已变化，请取消确认后修正。\n")
                append(if (englishReduction) "Today's base allowance: $oldMinutes → $newMinutes min. Usage is retained.\n" else "今日基础额度：$oldMinutes → $newMinutes 分钟，已用时间保留。\n")
                append(if (englishReduction) "Next reduction: $oldNext → $next\n" else "下次递减：${oldNext ?: "无"} → ${next ?: "无"}\n")
                val oldTarget = initialRule.dailyReductionPlan?.let { com.liuml.apptimelimiter.core.DailyReductionPolicy.view(it).targetDay }
                val newTarget = candidate.dailyReductionPlan?.let { com.liuml.apptimelimiter.core.DailyReductionPolicy.view(it).targetDay }
                append(if (englishReduction) "Target date: ${oldTarget ?: "none"} → ${newTarget ?: "none"}\n" else "目标日期：${oldTarget ?: "无"} → ${newTarget ?: "无"}\n")
                when {
                    todayUsedMillis == null -> append(if (englishReduction) "Usage could not be read; existing usage still counts and may immediately reach the limit." else "暂时无法读取今日用量；已用时间仍计入额度，可能立即到限。")
                    todayUsedMillis!! >= candidate.effectiveDailyLimitSeconds * 1000 -> append(if (englishReduction) "Recorded usage reaches the new base allowance. Temporary grants and other restrictions are evaluated separately." else "已记录用量达到新基础额度；临时授权与其他限制仍需另行判定。")
                    candidate.effectiveDailyLimitSeconds > initialRule.effectiveDailyLimitSeconds -> append(if (englishReduction) "This increases today's allowance." else "此次修改将提高今日可用额度。")
                    else -> append(if (englishReduction) "The new plan replaces the previous plan without clearing usage." else "新计划将替代原计划，不清空今日用量。")
                }
            }) }, confirmButton = { TextButton(enabled = canSave && !saving && pendingImpactDay == reductionToday,
                onClick = { submitRule(candidate, pendingImpactDay ?: reductionToday) }) { Text(if (englishReduction) "Confirm save" else "确认保存") } },
            dismissButton = { TextButton(enabled = !saving, onClick = { pendingImpact = null }) { Text(if (englishReduction) "Cancel" else "取消") } })
    }
}

@Composable
private fun ScheduleEditor(
    enabled: Boolean,
    mode: ScheduleMode,
    windows: List<ScheduleWindow>,
    onEnabledChange: (Boolean) -> Unit,
    onModeChange: (ScheduleMode) -> Unit,
    onWindowsChange: (List<ScheduleWindow>) -> Unit,
) {
    val healthColors = LocalTimeStopExtendedColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("可用时段", fontWeight = FontWeight.Medium)
                Text("按星期和时间限制应用是否允许打开", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        if (enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val allowSelected = mode == ScheduleMode.ALLOW_ONLY
                FilterChip(
                    selected = allowSelected,
                    onClick = { onModeChange(ScheduleMode.ALLOW_ONLY) },
                    modifier = Modifier.weight(1f),
                    label = {
                        Text(
                            if (allowSelected) "✓ 允许时段" else "允许时段",
                            fontWeight = if (allowSelected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        selectedContainerColor = healthColors.success,
                        selectedLabelColor = healthColors.onSuccess,
                    ),
                )
                val blockSelected = mode == ScheduleMode.BLOCK_DURING
                FilterChip(
                    selected = blockSelected,
                    onClick = { onModeChange(ScheduleMode.BLOCK_DURING) },
                    modifier = Modifier.weight(1f),
                    label = {
                        Text(
                            if (blockSelected) "✓ 禁止时段" else "禁止时段",
                            fontWeight = if (blockSelected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        selectedContainerColor = MaterialTheme.colorScheme.error,
                        selectedLabelColor = MaterialTheme.colorScheme.onError,
                    ),
                )
            }
            Text(
                if (mode == ScheduleMode.ALLOW_ONLY) {
                    "只有下列时段可以使用，其他时间无法使用。"
                } else {
                    "下列时段不能使用，其他时间正常开放。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            windows.forEachIndexed { index, window ->
                ScheduleWindowEditor(
                    window = window,
                    onChange = { updated ->
                        onWindowsChange(windows.toMutableList().also { it[index] = updated })
                    },
                    onDelete = {
                        onWindowsChange(windows.toMutableList().also { it.removeAt(index) })
                    },
                )
            }
            OutlinedButton(
                onClick = {
                    onWindowsChange(
                        windows + ScheduleWindow(
                            daysOfWeek = (1..7).toSet(),
                            startMinute = 8 * 60,
                            endMinute = 22 * 60,
                        ),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = windows.size < ScheduleCodec.MAX_WINDOWS,
            ) { Text("添加时段") }
            if (windows.size >= ScheduleCodec.MAX_WINDOWS) {
                Text(
                    "最多添加 ${ScheduleCodec.MAX_WINDOWS} 个时段。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (windows.isEmpty()) {
                Text(
                    "请至少添加一个时段。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleWindowEditor(
    window: ScheduleWindow,
    onChange: (ScheduleWindow) -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val themeState = LocalTimeStopThemeState.current
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("重复日期", fontWeight = FontWeight.Medium)
                TextButton(onClick = onDelete) { Text("删除") }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                WEEKDAY_LABELS.forEachIndexed { index, label ->
                    val day = index + 1
                    val selected = day in window.daysOfWeek
                    FilterChip(
                        selected = selected,
                        onClick = {
                            val days = window.daysOfWeek.toMutableSet()
                            if (!days.add(day)) days.remove(day)
                            onChange(window.copy(daysOfWeek = days))
                        },
                        label = {
                            Text(
                                if (selected) "✓$label" else label,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        showTimePicker(context, themeState.color, themeState.dark, window.startMinute) { minute ->
                            onChange(window.copy(startMinute = minute))
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("开始 ${formatMinuteOfDay(window.startMinute)}") }
                OutlinedButton(
                    onClick = {
                        showTimePicker(context, themeState.color, themeState.dark, window.endMinute) { minute ->
                            onChange(window.copy(endMinute = minute))
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("结束 ${formatMinuteOfDay(window.endMinute)}") }
            }
            when {
                window.startMinute == window.endMinute -> Text(
                    "开始和结束时间不能相同。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                window.daysOfWeek.isEmpty() -> Text(
                    "请至少选择一天。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                window.crossesMidnight -> Text(
                    "该时段将在次日 ${formatMinuteOfDay(window.endMinute)} 结束。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

private fun showTimePicker(
    context: Context,
    themeColor: AppThemeColor,
    dark: Boolean,
    initialMinute: Int,
    onSelected: (Int) -> Unit,
) {
    val themedContext = ContextThemeWrapper(
        context,
        when (themeColor) {
            AppThemeColor.GREEN -> if (dark) {
                R.style.Theme_AppTimeLimiter_TimePicker_Green_Dark
            } else {
                R.style.Theme_AppTimeLimiter_TimePicker_Green_Light
            }
            AppThemeColor.BLUE -> if (dark) {
                R.style.Theme_AppTimeLimiter_TimePicker_Blue_Dark
            } else {
                R.style.Theme_AppTimeLimiter_TimePicker_Blue_Light
            }
            AppThemeColor.PURPLE -> if (dark) {
                R.style.Theme_AppTimeLimiter_TimePicker_Purple_Dark
            } else {
                R.style.Theme_AppTimeLimiter_TimePicker_Purple_Light
            }
        },
    )
    TimePickerDialog(
        themedContext,
        { _, hour, minute -> onSelected(hour * 60 + minute) },
        initialMinute / 60,
        initialMinute % 60,
        true,
    ).show()
}

private fun formatMinuteOfDay(minute: Int): String = String.format(
    java.util.Locale.ROOT,
    "%02d:%02d",
    minute / 60,
    minute % 60,
)

private val WEEKDAY_LABELS = listOf("一", "二", "三", "四", "五", "六", "日")

@Composable
private fun ThresholdEditor(
    title: String,
    description: String,
    enabled: Boolean,
    toggleAvailable: Boolean = true,
    minutes: String,
    parsedMinutes: Long?,
    onEnabledChange: (Boolean) -> Unit,
    onMinutesChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Medium)
                Text(description, style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = enabled,
                onCheckedChange = onEnabledChange,
                enabled = toggleAvailable,
            )
        }
        TextField(
            value = minutes,
            onValueChange = onMinutesChange,
            label = { Text("$title（分钟）") },
            supportingText = { Text(if (enabled) ruleNumberError(minutes, title, 1, 1440) ?: "范围 1–1440 分钟" else "范围 1–1440 分钟") },
            isError = enabled && parsedMinutes == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            enabled = enabled,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun formatWallClock(timestampMillis: Long): String =
    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(timestampMillis))

private fun formatDuration(seconds: Long): String =
    if (seconds < 60L) "$seconds 秒" else "${seconds / 60L} 分钟"

private fun ruleSummary(rule: AppRule): String = buildList {
    if (rule.dailyEnabled) add("每日 ${formatDuration(rule.effectiveDailyLimitSeconds)}" + if (rule.dailyReductionPlan != null) "（递减中）" else "")
    if (rule.perLaunchEnabled) add("每轮 ${formatDuration(rule.perLaunchLimitSeconds)}")
    if (rule.scheduleEnabled) {
        add(if (rule.scheduleMode == ScheduleMode.ALLOW_ONLY) "仅限设定时段" else "设定时段禁用")
    }
    if (rule.cooldownEnabled) add("休息 ${formatDuration(rule.cooldownSeconds)}")
}.joinToString(" · ")

@Composable
private fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
) {
    val language = currentSupportedLanguage()
    MaterialText(
        text = UiText.translate(text, language),
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout,
        style = style,
    )
}

@Composable
private fun currentSupportedLanguage(): SupportedLanguage {
    val locale = LocalConfiguration.current.locales.get(0)
    return if (locale?.language == java.util.Locale.CHINESE.language) {
        SupportedLanguage.CHINESE
    } else {
        SupportedLanguage.ENGLISH
    }
}

@Composable
private fun PinDailyLimitSetting() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var value by remember { mutableStateOf(
        com.liuml.apptimelimiter.security.ParentAuthStore.dailyLimit().toString()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it.filter(Char::isDigit).take(2); message = "" },
            label = { Text(localizedText(context, "每日 PIN 临时解锁次数", "Daily PIN temporary unlock limit")) },
            supportingText = { Text(localizedText(context,
                "所有应用共享，0–50 次。仅限临时放行应用，不影响设置中的 PIN 验证。设为 0 禁止新的临时解锁，已有授权仍有效。",
                "Shared by all apps, 0–50. Applies to temporary app unlocks only. PIN verification in settings is unchanged. Zero blocks new temporary unlocks and keeps existing allowances valid.")) },
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
            singleLine = true,
            enabled = !busy,
        )
        OutlinedButton(
            enabled = !busy && value.toIntOrNull()?.let { it in 0..50 } == true,
            onClick = {
                val limit = value.toIntOrNull() ?: return@OutlinedButton
                busy = true
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        com.liuml.apptimelimiter.security.ParentAuthStore.setDailyLimit(limit)
                    }
                    busy = false
                    message = if (saved) localizedText(context, "已保存；今日已用次数保持不变", "Saved; today's used count is unchanged")
                        else localizedText(context, "保存失败，请重试", "Unable to save. Try again.")
                }
            },
        ) { Text(localizedText(context, "保存次数", "Save limit")) }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

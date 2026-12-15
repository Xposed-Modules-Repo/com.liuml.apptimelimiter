package com.liuml.apptimelimiter

import com.liuml.apptimelimiter.localization.UiLanguage
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.liuml.apptimelimiter.core.OnboardingPhase
import com.liuml.apptimelimiter.core.OnboardingEntryMode
import com.liuml.apptimelimiter.core.OnboardingRootStatus
import com.liuml.apptimelimiter.core.OnboardingPolicy
import com.liuml.apptimelimiter.core.OnboardingReadiness
import com.liuml.apptimelimiter.core.OnboardingStatus
import com.liuml.apptimelimiter.core.OnboardingStep
import com.liuml.apptimelimiter.core.RuleActivationPolicy
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.GlobalSettings
import com.liuml.apptimelimiter.data.InstalledApp
import com.liuml.apptimelimiter.data.InstalledAppsRepository
import com.liuml.apptimelimiter.data.LimitEnforcementMode
import com.liuml.apptimelimiter.data.OnboardingGlobalDraft
import com.liuml.apptimelimiter.data.OnboardingRepository
import com.liuml.apptimelimiter.data.OnboardingModeSave
import com.liuml.apptimelimiter.data.OnboardingTargetLoad
import com.liuml.apptimelimiter.data.OnboardingState
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.ForceStopEnhancement
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.core.ExtensionQuotaPolicy
import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.migration.MigrationCoordinator
import com.liuml.apptimelimiter.nonroot.AccessibilityRuntimeSnapshot
import com.liuml.apptimelimiter.nonroot.NonRootProtectionStatusRepository
import com.liuml.apptimelimiter.nonroot.RootExecutor
import com.liuml.apptimelimiter.nonroot.TimeStopAccessibilityService
import com.liuml.apptimelimiter.statistics.DeviceUsageStatsRepository
import com.liuml.apptimelimiter.xposedstatus.ScopeSyncCoordinator
import com.liuml.apptimelimiter.xposedstatus.XposedStatusRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.time.ZonedDateTime
import kotlin.coroutines.resume

@Composable
internal fun OnboardingScreen(
    initialState: OnboardingState,
    repository: RuleRepository,
    onboardingRepository: OnboardingRepository,
    installedAppsRepository: InstalledAppsRepository,
    xposedStatusRepository: XposedStatusRepository,
    nonRootStatusRepository: NonRootProtectionStatusRepository,
    onLater: () -> Unit,
    onCompleted: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var state by remember { mutableStateOf(initialState) }
    var refreshRevision by remember { mutableIntStateOf(0) }
    var availableApps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    var existingPackages by remember { mutableStateOf<Set<String>>(emptySet()) }
    var existingDetails by remember { mutableStateOf<Map<String, ExistingRuleInfo>>(emptyMap()) }
    var rootStatus by remember { mutableStateOf(OnboardingRootStatus.NOT_CHECKED) }
    var rootEnhancementEnabled by remember { mutableStateOf(false) }
    var currentProtectionMode by remember { mutableStateOf<ProtectionMode?>(null) }
    var initialSettingsReady by remember { mutableStateOf(false) }
    var initialLoadFailed by remember { mutableStateOf(false) }
    var selectedGroupName by remember { mutableStateOf<String?>(null) }
    var selectedGroup by remember { mutableStateOf<AppGroup?>(null) }
    var rootRequestInFlight by remember { mutableStateOf(false) }
    var targetRuleLoading by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var editingRule by remember { mutableStateOf(false) }
    var ruleEditorBase by remember { mutableStateOf<AppRule?>(null) }
    var ruleEditorOriginal by remember { mutableStateOf<AppRule?>(null) }
    var saving by remember { mutableStateOf(false) }
    val modeSave = remember { OnboardingModeSave() }
    val targetLoad = remember { OnboardingTargetLoad() }
    var saveMessage by remember { mutableStateOf(state.recentErrorSummary?.let { onboardingFailureText(context, it) }) }
    var saveMessageIsError by remember { mutableStateOf(state.recentErrorSummary != null) }
    var globalDraft by remember {
        mutableStateOf(
            state.globalDraft?.takeIf { state.globalDraftConfirmed }
                ?: OnboardingGlobalDraft.from(GlobalSettings()),
        )
    }
    var accessibilityState by remember {
        mutableStateOf(AccessibilityRuntimeSnapshot())
    }
    val xposedSnapshot by xposedStatusRepository.snapshot.collectAsState()

    fun saveState(next: OnboardingState) {
        state = next.copy(status = if (next.status == OnboardingStatus.COMPLETED) {
            OnboardingStatus.COMPLETED
        } else {
            OnboardingStatus.IN_PROGRESS
        })
        saveMessage = state.recentErrorSummary?.let { onboardingFailureText(context, it) }
        saveMessageIsError = saveMessage != null
    }
    val selectedPackage = state.targetPackageName

    LaunchedEffect(state) {
        if (saving || state.status == OnboardingStatus.COMPLETED || state.sessionGeneration < 0L) return@LaunchedEffect
        val draft = state
        try {
            check(withContext(Dispatchers.IO) { onboardingRepository.save(draft) }) { "onboarding_draft_save_failed" }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            saveMessage = onboardingFailureText(context, error.message.orEmpty())
            saveMessageIsError = true
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshRevision++
                scope.launch(Dispatchers.IO) { runCatching { nonRootStatusRepository.refresh() } }
                xposedStatusRepository.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(refreshRevision, state.step) {
        initialLoadFailed = false
        try {
        val deviceSettings = withContext(Dispatchers.IO) { repository.getGlobalSettings() }
        currentProtectionMode = deviceSettings.protectionMode
        val configured = withContext(Dispatchers.IO) { repository.configuredPackages() }
        existingPackages = configured
        if (state.selectedMode == null || state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION ||
            (configured.isNotEmpty() && state.step.ordinal <= OnboardingStep.MODE.ordinal)
        ) state = state.copy(selectedMode = deviceSettings.protectionMode)
        rootEnhancementEnabled = when (state.selectedMode ?: deviceSettings.protectionMode) {
            ProtectionMode.XPOSED -> deviceSettings.xposedRootEnhancementEnabled
            ProtectionMode.ACCESSIBILITY -> deviceSettings.accessibilityForceStopEnhancement == ForceStopEnhancement.ROOT
        }
        if (!initialSettingsReady && !state.globalDraftConfirmed) globalDraft = OnboardingGlobalDraft.from(deviceSettings)
        existingDetails = withContext(Dispatchers.IO) {
            configured.associateWith { packageName ->
                ExistingRuleInfo(
                    rule = repository.getRule(packageName),
                    groupName = repository.groupForPackage(packageName)?.name,
                    providerPrerequisitesMet = repository.verifyRuleProviderGrant(packageName),
                )
            }
        }
        if (state.step.ordinal >= OnboardingStep.TARGET.ordinal) {
            availableApps = withContext(Dispatchers.IO) { loadOnboardingApps(context, installedAppsRepository) }
        }
        accessibilityState = withContext(Dispatchers.IO) {
            NonRootProtectionStatusRepository.readAccessibilityRuntimeSnapshot(context)
        }
        initialSettingsReady = true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            initialLoadFailed = true
            saveMessage = onboardingFailureText(context, error.message.orEmpty())
            saveMessageIsError = true
        }
    }
    LaunchedEffect(selectedPackage, refreshRevision, state.entryMode) {
        try {
            targetLoad.load(selectedPackage,
                read = { pkg -> withContext(Dispatchers.IO) { repository.getRule(pkg) to repository.groupForPackage(pkg) } },
                publish = { loaded ->
                    selectedGroup = loaded?.second
                    selectedGroupName = loaded?.second?.name
                    if (loaded != null && state.targetPackageName == selectedPackage &&
                        (state.ruleDraft?.packageName != selectedPackage || state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION)) {
                        saveState(state.copy(ruleDraft = loaded.first))
                    }
                }, loading = { targetRuleLoading = it })
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            saveMessage = onboardingFailureText(context, error.message.orEmpty())
            saveMessageIsError = true
        }
    }

    fun t(chinese: String, englishText: String) =
        if (UiLanguage.isEnglish(context)) {
            englishText
        } else {
            chinese
        }
    val selectedMode = state.selectedMode
    val xposedReady = xposedSnapshot.connected && !xposedSnapshot.stale && xposedSnapshot.apiVersion >= 102
    val accessibilityReady = accessibilityState.serviceConnected && accessibilityState.usageAccessGranted
    val permissionReady = when (selectedMode) {
        ProtectionMode.XPOSED -> xposedReady
        ProtectionMode.ACCESSIBILITY -> accessibilityReady
        null -> false
    }

    suspend fun requestRootEnhancement() {
        if (rootRequestInFlight || selectedMode == null || selectedMode != currentProtectionMode) return
        rootRequestInFlight = true
        try {
        val requestedMode = selectedMode
        val authorized = withContext(Dispatchers.IO) { RootExecutor(context).requestAuthorization() }
        if (!authorized) {
            rootStatus = OnboardingRootStatus.DENIED
            saveMessage = t("未获得 Root 授权，基础管控不受影响。", "Root authorization was not granted. Basic control is unaffected.")
            saveMessageIsError = false
            return
        }
        val current = withContext(Dispatchers.IO) { repository.getGlobalSettings() }
        check(current.protectionMode == requestedMode) { "protection_mode_changed" }
        val saved = withContext(Dispatchers.IO) {
            repository.saveGlobalSettings(
                when (requestedMode) {
                    ProtectionMode.XPOSED -> current.copy(xposedRootEnhancementEnabled = true)
                    ProtectionMode.ACCESSIBILITY -> current.copy(accessibilityForceStopEnhancement = ForceStopEnhancement.ROOT)
                },
            )
        }
        rootStatus = if (saved) OnboardingRootStatus.AVAILABLE else OnboardingRootStatus.UNAVAILABLE
        rootEnhancementEnabled = saved
        saveMessage = if (saved) {
            t("Root 强停增强已开启；失败时仍回退基础管控。", "Root force-stop enhancement is enabled; failures still fall back to basic control.")
        } else {
            t("Root 已授权，但增强设置未保存。基础管控不受影响。", "Root is authorized, but the enhancement setting was not saved. Basic control is unaffected.")
        }
        saveMessageIsError = !saved
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            saveMessage = t("增强设置未能保存，请重新检测后重试。", "Could not save the enhancement. Check status and retry.")
            saveMessageIsError = true
        } finally {
            rootRequestInFlight = false
        }
    }
    val selectedApp = remember(availableApps, selectedPackage) {
        availableApps?.firstOrNull { it.packageName == selectedPackage }
    }
    val assignedGroup = selectedGroupName
    val ruleDraft = state.ruleDraft
    val hasActiveRule = ruleDraft?.let {
        RuleActivationPolicy.hasEffectiveRule(it, null)
    } == true

    fun navigate(step: OnboardingStep) {
        saveState(state.copy(step = step, recentErrorSummary = null))
    }

    fun updateRuleDraft(rule: AppRule) {
        saveState(state.copy(ruleDraft = rule, recentErrorSummary = null))
    }

    suspend fun persistSelectedMode() {
        if (saving) return
        try {
            val next = modeSave.persist(state,
                readSettings = { withContext(Dispatchers.IO) { repository.getGlobalSettings() } },
                saveDraft = { withContext(Dispatchers.IO) { onboardingRepository.save(it) } },
                busy = { saving = it },
            )
            if (next != null) saveState(next)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            saveMessage = onboardingFailureText(context, error.message.orEmpty())
            saveMessageIsError = true
        }
    }

    suspend fun persistProgress() {
        val draft = state
        check(withContext(Dispatchers.IO) { onboardingRepository.save(draft) }) { "onboarding_draft_save_failed" }
    }

    suspend fun validateTarget(packageName: String, requireUnassigned: Boolean): InstalledApp =
        withContext(Dispatchers.IO) {
            val app = installedAppsRepository.loadLaunchableApps()
                .firstOrNull { it.packageName == packageName }
                ?: error("target_not_installed_or_not_launchable")
            require(!app.isSystemApp && packageName != context.packageName) { "target_not_third_party" }
            require(context.packageManager.getLaunchIntentForPackage(packageName) != null) {
                "target_has_no_launcher_activity"
            }
            if (requireUnassigned) require(repository.groupForPackage(packageName) == null) {
                "target_is_controlled_by_group_choose_an_unassigned_app"
            }
            app
        }

    suspend fun saveAndVerify(): Boolean {
        if (saving) return false
        saving = true
        saveMessage = null
        saveMessageIsError = false
        saveState(state.copy(step = OnboardingStep.VERIFY, recentErrorSummary = null))
        try {
            check(MigrationCoordinator.get(context).canInitializeRepositories()) {
                "migration_gate_not_ready"
            }
            val mode = state.selectedMode ?: error("protection_mode_not_selected")
            val pkg = state.targetPackageName ?: error("target_not_selected")
            val draft = state.ruleDraft ?: error("rule_not_configured")
            val global = state.globalDraft ?: globalDraft
            val inspectingExisting = state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION
            validateTarget(pkg, requireUnassigned = !inspectingExisting)
            val currentGroup = withContext(Dispatchers.IO) { repository.groupForPackage(pkg) }
            val currentRule = withContext(Dispatchers.IO) { repository.getRule(pkg) }
            check(draft.packageName == pkg && RuleActivationPolicy.hasEffectiveRule(
                if (inspectingExisting) currentRule else draft, currentGroup,
            )) {
                "choose_at_least_one_control_feature"
            }
            check(draft.dailyReductionPlan == null ||
                com.liuml.apptimelimiter.core.DailyReductionPolicy.valid(draft.dailyReductionPlan!!)) {
                "invalid_daily_reduction_plan"
            }
            check(!draft.scheduleEnabled || draft.scheduleWindows.isNotEmpty() &&
                draft.scheduleWindows.all { it.isValid() }) { "invalid_schedule_windows" }

            // Confirm live prerequisites before activating a first-install mode. Scope is requested
            // after saving the target because the coordinator derives its targets from saved rules.
            if (mode == ProtectionMode.XPOSED) {
                val previousRevision = xposedStatusRepository.snapshot.value.revision
                xposedStatusRepository.refresh()
                withTimeout(15_000L) {
                    xposedStatusRepository.snapshot.first { snapshot ->
                        snapshot.revision > previousRevision &&
                            snapshot.connected && !snapshot.stale && snapshot.apiVersion >= 102
                    }
                }
            } else {
                val live = withContext(Dispatchers.IO) {
                    NonRootProtectionStatusRepository.readAccessibilityRuntimeSnapshot(context)
                }
                check(live.serviceConnected) { "accessibility_service_not_connected" }
                check(live.usageAccessGranted) { "usage_stats_access_not_granted" }
                accessibilityState = live
            }
            val settingsBefore = withContext(Dispatchers.IO) { repository.getGlobalSettings() }
            check(settingsBefore.protectionMode == mode || (!inspectingExisting &&
                withContext(Dispatchers.IO) { repository.configuredPackages().isEmpty() })) {
                "onboarding_mode_change_requires_settings"
            }
            val effectiveGlobal = if (state.globalDraftConfirmed) {
                global
            } else {
                OnboardingGlobalDraft.from(settingsBefore)
            }
            val desiredSettings = settingsBefore.copy(
                protectionMode = mode,
                extensionEnabled = effectiveGlobal.extensionEnabled,
                extensionSeconds = effectiveGlobal.extensionSeconds.coerceIn(
                    RuleRepository.MIN_EXTENSION_SECONDS,
                    RuleRepository.MAX_EXTENSION_SECONDS,
                ),
                extensionDailyLimit = ExtensionQuotaPolicy.normalizeDailyLimit(effectiveGlobal.extensionDailyLimit),
                extensionSessionLimit = ExtensionQuotaPolicy.DEFAULT_SESSION_LIMIT,
                exitWarningEnabled = effectiveGlobal.exitWarningEnabled,
                fullScreenExitWarningEnabled = effectiveGlobal.fullScreenExitWarningEnabled,
                exitWarningVibrationEnabled = effectiveGlobal.exitWarningVibrationEnabled,
                usageMilestoneReminderEnabled = effectiveGlobal.usageMilestoneReminderEnabled,
                limitEnforcementMode = effectiveGlobal.limitEnforcementMode,
            )
            check(inspectingExisting || withContext(Dispatchers.IO) { repository.saveGlobalSettings(desiredSettings) }) {
                "global_settings_save_failed"
            }
            val savedSettings = withContext(Dispatchers.IO) { repository.getGlobalSettings() }
            check(savedSettings.protectionMode == mode) { "protection_mode_changed" }
            if (settingsBefore.protectionMode != mode) {
                currentProtectionMode = savedSettings.protectionMode
                TimeStopAccessibilityService.notifyProtectionModeChanged(
                    savedSettings.protectionMode,
                    savedSettings.protectionModeGeneration,
                )
            }
            state = state.copy(
                completedPhases = state.completedPhases + OnboardingPhase.MODE_SELECTED,
                recentErrorSummary = null,
            )
            persistProgress()

            val existing = withContext(Dispatchers.IO) { repository.getRule(pkg) }
            val sameConfig = existing.copy(version = 0L) == draft.copy(version = 0L)
            check(inspectingExisting || sameConfig || withContext(Dispatchers.IO) { repository.save(draft) }) {
                "rule_save_failed"
            }
            val rereadRule = withContext(Dispatchers.IO) { repository.getRule(pkg) }
            check((inspectingExisting || rereadRule.copy(version = 0L) == draft.copy(version = 0L)) &&
                RuleActivationPolicy.hasEffectiveRule(rereadRule, currentGroup)) {
                "saved_rule_readback_mismatch"
            }
            state = state.copy(completedPhases = state.completedPhases + OnboardingPhase.RULE_SAVED)
            persistProgress()

            withContext(Dispatchers.IO) {
                repository.grantRuleAccess(pkg)
            }

            check(withContext(Dispatchers.IO) { repository.synchronizeAndVerifyRuleMirror() }) {
                "rule_mirror_sync_or_readback_failed"
            }
            state = state.copy(completedPhases = state.completedPhases + OnboardingPhase.RULE_MIRROR_SYNCED)
            persistProgress()

            var scopeReady = false
            when (mode) {
                ProtectionMode.ACCESSIBILITY -> {
                    val live = withContext(Dispatchers.IO) {
                        NonRootProtectionStatusRepository.readAccessibilityRuntimeSnapshot(context)
                    }
                    check(live.serviceConnected) { "accessibility_service_not_connected" }
                    check(live.usageAccessGranted) { "usage_stats_access_not_granted" }
                    accessibilityState = live
                    state = state.copy(completedPhases = state.completedPhases + OnboardingPhase.PROTECTION_READY)
                    persistProgress()
                }
                ProtectionMode.XPOSED -> {
                    val scopeResult = withTimeout(120_000L) {
                        suspendCancellableCoroutine<com.liuml.apptimelimiter.xposedstatus.ScopeSyncResult> { continuation ->
                            ScopeSyncCoordinator.get(context).syncNow { result ->
                                if (continuation.isActive) continuation.resume(result)
                            }
                        }
                    }
                    check(scopeResult.errorMessage == null) {
                        "xposed_scope_sync_failed:${scopeResult.errorMessage.orEmpty()}"
                    }
                    val beforeScopeRefresh = xposedStatusRepository.snapshot.value.revision
                    xposedStatusRepository.refresh()
                    val current = withTimeout(15_000L) {
                        xposedStatusRepository.snapshot.first { snapshot ->
                            snapshot.revision > beforeScopeRefresh && snapshot.connected && !snapshot.stale && pkg in snapshot.scopePackages
                        }
                    }
                    check(current.apiVersion >= 102 && pkg in current.scopePackages) {
                        "xposed_target_scope_not_confirmed"
                    }
                    scopeReady = true
                    state = state.copy(
                        completedPhases = state.completedPhases +
                            OnboardingPhase.PROTECTION_READY + OnboardingPhase.TARGET_SCOPE_READY,
                    )
                    persistProgress()
                }
            }

            val finalRule = withContext(Dispatchers.IO) { repository.getRule(pkg) }
            val providerPrerequisitesMet = withContext(Dispatchers.IO) {
                repository.verifyRuleProviderGrant(pkg)
            }
            val finalMirror = withContext(Dispatchers.IO) { repository.synchronizeAndVerifyRuleMirror() }
            val readiness = if (mode == ProtectionMode.ACCESSIBILITY) {
                val live = withContext(Dispatchers.IO) {
                    NonRootProtectionStatusRepository.readAccessibilityRuntimeSnapshot(context)
                }
                accessibilityState = live
                OnboardingReadiness(
                    migrationReady = MigrationCoordinator.get(context).canInitializeRepositories(),
                    ruleSaved = if (inspectingExisting) RuleActivationPolicy.hasEffectiveRule(finalRule, currentGroup)
                        else finalRule.copy(version = 0L) == draft.copy(version = 0L),
                    providerAccess = providerPrerequisitesMet,
                    ruleMirror = finalMirror,
                    protectionMode = mode,
                    accessibilityConnected = live.serviceConnected,
                    usageAccess = live.usageAccessGranted,
                )
            } else {
                val live = xposedStatusRepository.snapshot.value
                OnboardingReadiness(
                    migrationReady = MigrationCoordinator.get(context).canInitializeRepositories(),
                    ruleSaved = if (inspectingExisting) RuleActivationPolicy.hasEffectiveRule(finalRule, currentGroup)
                        else finalRule.copy(version = 0L) == draft.copy(version = 0L),
                    providerAccess = providerPrerequisitesMet,
                    ruleMirror = finalMirror,
                    protectionMode = mode,
                    xposedApiAvailable = live.connected && !live.stale && live.apiVersion >= 102,
                    targetInScope = scopeReady && pkg in live.scopePackages,
                )
            }
            check(withContext(Dispatchers.IO) { repository.getGlobalSettings().protectionMode } == mode) { "protection_mode_changed" }
            check(OnboardingPolicy.canComplete(readiness)) { "protection_readiness_verification_failed" }
            val completed = state.copy(
                status = OnboardingStatus.COMPLETED,
                completedPhases = OnboardingPolicy.completedPhases(readiness),
                recentErrorSummary = null,
            )
            check(withContext(Dispatchers.IO) { onboardingRepository.markCompleted(completed) }) {
                "onboarding_completion_commit_failed"
            }
            state = completed
            saveMessage = if (providerPrerequisitesMet) {
                t("请打开目标应用，验证实际管控与 Provider 通信。首次启用 Hook 后可能需要强停并重开。", "Open the target to verify protection and Provider communication. First-time Hook activation may require a force-stop and restart.")
            } else {
                t("基础管控已可用，但 Provider 通道尚未确认。部分高级能力可能受限，可稍后在引导或设置中修复。", "Basic control is available, but the Provider channel is not confirmed. Some advanced capabilities may be limited; repair it later from setup or settings.")
            }
            saveMessageIsError = false
            return true
        } catch (error: Exception) {
            if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
            val summary = (error.message ?: error.javaClass.simpleName).take(220)
            state = state.copy(
                status = OnboardingStatus.NEEDS_REPAIR,
                step = OnboardingStep.VERIFY,
                recentErrorSummary = summary,
            )
            val persisted = withContext(Dispatchers.IO) { onboardingRepository.save(state) }
            saveMessage = onboardingFailureText(context, if (persisted) summary else "onboarding_draft_save_failed")
            saveMessageIsError = true
            return false
        } finally {
            saving = false
        }
    }

    fun deferSetup() {
        if (saving) return
        if (state.status == OnboardingStatus.COMPLETED) {
            onCompleted(state.targetPackageName.orEmpty(), false)
            return
        }
        saving = true
        val draft = state
        scope.launch {
            try {
                check(withContext(Dispatchers.IO) { onboardingRepository.defer(draft) }) {
                    "onboarding_draft_save_failed"
                }
                onLater()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                saveMessage = onboardingFailureText(context, error.message.orEmpty())
                saveMessageIsError = true
            } finally {
                saving = false
            }
        }
    }

    BackHandler {
        if (saving) return@BackHandler
        val previous = OnboardingPolicy.previous(state.step)
        if (previous == null || state.sessionGeneration < 0L) deferSetup() else navigate(previous)
    }

    val stepIndex = OnboardingStep.entries.indexOf(state.step).coerceAtLeast(0)
    Scaffold { insets ->
        Column(
            modifier = Modifier.fillMaxSize().padding(insets).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t("首次设置", "First setup"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(t("第 ${stepIndex + 1} 步 / ${OnboardingStep.entries.size}", "Step ${stepIndex + 1} / ${OnboardingStep.entries.size}"), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = ::deferSetup, enabled = !saving) { Text(t("稍后设置", "Set up later")) }
            }
            androidx.compose.material3.LinearProgressIndicator(
                progress = { (stepIndex + 1f) / OnboardingStep.entries.size },
                modifier = Modifier.fillMaxWidth(),
            )
            if (saveMessage != null) {
                OnboardingNotice(saveMessage.orEmpty(), saveMessageIsError)
            }
            if (initialLoadFailed) TextButton(onClick = { refreshRevision++ }) { Text(t("重试读取配置", "Retry loading configuration")) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state.sessionGeneration < 0L) {
                Text(t("可先进入主界面，原有规则和引导记录会保留。", "You can continue to home. Existing rules and the setup record are preserved."))
            } else if (!initialSettingsReady) {
                if (!initialLoadFailed) CircularProgressIndicator()
            } else when (state.step) {
                OnboardingStep.WELCOME -> WelcomeStep(
                    compatibilityBranch = state.compatibilityBranch,
                    hasExistingConfiguration = existingPackages.isNotEmpty(),
                    t = ::t,
                    onChooseExisting = { saveState(state.copy(entryMode = OnboardingEntryMode.EXISTING_CONFIGURATION, step = OnboardingStep.MODE, targetPackageName = null, ruleDraft = null, globalDraftConfirmed = false, recentErrorSummary = null)) },
                    onChooseNew = { saveState(state.copy(entryMode = OnboardingEntryMode.NEW_APPLICATION, step = OnboardingStep.MODE, targetPackageName = null, ruleDraft = null, globalDraftConfirmed = false, recentErrorSummary = null)) },
                )
                OnboardingStep.MODE -> ModeStep(state.selectedMode, ::t,
                    enabled = !saving && state.entryMode != OnboardingEntryMode.EXISTING_CONFIGURATION && existingPackages.isEmpty(),
                    existingRules = existingPackages.isNotEmpty(),
                ) { mode ->
                    saveState(state.copy(selectedMode = mode, recentErrorSummary = null))
                }
                OnboardingStep.PERMISSION -> PermissionStep(
                    selectedMode = selectedMode,
                    xposedSnapshot = xposedSnapshot,
                    accessibilityState = accessibilityState,
                    rootStatus = rootStatus,
                    rootEnabled = rootEnhancementEnabled,
                    canEnableRoot = selectedMode == currentProtectionMode,
                    onRequestRoot = { if (!rootRequestInFlight) scope.launch { requestRootEnhancement() } },
                    onOpenAccessibility = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }.onFailure { saveMessage = t("无法打开无障碍设置，请从系统设置手动进入。", "Could not open Accessibility settings. Open them from system settings.") }
                    },
                    onOpenUsageStats = {
                        runCatching { DeviceUsageStatsRepository(context).openUsageAccessSettings() }
                            .onFailure { saveMessage = t("无法打开使用情况访问设置，请从系统设置手动进入。", "Could not open Usage access settings. Open them from system settings.") }
                    },
                    onRefresh = {
                        xposedStatusRepository.refresh()
                        nonRootStatusRepository.refresh()
                        refreshRevision++
                    },
                    ::t,
                )
                OnboardingStep.TARGET -> TargetStep(
                    apps = availableApps,
                    selectedPackage = selectedPackage,
                    existingPackages = existingPackages,
                    existingDetails = existingDetails,
                    onRepairProvider = { packageName ->
                        scope.launch {
                            val prerequisitesMet = try {
                                withContext(Dispatchers.IO) {
                                    repository.grantRuleAccess(packageName)
                                    repository.verifyRuleProviderGrant(packageName)
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                false
                            }
                            existingDetails[packageName]?.let { current ->
                                existingDetails = existingDetails + (packageName to current.copy(providerPrerequisitesMet = prerequisitesMet))
                            }
                            saveMessage = if (prerequisitesMet) {
                                t("系统访问条件已检查；仍需打开目标应用验证实际通信。", "System access prerequisites checked. Open the target app to verify actual communication.")
                            } else {
                                t("Provider 仍未确认；基础管控不受影响，可稍后重试。", "Provider is still not confirmed; basic control is unaffected. You can retry later.")
                            }
                            saveMessageIsError = false
                        }
                    },
                    existingMode = state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION,
                    search = search,
                    onSearch = { search = it },
                    onSelect = { app ->
                        selectedGroupName = null
                        saveState(
                            state.copy(
                                targetPackageName = app.packageName,
                                ruleDraft = state.ruleDraft?.takeIf { it.packageName == app.packageName },
                                completedPhases = state.completedPhases - OnboardingPhase.RULE_SAVED,
                                recentErrorSummary = null,
                            ),
                        )
                    },
                    ::t,
                )
                OnboardingStep.FEATURES -> FeatureStep(
                    target = selectedApp,
                    assignedGroup = assignedGroup,
                    rule = ruleDraft,
                    loading = targetRuleLoading,
                    global = globalDraft,
                    readOnly = state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION,
                    onGlobalChange = {
                        globalDraft = it
                        saveState(state.copy(globalDraft = it, globalDraftConfirmed = true))
                    },
                    onConfigureRule = {
                        selectedApp?.let { app ->
                            ruleEditorBase = ruleDraft
                            ruleEditorOriginal = ruleDraft
                            editingRule = true
                        }
                    },
                    ::t,
                )
                OnboardingStep.REVIEW -> ReviewStep(
                    selectedMode = selectedMode,
                    target = selectedApp,
                    rule = ruleDraft,
                    global = globalDraft,
                    permissionReady = permissionReady,
                    compatibilityBranch = state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION,
                    ::t,
                )
                OnboardingStep.VERIFY -> VerifyStep(
                    state = state,
                    selectedMode = selectedMode,
                    target = selectedApp,
                    saving = saving,
                    ::t,
                    onRetry = { scope.launch { if (saveAndVerify()) Unit } },
                    onEdit = { navigate(OnboardingStep.REVIEW) },
                    onOpenTarget = {
                        val pkg = state.targetPackageName.orEmpty()
                        try {
                            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
                                ?: throw android.content.ActivityNotFoundException()
                            context.startActivity(launch)
                            onCompleted(pkg, true)
                        } catch (_: android.content.ActivityNotFoundException) {
                            saveMessage = t("目标应用无法启动。请检查是否仍已安装，或返回主界面。", "Could not open the target app. Check that it is still installed or return to home.")
                            saveMessageIsError = true
                        } catch (_: SecurityException) {
                            saveMessage = t("系统阻止了此次启动。可回到主界面，再从桌面打开目标应用。", "Android blocked this launch. Return to home and open the target from your launcher.")
                            saveMessageIsError = true
                        }
                    },
                    onHome = { onCompleted(state.targetPackageName.orEmpty(), false) },
                )
            }
            }

            if (state.sessionGeneration >= 0L && state.step != OnboardingStep.VERIFY) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.step != OnboardingStep.WELCOME) {
                        OutlinedButton(
                            onClick = { OnboardingPolicy.previous(state.step)?.let(::navigate) },
                            enabled = !saving,
                            modifier = Modifier.weight(1f),
                        ) { Text(t("上一步", "Back")) }
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                when (state.step) {
                                    OnboardingStep.WELCOME -> {
                                        val mode = state.entryMode ?: if (existingPackages.isNotEmpty()) {
                                            OnboardingEntryMode.EXISTING_CONFIGURATION
                                        } else OnboardingEntryMode.NEW_APPLICATION
                                        saveState(state.copy(entryMode = mode, step = OnboardingStep.MODE, recentErrorSummary = null))
                                    }
                                    OnboardingStep.MODE -> persistSelectedMode()
                                    OnboardingStep.PERMISSION -> {
                                        if (permissionReady) navigate(OnboardingStep.TARGET)
                                        else saveMessage = t("所需授权尚未就绪；请完成授权并重新检测。", "Required access is not ready. Grant it, then check again.")
                                    }
                                    OnboardingStep.TARGET -> {
                                        val pkg = state.targetPackageName
                                        if (pkg == null) {
                                            saveMessage = t("请先选择一个应用。", "Select an app first.")
                                        } else {
                                            runCatching { validateTarget(pkg, state.entryMode != OnboardingEntryMode.EXISTING_CONFIGURATION) }
                                                .onSuccess { navigate(OnboardingStep.FEATURES) }
                                                .onFailure {
                                                    if (it is CancellationException) throw it
                                                    saveMessage = onboardingFailureText(context, it.message.orEmpty())
                                                    saveMessageIsError = true
                                                }
                                        }
                                    }
                                    OnboardingStep.FEATURES -> {
                                        val draft = state.ruleDraft
                                        if (targetRuleLoading) {
                                            saveMessage = t("仍在读取目标应用规则，请稍后再继续。", "Target rules are still loading. Try again shortly.")
                                        } else if (assignedGroup != null && state.entryMode != OnboardingEntryMode.EXISTING_CONFIGURATION) {
                                            saveMessage = t("该应用目前由“$assignedGroup”分组管控。引导只设置个人规则，请返回选择未加入分组的应用。", "This app belongs to group “$assignedGroup”. Onboarding only creates personal rules; choose an ungrouped app.")
                                        } else if (draft == null || !RuleActivationPolicy.hasEffectiveRule(draft, selectedGroup)) {
                                            saveMessage = t("请至少启用一项管控功能并保存目标应用设置。", "Enable at least one control and save the target app settings.")
                                        } else {
                                            navigate(OnboardingStep.REVIEW)
                                        }
                                    }
                                    OnboardingStep.REVIEW -> scope.launch { saveAndVerify() }
                                    OnboardingStep.VERIFY -> Unit
                                }
                            }
                        },
                        enabled = initialSettingsReady && !saving && (state.step != OnboardingStep.PERMISSION || permissionReady),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(when (state.step) {
                            OnboardingStep.REVIEW -> t("保存并验证", "Save and verify")
                            else -> t("继续", "Continue")
                        })
                    }
                }
            }
        }
    }

    if (editingRule && selectedApp != null && ruleEditorBase != null) {
        RuleDialog(
            app = selectedApp,
            initialRule = ruleEditorBase!!,
            onDismiss = {
                ruleEditorOriginal?.let { updateRuleDraft(it) }
                editingRule = false
            },
            onSave = { rule ->
                updateRuleDraft(rule)
                editingRule = false
            },
            onDraftChange = ::updateRuleDraft,
            asPage = true,
        )
    }
}

@Composable
private fun WelcomeStep(
    compatibilityBranch: Boolean,
    hasExistingConfiguration: Boolean,
    t: (String, String) -> String,
    onChooseExisting: () -> Unit,
    onChooseNew: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(t("时停会帮助你按应用管理使用时间。先检查已有配置，再补齐真正缺失的能力。", "Time Stop helps manage usage time per app. It checks existing configuration first, then repairs only what is actually missing."), style = MaterialTheme.typography.titleMedium)
        Text(t("你可以设置每日和单次额度、禁止时段与冷却、打开前等待和使用计划，也可以使用 PIN 临时放行、统计周报、提醒和番茄钟。LSPosed 适合精确的应用内管控；普通模式通过无障碍和 Usage Stats 工作；Root 强停只是可选增强。", "You can configure daily and per-round limits, blocked periods and cooldowns, pre-open waits and plans, plus PIN override, reports, reminders and Pomodoro. LSPosed provides precise in-app control; Basic mode uses Accessibility and Usage Stats; Root force-stop is optional."), style = MaterialTheme.typography.bodyMedium)
        if (hasExistingConfiguration) {
            Card(
                Modifier.fillMaxWidth().clickable(onClick = onChooseExisting),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(t("检查现有配置（推荐）", "Inspect existing configuration (Recommended)"), fontWeight = FontWeight.Bold)
                    Text(t("保留已有应用规则，例如抖音；只检查保护方式、授权和 Provider 状态，不要求重新选择或覆盖规则。", "Keep existing app rules, such as Douyin. Check protection, access and Provider status without selecting or overwriting rules again."))
                }
            }
        }
        OutlinedButton(onClick = onChooseNew, modifier = Modifier.fillMaxWidth()) {
            Text(t("开始配置新应用", "Configure a new app"))
        }
        Text(t("Root 强停、Shizuku 和 Provider 都是独立能力，不会被伪装成无障碍或 LSPosed 授权。Provider 异常时基础管控仍按当前模式运行，但部分高级能力可能受限。", "Root force-stop, Shizuku and Provider are separate capabilities. They are never presented as Accessibility or LSPosed authorization. Basic control continues when Provider is degraded, while some advanced features may be limited."), style = MaterialTheme.typography.bodySmall)
        if (compatibilityBranch) {
            OnboardingNotice(
                t("检测到这台设备已有规则存储。此向导不会重置现有规则或设置；已有配置优先进入检查流程。", "Existing rule storage was found. This wizard will not reset existing rules or settings; existing configuration is checked first."),
                error = false,
            )
        }
    }
}

@Composable
private fun ModeStep(
    selected: ProtectionMode?,
    t: (String, String) -> String,
    enabled: Boolean,
    existingRules: Boolean,
    onSelect: (ProtectionMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(t("选择一种互斥的保护方式", "Choose one protection method"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (existingRules) {
            Text(t("已有规则将继续使用当前模式。如需切换，请在设置中修改全局保护方式。", "Existing rules keep using the current mode. To switch the global protection method, use Settings."))
        }
        ProtectionMode.entries.forEach { mode ->
            Card(
                modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { onSelect(mode) },
                colors = CardDefaults.cardColors(
                    containerColor = if (selected == mode) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                ),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (mode == ProtectionMode.XPOSED) t("LSPosed 模式", "LSPosed mode")
                        else t("普通模式", "Basic mode"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (mode == ProtectionMode.XPOSED) t("需要 Root、LSPosed 与启用时停模块；目标应用还需加入作用域。", "Requires Root, LSPosed, and the enabled Time Stop module. Target apps must also be in scope.")
                        else t("通过时停无障碍服务识别前台应用，并需要使用情况访问权限。", "Uses Time Stop Accessibility to identify the foreground app and requires Usage access."),
                    )
                    if (selected == mode) Text(t("已选择", "Selected"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                }
            }
        }
        Text(t("Root 强停、Shizuku 和增强事件不是基础保护门槛，本向导不会自动开启。", "Root force-stop, Shizuku, and enhanced events are optional and are not enabled by this wizard."), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PermissionStep(
    selectedMode: ProtectionMode?,
    xposedSnapshot: com.liuml.apptimelimiter.xposedstatus.XposedFrameworkSnapshot,
    accessibilityState: com.liuml.apptimelimiter.nonroot.AccessibilityRuntimeSnapshot,
    rootStatus: com.liuml.apptimelimiter.core.OnboardingRootStatus,
    rootEnabled: Boolean,
    canEnableRoot: Boolean,
    onRequestRoot: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenUsageStats: () -> Unit,
    onRefresh: () -> Unit,
    t: (String, String) -> String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(t("完成所选模式需要的基础授权。返回本页后请重新检测。", "Grant the required access for your selected method, then check again when you return."), style = MaterialTheme.typography.titleMedium)
        when (selectedMode) {
            ProtectionMode.XPOSED -> {
                val connected = xposedSnapshot.connected && !xposedSnapshot.stale
                OnboardingStatusLine(
                    title = t("LSPosed 模块与框架连接", "LSPosed module and framework"),
                    detail = when {
                        !connected -> t("无法读取框架状态。可能是模块未启用、框架/API 不可用或服务暂时断开；当前不能判断作用域是否已加入。", "Framework state is unreadable. The module may be disabled, the framework/API unavailable, or the service disconnected. Scope membership is unknown." )
                        xposedSnapshot.apiVersion < 102 -> t("已连接，但 API ${xposedSnapshot.apiVersion} 不提供本向导要求的 API 102 状态核验。", "Connected, but API ${xposedSnapshot.apiVersion} does not provide the API 102 verification required here.")
                        else -> t("框架可读，API ${xposedSnapshot.apiVersion}。保存目标规则后再核验并申请目标作用域。", "Framework is readable, API ${xposedSnapshot.apiVersion}. Target scope is checked and requested after saving its rule.")
                    },
                    ready = connected && xposedSnapshot.apiVersion >= 102,
                )
                Text(t("如尚未启用，请在 LSPosed 管理器中启用“时停”模块并重启时停。此设备没有可可靠调用的统一 LSPosed 设置 Intent，向导不会伪造跳转成功。", "If needed, enable Time Stop in the LSPosed manager and reopen Time Stop. There is no reliable cross-version settings intent, so this page does not pretend to open one."), style = MaterialTheme.typography.bodySmall)
            }
            ProtectionMode.ACCESSIBILITY -> {
                OnboardingStatusLine(
                    t("无障碍服务", "Accessibility service"),
                    when (accessibilityState.state) {
                        com.liuml.apptimelimiter.nonroot.AccessibilityRuntimeState.DISABLED -> t("系统尚未启用时停无障碍服务。", "Time Stop Accessibility is not enabled in system settings.")
                        com.liuml.apptimelimiter.nonroot.AccessibilityRuntimeState.ENABLED_DISCONNECTED -> t("系统显示已启用，但服务尚未连接。等待服务实际连接后再继续。", "System settings show it enabled, but the service is not connected yet.")
                        com.liuml.apptimelimiter.nonroot.AccessibilityRuntimeState.CONNECTED -> t("服务已连接。", "Service is connected.")
                    },
                    ready = accessibilityState.serviceConnected,
                )
                OutlinedButton(onClick = onOpenAccessibility) { Text(t("打开无障碍设置", "Open Accessibility settings")) }
                OnboardingStatusLine(
                    t("使用情况访问", "Usage access"),
                    if (accessibilityState.usageAccessGranted) t("已授权。", "Granted.") else t("尚未授权；普通模式无法可靠读取使用时长。", "Not granted. Basic mode cannot reliably read usage time."),
                    accessibilityState.usageAccessGranted,
                )
                OutlinedButton(onClick = onOpenUsageStats) { Text(t("打开使用情况访问设置", "Open Usage access settings")) }
            }
            null -> Text(t("尚未选择保护方式。", "Choose a protection method first."))
        }
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(t("可选增强：Root 强停", "Optional enhancement: Root force-stop"), fontWeight = FontWeight.Bold)
                Text(t("启用后到限可尝试结束目标应用的全部进程；系统应用、桌面、SystemUI、安装器和时停自身仍会被拒绝。失败时回退当前模式的基础限制。", "When enabled, the app can try to stop all target processes at a limit. System apps, Home, SystemUI, installers and Time Stop itself remain protected. Failures fall back to the selected mode's basic restriction."), style = MaterialTheme.typography.bodySmall)
                OnboardingStatusLine(
                    t("Root 状态", "Root status"),
                    when {
                        rootEnabled && rootStatus == OnboardingRootStatus.NOT_CHECKED -> t("增强已开启；当前 Root 授权未检测", "Enhancement enabled; current Root access not checked")
                        rootEnabled && rootStatus == OnboardingRootStatus.AVAILABLE -> t("增强已开启，Root 已授权", "Enhancement enabled and Root authorized")
                        rootStatus == OnboardingRootStatus.AVAILABLE -> t("已检测到 Root，可按需启用", "Root detected; enable it if needed")
                        rootStatus == OnboardingRootStatus.DENIED -> t("未获得 Root 授权", "Root authorization was denied")
                        rootStatus == OnboardingRootStatus.UNAVAILABLE -> t("未检测到可用 Root", "No usable Root was detected")
                        else -> t("尚未检测", "Not checked yet")
                    },
                    rootEnabled && rootStatus == OnboardingRootStatus.AVAILABLE,
                )
                if (!rootEnabled && canEnableRoot) OutlinedButton(onClick = onRequestRoot) { Text(t("检测并启用 Root 强停", "Check and enable Root force-stop")) }
                if (!canEnableRoot) Text(t("所选模式启用后，可在设置中开启 Root 强停。", "After this mode is active, you can enable Root force-stop in Settings."))
            }
        }
        OutlinedButton(onClick = onRefresh) { Text(t("重新检测授权", "Check access again")) }
    }
}

@Composable
private fun TargetStep(
    apps: List<InstalledApp>?,
    selectedPackage: String?,
    existingPackages: Set<String>,
    existingDetails: Map<String, ExistingRuleInfo>,
    onRepairProvider: (String) -> Unit,
    existingMode: Boolean,
    search: String,
    onSearch: (String) -> Unit,
    onSelect: (InstalledApp) -> Unit,
    t: (String, String) -> String,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (existingMode) t("选择已有配置查看状态。不会覆盖规则；需要新增应用时请从欢迎页选择新应用配置。", "Select an existing configuration to inspect. Rules are not overwritten; use the new-app path for a new rule.")
            else t("选择一个已安装、可从桌面打开的第三方应用。不会自动选择。", "Select an installed, launchable third-party app. Nothing is preselected."),
            style = MaterialTheme.typography.titleSmall,
        )
        OutlinedTextField(
            value = search,
            onValueChange = onSearch,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(t("搜索应用", "Search apps")) },
            singleLine = true,
        )
        when (apps) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> {
                val filtered = apps.filter { app ->
                    (!existingMode || app.packageName in existingPackages) &&
                        (search.isBlank() || app.label.contains(search, true) || app.packageName.contains(search, true))
                }
                if (filtered.isEmpty()) {
                    Text(t("没有匹配的可启动第三方应用。", "No matching launchable third-party apps."), modifier = Modifier.padding(12.dp))
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        items(filtered, key = InstalledApp::packageName) { app ->
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable { onSelect(app) },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (app.packageName == selectedPackage) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                ),
                            ) {
                                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(42.dp)) { AppIcon(app) }
                                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                        Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                        Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                        if (existingMode) {
                                            existingDetails[app.packageName]?.let { detail ->
                                                Text(ruleSummary(detail.rule, t), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    buildString {
                                                        detail.groupName?.let { append(t("分组：$it", "Group: $it")) }
                                                        if (detail.groupName != null) append(" · ")
                                                        append(
                                                            if (detail.providerPrerequisitesMet) t("Provider 前置条件通过，实际通信待验证", "Provider prerequisites met; communication unverified")
                                                            else t("Provider 前置条件待确认", "Provider prerequisites unconfirmed"),
                                                        )
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (detail.providerPrerequisitesMet) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                                )
                                                OutlinedButton(onClick = { onRepairProvider(app.packageName) }) {
                                                    Text(t("重试 Provider 访问", "Retry Provider access"))
                                                }
                                            }
                                        }
                                    }
                                    if (app.packageName in existingPackages) {
                                        Text(t("已有配置", "Configured"), color = MaterialTheme.colorScheme.primary)
                                    } else if (app.packageName == selectedPackage) Text(t("已选", "Selected"), color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureStep(
    target: InstalledApp?,
    assignedGroup: String?,
    rule: AppRule?,
    loading: Boolean,
    global: OnboardingGlobalDraft,
    readOnly: Boolean,
    onGlobalChange: (OnboardingGlobalDraft) -> Unit,
    onConfigureRule: () -> Unit,
    t: (String, String) -> String,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (target == null) {
            OnboardingNotice(t("所选应用已不存在或暂时无法启动，请返回重新选择。", "The selected app is missing or no longer launchable. Go back and choose another."), true)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp)) { AppIcon(target) }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(target.label, fontWeight = FontWeight.Bold)
                Text(target.packageName, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (assignedGroup != null) {
            OnboardingNotice(t("此应用由“$assignedGroup”分组管控，只执行分组规则；引导不会改动成员关系或叠加个人规则。", "This app uses group “$assignedGroup” rules only. Setup will not change membership or add personal rules."), false)
        }
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp))
                Text(t("正在读取该应用现有规则…", "Loading this app's existing rules…"))
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t("目标应用规则", "Target app rules"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    ruleSummary(rule, t),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = onConfigureRule, enabled = !readOnly && assignedGroup == null && !loading && rule != null) {
                    Text(if (readOnly) t("已有配置（只读检查）", "Existing configuration (read-only check)") else t("逐项配置管控功能", "Configure control features"))
                }
                Text(
                    if (readOnly) t("当前入口只检查已有规则，不会覆盖或新建规则。需要修改时请从正式设置页进入。", "This path only checks the existing rule and will not overwrite or create one. Use the regular settings page to edit it.")
                    else t("将复用正式设置页的规则编辑器、输入校验和规则模拟，不会写入临时规则。", "This uses the regular rule editor, validation, and simulation; no temporary rule is written."),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (readOnly) {
            OnboardingNotice(t("本次仅核验现有配置，不写入个人规则或全局延时/提醒设置。分组成员继续执行原分组规则。", "This check does not write personal rules or global extension/reminder settings. Group members keep their existing group rules."), false)
            return@Column
        }
        HorizontalDivider()
        Text(t("设备级设置", "Device-wide settings"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        OnboardingToggle(
            t("允许普通延时", "Allow ordinary extensions"),
            t("全局开关；仍受目标应用的“允许普通延时”及次数规则约束。", "Global switch; the app-level switch and quota still apply."),
            global.extensionEnabled,
        ) { onGlobalChange(global.copy(extensionEnabled = it)) }
        if (global.extensionEnabled) {
            NumberField(
                t("单次最长延时（分钟）", "Maximum extension (minutes)"),
                (global.extensionSeconds / 60L).toString(),
                (RuleRepository.MIN_EXTENSION_SECONDS / 60L).toInt(),
                (RuleRepository.MAX_EXTENSION_SECONDS / 60L).toInt(),
            ) { minutes ->
                onGlobalChange(global.copy(extensionSeconds = minutes.toLong() * 60L))
            }
            NumberField(
                t("每日最多延时次数（全部应用共享）", "Daily extension limit (shared by all apps)"),
                global.extensionDailyLimit.toString(),
                1,
                ExtensionQuotaPolicy.MAX_DAILY_LIMIT,
            ) {
                onGlobalChange(global.copy(extensionDailyLimit = it.toIntOrNull() ?: global.extensionDailyLimit))
            }
            Text(
                t("每轮可延时一次，分组成员共享这次机会。", "One extension per round, shared by apps in a group."),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        OnboardingToggle(t("到限提醒", "Limit reminder"), t("到限前约 30 秒显示顶部提示。", "Show a small tip about 30 seconds before the limit."), global.exitWarningEnabled) {
            onGlobalChange(global.copy(exitWarningEnabled = it))
        }
        OnboardingToggle(t("提醒震动", "Vibrate for warnings"), "", global.exitWarningVibrationEnabled) {
            onGlobalChange(global.copy(exitWarningVibrationEnabled = it))
        }
        OnboardingToggle(t("今日累计每满 30 分钟提醒", "Remind after each 30 minutes used today"), t("通过 LSPosed 提示或普通模式通知展示累计使用时间。", "Shows accumulated usage through LSPosed tips or basic-mode notifications."), global.usageMilestoneReminderEnabled) {
            onGlobalChange(global.copy(usageMilestoneReminderEnabled = it))
        }
        Text(t("到限执行方式", "At-limit behavior"), fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LimitEnforcementMode.entries.forEach { mode ->
                FilterChip(
                    selected = global.limitEnforcementMode == mode,
                    onClick = { onGlobalChange(global.copy(limitEnforcementMode = mode)) },
                    label = { Text(if (mode == LimitEnforcementMode.FORCE_EXIT) t("关闭应用", "Close app") else t("独立休息页", "Break page")) },
                )
            }
        }
        Text(t("系统应用不会被强制结束进程；独立休息页对媒体暂停的支持受系统与应用限制。", "System apps are not force-stopped. Media pause on the break page depends on the OS and target app."), style = MaterialTheme.typography.bodySmall)
        Text(t("可选 Root 强停、Shizuku 与增强事件不在此自动启用，可之后在保护方式设置中单独选择。", "Optional Root, Shizuku, and enhanced events are not enabled here; configure them separately later."), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ReviewStep(
    selectedMode: ProtectionMode?,
    target: InstalledApp?,
    rule: AppRule?,
    global: OnboardingGlobalDraft,
    permissionReady: Boolean,
    compatibilityBranch: Boolean,
    t: (String, String) -> String,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(t("确认本次设置", "Review this setup"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (compatibilityBranch) Text(t("本次只检查已有配置，不改写个人规则或全局设置。", "This review only checks existing configuration; it does not rewrite rules or global settings."))
        ReviewLine(t("保护方式", "Protection method"), when (selectedMode) {
            ProtectionMode.XPOSED -> t("LSPosed", "LSPosed")
            ProtectionMode.ACCESSIBILITY -> t("普通模式（无障碍 + 使用情况访问）", "Basic (Accessibility + Usage access)")
            null -> t("未选择", "Not selected")
        })
        ReviewLine(t("目标应用", "Target app"), target?.let { "${it.label}\n${it.packageName}" } ?: t("未选择或已卸载", "Missing or not selected"))
        ReviewLine(t("管控功能", "Controls"), ruleSummary(rule, t))
        ReviewLine(
            t("设备级延时", "Device-wide extension"),
            if (global.extensionEnabled) t(
                "单次最长 ${global.extensionSeconds / 60L} 分钟，每日最多 ${global.extensionDailyLimit} 次，每轮一次",
                "Up to ${global.extensionSeconds / 60L} min, ${global.extensionDailyLimit}/day, once per round",
            ) else t("关闭", "Off"),
        )
        ReviewLine(t("提醒", "Warnings"), buildList {
            if (global.exitWarningEnabled) add(t("退出前", "exit warning"))
            if (global.exitWarningVibrationEnabled) add(t("震动", "vibration"))
            if (global.usageMilestoneReminderEnabled) add(t("半小时", "30-minute"))
        }.ifEmpty { listOf(t("关闭", "Off")) }.joinToString("、"))
        ReviewLine(t("授权", "Access"), if (permissionReady) t("当前模式基础授权已就绪", "Basic access for the selected mode is ready") else t("尚未就绪；保存后仍不会标记完成", "Not ready; setup will not be marked complete"))
        Text(if (compatibilityBranch) t("确认后重新核验已有规则、镜像和基础保护条件；必要时请求作用域。Provider 实际通信仍需打开目标应用验证。", "Confirmation checks existing rules, mirror and basic prerequisites, requesting scope if needed. Actual Provider communication requires opening the target.")
            else t("确认后会保存规则并校验 Provider、镜像和所选保护链路。LSPosed 会请求目标作用域；若中途失败，已成功的阶段会保留，稍后可重试。", "After confirmation, rules, Provider access, mirror, and protection are verified. LSPosed scope is requested. Successful stages are retained if a later stage fails."), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun VerifyStep(
    state: OnboardingState,
    selectedMode: ProtectionMode?,
    target: InstalledApp?,
    saving: Boolean,
    t: (String, String) -> String,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onOpenTarget: () -> Unit,
    onHome: () -> Unit,
) {
    val completed = state.status == OnboardingStatus.COMPLETED
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (completed) t("基础设置已检查", "Basic setup checked") else t("保存并检查运行链路", "Save and verify the protection path"),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(t("规则、镜像和所选模式的基础运行条件会分别复核；Provider、Root 等高级能力单独展示，不会阻断基础引导完成。", "Rules, the mirror and the selected mode's basic runtime conditions are verified separately. Provider and Root are shown as independent capabilities and do not block basic setup completion."))
        listOf(
            OnboardingPhase.MODE_SELECTED to t("保护方式已保存", "Protection method saved"),
            OnboardingPhase.RULE_SAVED to if (state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION)
                t("已有目标规则已读回核对", "Existing target rule read back and checked")
                else t("目标规则已写入并读回", "Target rule saved and read back"),
            OnboardingPhase.PROVIDER_ACCESS_GRANTED to t("Provider 系统访问条件已检查（实际通信待目标确认）", "Provider system access checked (actual communication requires the target)"),
            OnboardingPhase.RULE_MIRROR_SYNCED to t("规则镜像已同步并核对", "Rule mirror synchronized and checked"),
            OnboardingPhase.PROTECTION_READY to if (selectedMode == ProtectionMode.XPOSED) t("LSPosed API 状态已核验", "LSPosed API status verified") else t("无障碍连接和 Usage Stats 已核验", "Accessibility connection and Usage access verified"),
        ).forEach { (phase, label) ->
            OnboardingStatusLine(label, if (phase in state.completedPhases) t("已完成", "Done") else t("待完成", "Pending"), phase in state.completedPhases)
        }
        OnboardingStatusLine(
            t("Provider 实际通信", "Provider communication"),
            if (OnboardingPhase.PROVIDER_ACCESS_GRANTED in state.completedPhases) {
                t("系统访问条件已确认；实际通信待目标应用验证", "System access prerequisites confirmed; target communication still needs verification")
            } else {
                if (completed) t("基础条件已通过，通信待修复；PIN、分组共享状态、决策页等依赖通道的能力可能受限。", "Basic checks passed; communication needs repair. PIN, shared group state and decision gates may be limited.")
                else t("通信尚未确认；基础管控是否就绪仍以各检查项为准。", "Communication is not confirmed. Basic readiness still depends on the checks above.")
            },
            false,
        )
        if (selectedMode == ProtectionMode.XPOSED) {
            OnboardingStatusLine(t("目标已加入 LSPosed 作用域", "Target is in LSPosed scope"), if (OnboardingPhase.TARGET_SCOPE_READY in state.completedPhases) t("已确认", "Confirmed") else t("待确认", "Pending"), OnboardingPhase.TARGET_SCOPE_READY in state.completedPhases)
        }
        if (target == null) OnboardingNotice(t("目标应用当前不可用，请返回重新选择。", "The target app is unavailable. Go back and select it again."), true)
        if (saving) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp))
                Text(t("正在保存并核验…", "Saving and verifying…"))
            }
        }
        if (completed) {
            Button(onClick = onOpenTarget, enabled = target != null) { Text(t("打开目标应用体验", "Open target app")) }
            OutlinedButton(onClick = onHome) { Text(t("返回主界面", "Return to home")) }
        } else {
            OutlinedButton(onClick = onEdit, enabled = !saving) { Text(t("返回修改", "Back to edit")) }
            Button(onClick = onRetry, enabled = !saving && target != null) { Text(t("重试保存与验证", "Retry save and verification")) }
        }
    }
}

@Composable
private fun OnboardingToggle(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            if (description.isNotBlank()) Text(description, style = MaterialTheme.typography.bodySmall)
        }
        com.liuml.apptimelimiter.ui.Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun OnboardingStatusLine(title: String, detail: String, ready: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (ready) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun OnboardingNotice(text: String, error: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(text, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ReviewLine(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(detail, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun NumberField(label: String, value: String, minimum: Int, maximum: Int, onValueChange: (String) -> Unit) {
    var text by remember(label) { mutableStateOf(value) }
    LaunchedEffect(value) {
        text = value
    }
    val parsed = text.toLongOrNull()
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val filtered = raw.filter(Char::isDigit).take(6)
            text = filtered
            val parsedValue = filtered.toLongOrNull()
            if (parsedValue != null && parsedValue in minimum.toLong()..maximum.toLong()) {
                onValueChange(filtered)
            }
        },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        isError = parsed == null || parsed !in minimum.toLong()..maximum.toLong(),
        supportingText = { Text("$minimum–$maximum") },
    )
}

private suspend fun loadOnboardingApps(
    context: Context,
    repository: InstalledAppsRepository,
): List<InstalledApp> {
    val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    @Suppress("DEPRECATION")
    val homePackages = context.packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        .mapNotNull { it.activityInfo?.packageName }
        .toSet()
    return repository.loadLaunchableApps().filter { app ->
        !app.isSystemApp && app.packageName != context.packageName && app.packageName !in homePackages &&
            context.packageManager.getLaunchIntentForPackage(app.packageName) != null
    }
}

private data class ExistingRuleInfo(
    val rule: AppRule,
    val groupName: String?,
    val providerPrerequisitesMet: Boolean,
)

private fun ruleSummary(rule: AppRule?, t: (String, String) -> String): String {
    if (rule == null) return t("尚未配置", "Not configured")
    fun duration(seconds: Long): String = if (seconds % 60L == 0L)
        t("${seconds / 60} 分钟", "${seconds / 60} min") else
        t("${seconds / 60} 分 ${seconds % 60} 秒", "${seconds / 60} min ${seconds % 60} sec")
    val values = buildList {
        if (rule.dailyEnabled) add(t("每日 ${duration(rule.effectiveDailyLimitSeconds)}", "${duration(rule.effectiveDailyLimitSeconds)} daily"))
        if (rule.perLaunchEnabled) add(t("每轮 ${duration(rule.perLaunchLimitSeconds)}", "${duration(rule.perLaunchLimitSeconds)} per round"))
        if (rule.dailyLaunchLimitEnabled) add(t("每日启动 ${rule.dailyLaunchLimit} 次", "${rule.dailyLaunchLimit} launches/day"))
        if (rule.scheduleEnabled) add(t(if (rule.scheduleMode == ScheduleMode.BLOCK_DURING) "禁止时段" else "可用时段", if (rule.scheduleMode == ScheduleMode.BLOCK_DURING) "blocked schedule" else "allowed schedule"))
        if (rule.cooldownEnabled) add(t("冷却 ${duration(rule.cooldownSeconds)}", "${duration(rule.cooldownSeconds)} cooldown"))
        if (rule.preOpenGateEnabled) add(t("打开前决策页${if (rule.preOpenWaitEnabled) " · 等待 ${rule.preOpenWaitSeconds} 秒" else ""}", "pre-open gate${if (rule.preOpenWaitEnabled) " · ${rule.preOpenWaitSeconds}s wait" else ""}"))
        if (rule.sessionPlanningEnabled) add(t("本次计划", "session plan"))
        if (!rule.allowOrdinaryExtension) add(t("禁止普通延时", "ordinary extension disabled"))
    }
    return values.ifEmpty { listOf(t("未启用管控功能", "No control enabled")) }.joinToString(" · ")
}

private fun onboardingFailureText(context: Context, reason: String): String {
    val english = UiLanguage.isEnglish(context)
    val message = when {
        reason.startsWith("onboarding_draft_save_failed") -> "引导进度未保存，请重试；当前页面和草稿已保留。" to "Setup progress was not saved. Your page and draft are retained; retry."
        reason.startsWith("unsupported_onboarding_schema") || reason.startsWith("onboarding_state_corrupt") -> "引导记录需要修复，已保留原始记录；请勿覆盖或清空应用数据。" to "Setup storage needs repair. The original record was preserved."
        reason.startsWith("onboarding_mode_change_requires_settings") -> "已有规则使用另一种保护方式。请返回保护方式步骤使用当前模式，或在设置中手动切换全局模式。" to "Existing rules use another protection method. Go back to use the current mode or switch it explicitly in Settings."
        reason.startsWith("protection_mode_changed") -> "保护方式已变化，请返回保护方式步骤重新核验。" to "Protection mode changed. Return to that step and verify again."
        reason.startsWith("target_not_installed") -> "目标应用已卸载或不再可启动。请重新选择。" to "The target app was removed or is no longer launchable. Select it again."
        reason.startsWith("target_not_third_party") -> "只能选择已安装的第三方应用。" to "Only installed third-party apps can be selected."
        reason.startsWith("target_has_no_launcher") -> "目标应用没有可启动入口，请重新选择。" to "The target app has no launch activity. Select another app."
        reason.startsWith("target_is_controlled_by_group") -> "目标应用当前由分组管控；引导只配置个人规则，请选择未分组应用。" to "This app is controlled by a group. Onboarding configures personal rules only; choose an ungrouped app."
        reason.startsWith("rule_provider_access") -> "规则已保存，但目标应用的 Provider 访问授权未能确认。可以重试，规则不会被清空。" to "The rule was saved, but Provider access could not be confirmed. Retry; the rule is retained."
        reason.startsWith("rule_mirror") -> "规则已保存，但共享规则镜像未能同步或读回不一致。可以重试，向导不会标记完成。" to "The rule was saved, but the shared mirror failed to synchronize or read back. Retry; setup remains incomplete."
        reason.startsWith("accessibility") -> "规则已保存，但无障碍服务尚未实际连接。完成授权后返回并重试。" to "The rule was saved, but Accessibility is not connected. Grant access and retry."
        reason.startsWith("usage_stats") -> "规则已保存，但使用情况访问尚未授权。完成授权后返回并重试。" to "The rule was saved, but Usage access is missing. Grant access and retry."
        reason.startsWith("xposed") -> "规则已保存，但 LSPosed 状态或目标作用域未能确认。请检查模块状态/作用域后重试。" to "The rule was saved, but LSPosed status or target scope could not be confirmed. Check it and retry."
        reason.contains("Timed out", ignoreCase = true) || reason.contains("TimeoutCancellationException") -> "检查超时，已保存的规则会保留。请确认框架已连接后重新检查。" to "Verification timed out. Saved rules are retained. Check the framework connection and retry."
        reason.startsWith("choose_at_least") -> "至少启用一项实际管控功能后才能完成引导。" to "Enable at least one actual control to complete setup."
        reason.startsWith("rule_save") || reason.startsWith("saved_rule") -> "规则保存或读回校验失败；已有规则不会被清空，可重试。" to "Rule save or read-back verification failed. Existing rules are retained; retry."
        reason.startsWith("migration") -> "数据迁移门禁尚未通过，引导不能继续写入规则。" to "The migration gate is not ready; onboarding cannot write rules."
        else -> "操作未完成：$reason" to "Operation incomplete: $reason"
    }
    return if (english) message.second else message.first
}

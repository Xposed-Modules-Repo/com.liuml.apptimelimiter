package com.liuml.apptimelimiter

import com.liuml.apptimelimiter.localization.UiLanguage
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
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
import com.liuml.apptimelimiter.data.OnboardingSaveResult
import com.liuml.apptimelimiter.data.OnboardingTargetContact
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.ForceStopEnhancement
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.core.ExtensionQuotaPolicy
import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.nonroot.AccessibilityRuntimeSnapshot
import com.liuml.apptimelimiter.nonroot.NonRootProtectionStatusRepository
import com.liuml.apptimelimiter.nonroot.RootExecutor
import com.liuml.apptimelimiter.nonroot.TimeStopAccessibilityService
import com.liuml.apptimelimiter.onboarding.OnboardingHomeReadiness
import com.liuml.apptimelimiter.onboarding.checkOnboardingHomeReadiness
import com.liuml.apptimelimiter.statistics.DeviceUsageStatsRepository
import com.liuml.apptimelimiter.xposedstatus.ScopeSyncCoordinator
import com.liuml.apptimelimiter.xposedstatus.XposedStatusRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.time.ZonedDateTime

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
    var showDeferConfirmation by remember { mutableStateOf(false) }
    var saveFailureCode by remember { mutableStateOf<String?>(null) }
    var readiness by remember { mutableStateOf<OnboardingReadiness?>(null) }
    var targetContact by remember { mutableStateOf(false) }
    val ruleSaved = OnboardingPhase.RULE_SAVED in state.completedPhases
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
        if (saving || state.step == OnboardingStep.VERIFY || state.status == OnboardingStatus.COMPLETED || state.sessionGeneration < 0L) return@LaunchedEffect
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
                // MainActivity.onResume already refreshes shared protection services.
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
        if (state.baselineModeGeneration == null && state.step.ordinal < OnboardingStep.REVIEW.ordinal)
            state = state.copy(baselineModeGeneration = deviceSettings.protectionModeGeneration, baselineGlobal = OnboardingGlobalDraft.from(deviceSettings))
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
                val (rule, group) = repository.readOnboardingRule(packageName)
                ExistingRuleInfo(
                    rule = rule,
                    groupName = group?.name,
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
                read = { pkg -> withContext(Dispatchers.IO) { repository.readOnboardingRule(pkg) } },
                publish = { loaded ->
                    selectedGroup = loaded?.second
                    selectedGroupName = loaded?.second?.name
                    if (loaded != null && state.targetPackageName == selectedPackage &&
                        (state.ruleDraft?.packageName != selectedPackage || state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION)) {
                        saveState(state.copy(ruleDraft = loaded.first, baselineRuleVersion = loaded.first.version))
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
        if (rootRequestInFlight || selectedMode == null || selectedMode != currentProtectionMode ||
            existingPackages.isNotEmpty() || state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION) return
        if (withContext(Dispatchers.IO) { repository.getGlobalSettings().childLockEnabled ||
                com.liuml.apptimelimiter.security.ChildLockRepository(context).isEnabled() }) return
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

    fun reportSetup(code: String) {
        android.util.Log.i("TimeStop-Onboarding", code)
    }

    suspend fun verifyProtection(requestScope: Boolean = false) {
        val pkg = state.targetPackageName ?: return
        val mode = state.selectedMode ?: return
        val inspectOnly = state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION
        if (requestScope && mode == ProtectionMode.XPOSED && !inspectOnly)
            ScopeSyncCoordinator.get(context).syncNow()
        val live = xposedStatusRepository.snapshot.value
        val checked = withContext(Dispatchers.IO) {
            val (saved, group) = repository.readOnboardingRule(pkg)
            val settings = repository.getGlobalSettings()
            val modeMatches = settings.protectionMode == mode
            val provider = modeMatches && mode == ProtectionMode.XPOSED &&
                (repository.verifyRuleProviderGrant(pkg) || (!inspectOnly && repository.grantRuleAccess(pkg)))
            val mirror = modeMatches && (mode != ProtectionMode.XPOSED ||
                // Inspect-only setup must not change rules, grants or scope.
                (if (inspectOnly) repository.isRuleMirrorCurrent() else repository.synchronizeAndVerifyRuleMirror()))
            val runtime = if (mode == ProtectionMode.ACCESSIBILITY) {
                nonRootStatusRepository.sampleAndPublishAccessibility()
            } else {
                NonRootProtectionStatusRepository.readAccessibilityRuntimeSnapshot(context)
            }
            val contact = modeMatches && mode == ProtectionMode.XPOSED &&
                OnboardingTargetContact.isCurrent(pkg, saved.version, group?.takeIf { it.enabled }?.version ?: 0L,
                    settings.protectionModeGeneration)
            val status = OnboardingReadiness(
                authorityReady = AuthorityStartup.isReady,
                ruleSaved = RuleActivationPolicy.hasEffectiveRule(saved, group),
                providerAccess = provider, ruleMirror = mirror,
                protectionMode = mode.takeIf { modeMatches },
                accessibilityConnected = runtime.serviceConnected, usageAccess = runtime.usageAccessGranted,
                xposedApiAvailable = live.connected && !live.stale && live.apiVersion >= 102,
                targetInScope = live.connected && !live.stale && pkg in live.scopePackages,
            )
            Triple(status, runtime, contact).also {
                if (!modeMatches) reportSetup("ONBOARDING_CHECK_MODE_CHANGED")
                if (mode == ProtectionMode.XPOSED && !provider) reportSetup("ONBOARDING_CHECK_PROVIDER_GRANT")
                if (mode == ProtectionMode.XPOSED && !mirror) reportSetup("ONBOARDING_CHECK_MIRROR")
                if (mode == ProtectionMode.ACCESSIBILITY && !runtime.serviceConnected) reportSetup("ONBOARDING_CHECK_ACCESSIBILITY")
                if (mode == ProtectionMode.ACCESSIBILITY && !runtime.usageAccessGranted) reportSetup("ONBOARDING_CHECK_USAGE_ACCESS")
            }
        }
        readiness = checked.first
        accessibilityState = checked.second
        targetContact = checked.third
    }

    suspend fun saveConfiguration() {
        if (saving || ruleSaved) return
        saving = true
        saveMessage = null
        saveMessageIsError = false
        saveFailureCode = null
        var code: String? = null
        try {
            val pkg = state.targetPackageName ?: error("target_not_selected")
            val mode = state.selectedMode ?: error("protection_mode_not_selected")
            val draft = state.ruleDraft?.takeIf { it.packageName == pkg } ?: error("rule_not_configured")
            val inspectOnly = state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION
            val requested = state.copy(step = OnboardingStep.VERIFY, recentErrorSummary = null,
                saveOperation = if (inspectOnly) null else state.saveOperation ?: java.util.UUID.randomUUID().toString())
            state = requested
            // Enter the uncancellable section before starting the durable operation. Both writes
            // are bounded local commits, and the authority receipt bridges a process death.
            val saved = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                check(onboardingRepository.save(requested)) { "onboarding_draft_save_failed" }
                if (!inspectOnly && !repository.onboardingSaveRecorded(requested.saveOperation, pkg))
                    validateTarget(pkg, requireUnassigned = false)
                val previousMode = repository.getGlobalSettings().protectionMode
                val result = if (inspectOnly) {
                    val (existing, group) = repository.readOnboardingRule(pkg)
                    if (RuleActivationPolicy.hasEffectiveRule(existing, group))
                        OnboardingSaveResult.SAVED else OnboardingSaveResult.INVALID_RULE
                } else repository.saveOnboardingRule(draft, requested.baselineRuleVersion,
                    requested.baselineModeGeneration, mode, requested.globalDraft.takeIf { requested.globalDraftConfirmed },
                    requireNotNull(requested.saveOperation), requested.baselineGlobal)
                check(result == OnboardingSaveResult.SAVED) { "onboarding_${result.name.lowercase(java.util.Locale.ROOT)}" }
                if (!inspectOnly) {
                    val settings = repository.getGlobalSettings()
                    runCatching {
                        if (settings.protectionMode != previousMode)
                            TimeStopAccessibilityService.notifyProtectionModeChanged(settings.protectionMode, settings.protectionModeGeneration)
                        ScopeSyncCoordinator.get(context).notifyConfigurationChanged()
                        com.liuml.apptimelimiter.ipc.XposedRootSchedule.refresh(context)
                    }.onFailure { reportSetup("ONBOARDING_CHECK_CONFIGURATION_NOTIFY") }
                }
                val confirmed = requested.copy(completedPhases = requested.completedPhases + OnboardingPhase.RULE_SAVED)
                if (!onboardingRepository.save(confirmed)) code = "onboarding_saved_progress_failed"
                confirmed
            }
            state = saved
            reportSetup(if (inspectOnly) "ONBOARDING_EXISTING_RULE_CHECKED" else "ONBOARDING_RULE_SAVED")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            code = onboardingErrorCode(error)
        } finally {
            code?.let {
                reportSetup(it.uppercase(java.util.Locale.ROOT))
                saveFailureCode = it
                saveMessage = onboardingFailureText(context, it)
                saveMessageIsError = true
            }
            saving = false
        }
    }

    LaunchedEffect(state.step, ruleSaved, refreshRevision) {
        if (state.step != OnboardingStep.VERIFY || saving) return@LaunchedEffect
        if (!ruleSaved && state.saveOperation != null && state.targetPackageName != null) {
            val pending = state
            val recorded = withContext(Dispatchers.IO) {
                val rule = pending.ruleDraft ?: return@withContext false
                val mode = pending.selectedMode ?: return@withContext false
                repository.recoverOnboardingSave(rule, mode,
                    pending.globalDraft.takeIf { pending.globalDraftConfirmed }, pending.saveOperation)
            }
            if (recorded && state == pending) {
                val restored = pending.copy(completedPhases = pending.completedPhases + OnboardingPhase.RULE_SAVED)
                withContext(Dispatchers.IO) { onboardingRepository.save(restored) }
                if (state == pending) state = restored
                return@LaunchedEffect
            }
        }
        if (ruleSaved) try {
            verifyProtection()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            reportSetup("ONBOARDING_CHECK_UNAVAILABLE")
            saveMessage = onboardingFailureText(context, "onboarding_check_unavailable")
            saveMessageIsError = true
        }
    }

    fun exitSetup(keepDraft: Boolean) {
        if (saving) return
        saving = true
        val snapshot = state
        scope.launch {
            try {
                val homeReadiness = if (keepDraft) {
                    OnboardingHomeReadiness.NOT_READY
                } else {
                    checkOnboardingHomeReadiness {
                        // Returning Home replaces this composable within the resumed Activity.
                        // Publish current ordinary protection, including any recent revocation.
                        if (ruleSaved && snapshot.selectedMode == ProtectionMode.ACCESSIBILITY) {
                            verifyProtection()
                        }
                        readiness?.let(OnboardingPolicy::canComplete) == true
                    }
                }
                if (homeReadiness == OnboardingHomeReadiness.CHECK_UNAVAILABLE) {
                    readiness = null
                    reportSetup("ONBOARDING_HOME_CHECK_UNAVAILABLE")
                    Toast.makeText(
                        context,
                        onboardingFailureText(context, "onboarding_check_unavailable"),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                val ok = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    if (homeReadiness != OnboardingHomeReadiness.READY) onboardingRepository.defer(snapshot)
                    else onboardingRepository.markCompleted(snapshot)
                }
                if (!ok && keepDraft) error("onboarding_draft_save_failed")
                if (!ok) reportSetup("ONBOARDING_SAVED_PROGRESS_FAILED")
                if (keepDraft) onLater() else onCompleted(snapshot.targetPackageName.orEmpty(), false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                saveMessage = onboardingFailureText(context, onboardingErrorCode(error))
                saveMessageIsError = true
            } finally {
                saving = false
            }
        }
    }

    fun deferSetup() {
        if (saving) return
        if (ruleSaved || state.status == OnboardingStatus.COMPLETED) exitSetup(false)
        else showDeferConfirmation = true
    }

    if (showDeferConfirmation) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showDeferConfirmation = false },
            title = { Text(t("规则还未正式保存", "The rule has not been saved")) },
            text = { Text(t("可继续完成保存，也可保留草稿并从设置恢复。", "Continue setup or keep the draft and resume it from Settings.")) },
            confirmButton = {
                TextButton(onClick = {
                    showDeferConfirmation = false
                    if (state.step == OnboardingStep.VERIFY) scope.launch { saveConfiguration() }
                }) { Text(t("继续保存", "Continue saving")) }
            },
            dismissButton = {
                TextButton(onClick = { showDeferConfirmation = false; exitSetup(true) }) {
                    Text(t("保留草稿并退出", "Keep draft and exit"))
                }
            },
        )
    }

    BackHandler {
        if (saving) return@BackHandler
        val previous = OnboardingPolicy.previous(state.step)
        if (ruleSaved || previous == null || state.sessionGeneration < 0L) deferSetup() else navigate(previous)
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
                    canEnableRoot = selectedMode == currentProtectionMode && existingPackages.isEmpty() &&
                        state.entryMode != OnboardingEntryMode.EXISTING_CONFIGURATION,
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
                                    if (state.entryMode != OnboardingEntryMode.EXISTING_CONFIGURATION)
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
                                baselineRuleVersion = state.baselineRuleVersion.takeIf { state.targetPackageName == app.packageName },
                                saveOperation = null,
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
                    readiness = readiness?.let { checks ->
                        if (selectedMode != ProtectionMode.XPOSED) checks else checks.copy(
                            xposedApiAvailable = xposedSnapshot.connected && !xposedSnapshot.stale && xposedSnapshot.apiVersion >= 102,
                            targetInScope = xposedSnapshot.connected && !xposedSnapshot.stale &&
                                state.targetPackageName in xposedSnapshot.scopePackages,
                        )
                    },
                    targetContact = targetContact,
                    onRetry = {
                        if (ruleSaved) scope.launch {
                            try {
                                xposedStatusRepository.refresh()
                                verifyProtection(requestScope = true)
                            }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) {
                                saveMessage = onboardingFailureText(context, "onboarding_check_unavailable")
                                saveMessageIsError = true
                            }
                        } else scope.launch { saveConfiguration() }
                    },
                    onEdit = {
                        if (saveFailureCode in setOf("onboarding_rule_conflict", "onboarding_group_conflict", "onboarding_mode_conflict", "onboarding_settings_conflict")) {
                            saveState(state.copy(step = OnboardingStep.MODE, selectedMode = currentProtectionMode,
                                targetPackageName = null, ruleDraft = null, baselineRuleVersion = null,
                                baselineModeGeneration = null, baselineGlobal = null, saveOperation = null, recentErrorSummary = null))
                            refreshRevision++
                        } else navigate(OnboardingStep.REVIEW)
                    },
                    onOpenTarget = {
                        val pkg = state.targetPackageName.orEmpty()
                        try {
                            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
                                ?: throw android.content.ActivityNotFoundException()
                            context.startActivity(launch)
                            refreshRevision++
                        } catch (_: android.content.ActivityNotFoundException) {
                            saveMessage = t("目标应用无法启动。请检查是否仍已安装，或返回主界面。", "Could not open the target app. Check that it is still installed or return to home.")
                            saveMessageIsError = true
                        } catch (_: SecurityException) {
                            saveMessage = t("系统阻止了此次启动。可回到主界面，再从桌面打开目标应用。", "Android blocked this launch. Return to home and open the target from your launcher.")
                            saveMessageIsError = true
                        }
                    },
                    onHome = { exitSetup(false) },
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
                                        navigate(OnboardingStep.TARGET)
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
                                    OnboardingStep.REVIEW -> saveConfiguration()
                                    OnboardingStep.VERIFY -> Unit
                                }
                            }
                        },
                        enabled = initialSettingsReady && !saving,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(when (state.step) {
                            OnboardingStep.REVIEW -> if (state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION)
                                t("检查已有规则", "Check existing rule") else t("保存规则", "Save rule")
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
            t("全局开关；仍受目标应用的“此应用允许延时”及次数规则约束。", "Global switch. The target app’s “Allow extensions for this app” switch and quotas still apply."),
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
                t("每日共享延时次数", "Shared daily extension count"),
                global.extensionDailyLimit.toString(),
                1,
                ExtensionQuotaPolicy.MAX_DAILY_LIMIT,
            ) {
                onGlobalChange(global.copy(extensionDailyLimit = it.toIntOrNull() ?: global.extensionDailyLimit))
            }
            Text(
                t("每日次数由全部应用共享。每轮可延时一次，分组成员共享这次机会。", "All apps share the daily count. One extension per round, shared by apps in a group."),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        OnboardingToggle(t("到限前提醒", "Reminder before the limit"), t("到限前约 30 秒显示顶部提示。", "Show a small tip about 30 seconds before the limit."), global.exitWarningEnabled) {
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
                "单次最长 ${global.extensionSeconds / 60L} 分钟，全部应用每日共享 ${global.extensionDailyLimit} 次，每轮一次",
                "Up to ${global.extensionSeconds / 60L} min, ${global.extensionDailyLimit}/day shared by all apps, once per round",
            ) else t("关闭", "Off"),
        )
        ReviewLine(t("提醒", "Warnings"), buildList {
            if (global.exitWarningEnabled) add(t("到限前提醒", "reminder before the limit"))
            if (global.exitWarningVibrationEnabled) add(t("震动", "vibration"))
            if (global.usageMilestoneReminderEnabled) add(t("半小时", "30-minute"))
        }.ifEmpty { listOf(t("关闭", "Off")) }.joinToString("、"))
        ReviewLine(t("授权", "Access"), if (permissionReady) t("当前模式基础授权已就绪", "Basic access for the selected mode is ready") else t("尚未就绪；保存后仍不会标记完成", "Not ready; setup will not be marked complete"))
        Text(if (compatibilityBranch) t("只读检查已有规则与管控条件。", "Review existing rules and protection without editing them.")
            else t("确认后先保存规则。下一步可以单独检查所选模式的权限和运行状态。", "Confirmation saves the rule first. Check permissions and runtime status separately in the next step."), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun VerifyStep(
    state: OnboardingState,
    selectedMode: ProtectionMode?,
    target: InstalledApp?,
    saving: Boolean,
    t: (String, String) -> String,
    readiness: OnboardingReadiness?,
    targetContact: Boolean,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onOpenTarget: () -> Unit,
    onHome: () -> Unit,
) {
    val saved = OnboardingPhase.RULE_SAVED in state.completedPhases
    val ready = readiness?.let(OnboardingPolicy::canComplete) == true
    val inspecting = state.entryMode == OnboardingEntryMode.EXISTING_CONFIGURATION
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(t("保存与管控检查", "Save and protection checks"),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        @Composable fun checkLine(label: String, value: Boolean?) {
            OnboardingStatusLine(label, when (value) {
                true -> t("已确认", "Confirmed")
                false -> t("未就绪", "Not ready")
                null -> t("待检查", "Pending")
            }, value == true)
        }
        checkLine(if (inspecting) t("已有规则只读核对", "Existing rule checked read-only")
            else t("正式规则已保存", "Rule saved"), saved)
        checkLine(t("基础管控就绪", "Basic protection ready"), readiness?.let { ready })
        if (readiness?.ruleSaved == false) Text(t("当前规则已变更或停用，请在首页核对。", "The current rule was changed or disabled. Check it on Home."))
        if (selectedMode == ProtectionMode.XPOSED) {
            checkLine(t("LSPosed 模块状态", "LSPosed status"), readiness?.xposedApiAvailable)
            checkLine(t("目标应用作用域", "Target scope"), readiness?.targetInScope)
            checkLine(t("Provider 系统授权", "Provider permission"), readiness?.providerAccess)
            checkLine(t("目标应用实际读取 Provider", "Target actually read from Provider"), readiness?.let { targetContact })
            checkLine(t("规则镜像", "Rule mirror"), readiness?.ruleMirror)
        } else {
            checkLine(t("无障碍服务已连接", "Accessibility connected"), readiness?.accessibilityConnected)
            checkLine(t("使用情况访问已授权", "Usage access granted"), readiness?.usageAccess)
        }
        if (saved && !ready)
            Text(t("可直接返回首页。待授权或检查失败不会撤销已保存的规则。", "You can return Home. Pending permissions or checks do not undo a saved rule."))
        if (target == null) OnboardingNotice(t("目标应用当前不可用。", "The target app is unavailable."), true)
        if (saving) CircularProgressIndicator(Modifier.size(22.dp))
        if (saved) {
            OutlinedButton(onClick = onHome, enabled = !saving) { Text(t("返回首页", "Return to Home")) }
            Button(onClick = onRetry, enabled = !saving) { Text(t("重新检查管控", "Check protection again")) }
            if (target != null) TextButton(onClick = onOpenTarget, enabled = !saving) {
                Text(t("打开目标验证，返回后查看结果", "Open target and return to check results"))
            }
        } else {
            OutlinedButton(onClick = onEdit, enabled = !saving) { Text(t("返回修改", "Back to edit")) }
            Button(onClick = onRetry, enabled = !saving && target != null) { Text(t("重试保存规则", "Retry saving the rule")) }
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

private fun onboardingErrorCode(error: Exception): String =
    error.message?.takeIf { it in setOf(
        "target_not_selected", "target_not_installed_or_not_launchable", "target_not_third_party",
        "target_has_no_launcher_activity", "protection_mode_not_selected", "rule_not_configured",
        "onboarding_draft_save_failed", "onboarding_group_conflict", "onboarding_rule_conflict",
        "onboarding_mode_conflict", "onboarding_settings_conflict", "onboarding_control_locked", "onboarding_invalid_rule", "onboarding_storage_failed",
        "onboarding_readback_failed",
    ) } ?: "onboarding_check_unavailable"

private fun onboardingFailureText(context: Context, reason: String): String {
    val english = UiLanguage.isEnglish(context)
    val message = when {
        reason == "onboarding_group_conflict" -> "该应用已加入分组。请从首页检查分组，或在引导中选择其他应用。" to "The app joined a group. Review it on Home or choose another app."
        reason == "onboarding_rule_conflict" -> "目标规则已被修改。引导未覆盖它，请重新选择并核对规则。" to "The target rule changed. It was kept. Re-select it to review."
        reason == "onboarding_control_locked" -> "管控锁已启用。请在首页通过验证后编辑规则，引导可只读检查已有规则。" to "Control Lock is enabled. Edit through Home after verification, or use the guide to review existing rules."
        reason == "onboarding_settings_conflict" -> "首页设置已变更。引导未覆盖这些设置，请重新核对。" to "Settings were changed on Home. Setup kept them. Review before continuing."
        reason == "onboarding_mode_conflict" -> "保护方式已变化。请在首页设置中核对当前模式。" to "The protection mode changed. Review it in Settings."
        reason == "onboarding_storage_failed" -> "规则写入失败，尚未确认保存。可重试。" to "Writing failed. Saving is unconfirmed. You can retry."
        reason == "onboarding_readback_failed" -> "写入后读回未通过。请核对当前规则。" to "The written rule could not be verified. Check the current rule."
        reason == "onboarding_invalid_rule" -> "请启用有效的个人规则后再保存。" to "Enable a valid personal rule before saving."
        reason == "onboarding_saved_progress_failed" -> "正式规则已保存，引导进度更新失败。下次进入会从保存回执恢复。" to "The rule was saved. Setup progress could not be updated and will recover from the receipt."
        reason == "onboarding_check_unavailable" -> "暂时无法完成管控检查。已保存的规则会保留。" to "Protection checks are unavailable. Saved rules are retained."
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

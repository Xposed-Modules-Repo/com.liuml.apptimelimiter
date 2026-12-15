package com.liuml.apptimelimiter

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.liuml.apptimelimiter.core.ParentAuthBootstrapPolicy
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.liuml.apptimelimiter.security.ControlActivityGuard

/** User-initiated bootstrap; a retained operation preserves the system caller across rotation. */
class ParentAuthBootstrapActivity : FragmentActivity() {
    private val bootstrap by lazy { ViewModelProvider(this)[ParentBootstrapSession::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ControlActivityGuard.admit(this, requireResultCaller = true)) {
            setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_ACCESS_GRANTED, false))
            finish()
            return
        }
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        bootstrap.start(applicationContext, callingPackage, intent.getStringExtra(EXTRA_TARGET_PACKAGE))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                bootstrap.result.collect { granted ->
                    if (granted == null || isFinishing || isDestroyed) return@collect
                    setResult(if (granted) RESULT_OK else RESULT_CANCELED,
                        Intent().putExtra(EXTRA_ACCESS_GRANTED, granted))
                    finish()
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                }
            }
        }
    }

    companion object {
        const val EXTRA_TARGET_PACKAGE = "target_package"
        const val EXTRA_ACCESS_GRANTED = "access_granted"
    }
}

/** Never carries an Activity. Repository construction/grant/diagnostics all wait for readiness on IO. */
internal class ParentBootstrapSession : ViewModel() {
    private var started = false
    private val mutable = MutableStateFlow<Boolean?>(null)
    val result = mutable.asStateFlow()

    fun start(context: Context, caller: String?, requestedPackage: String?) {
        if (started) return
        started = true
        val app = context.applicationContext
        // Reject caller mismatch before startup; Intent extras cannot replace Android's caller.
        if (caller.isNullOrBlank() || caller != requestedPackage || caller == app.packageName) {
            mutable.value = false
            return
        }
        viewModelScope.launch {
            mutable.value = withContext(Dispatchers.IO) {
                runCatching {
                    if (!AuthorityStartup.awaitReady(app)) return@withContext false
                    check(AuthorityStartup.isReady)
                    val repository = RuleRepository(app)
                    val allowed = ParentAuthBootstrapPolicy.isAllowed(caller, requestedPackage,
                        app.packageName, repository.configuredPackages())
                    val granted = allowed && repository.grantRuleAccess(requestedPackage.orEmpty())
                    // Diagnostics failure cannot change an already committed grant's receipt.
                    runCatching {
                        if (repository.getGlobalSettings().diagnosticsEnabled) {
                            DiagnosticsRepository(app).append(
                                level = if (granted) "INFO" else "WARN",
                                packageName = requestedPackage.orEmpty().take(160).ifBlank { app.packageName },
                                event = when {
                                    !allowed -> "RULE_PROVIDER_FOREGROUND_BOOTSTRAP_REJECTED"
                                    granted -> "RULE_PROVIDER_FOREGROUND_BOOTSTRAP_SUCCEEDED"
                                    else -> "RULE_PROVIDER_FOREGROUND_BOOTSTRAP_FAILED"
                                },
                                message = "callerMatches=true, configured=$allowed, granted=$granted")
                        }
                    }
                    granted
                }.getOrDefault(false)
            }
        }
    }
}

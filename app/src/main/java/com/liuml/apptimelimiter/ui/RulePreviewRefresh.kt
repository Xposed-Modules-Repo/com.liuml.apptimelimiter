package com.liuml.apptimelimiter.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.liuml.apptimelimiter.core.awaitRulePreviewBoundary
import kotlinx.coroutines.delay

/** The settings previews share clock notifications, but each uses the boundary of its own rule. */
internal class RulePreviewClock(val lifecycle: Lifecycle) {
    var resumed by mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        private set
    var revision by mutableIntStateOf(0)
        private set

    fun onResume() {
        if (!resumed) revision++
        resumed = true
    }

    fun onPause() {
        resumed = false
    }

    fun onClockChanged() {
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) revision++
    }
}

@Composable
internal fun rememberRulePreviewClock(packageName: String): RulePreviewClock {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val appContext = LocalContext.current.applicationContext
    val clock = remember(lifecycle, appContext, packageName) { RulePreviewClock(lifecycle) }
    DisposableEffect(lifecycle, appContext, clock) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> clock.onResume()
                Lifecycle.Event.ON_PAUSE -> clock.onPause()
                else -> Unit
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = clock.onClockChanged()
        }
        ContextCompat.registerReceiver(appContext, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            appContext.unregisterReceiver(receiver)
        }
    }
    return clock
}

@Composable
internal fun RulePreviewBoundaryEffect(
    clock: RulePreviewClock,
    boundaryMillis: Long?,
    requestKey: Any,
    onBoundary: () -> Unit,
) {
    val onCurrentBoundary by rememberUpdatedState(onBoundary)
    val revision = clock.revision
    val resumed = clock.resumed
    LaunchedEffect(clock, revision, resumed, boundaryMillis, requestKey) {
        if (!resumed || boundaryMillis == null) return@LaunchedEffect
        awaitRulePreviewBoundary(boundaryMillis, System::currentTimeMillis) { delay(it) }
        if (revision == clock.revision && clock.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            onCurrentBoundary()
        }
    }
}

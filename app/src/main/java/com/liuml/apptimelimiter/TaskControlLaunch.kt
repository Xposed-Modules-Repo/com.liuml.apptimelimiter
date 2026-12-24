package com.liuml.apptimelimiter

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.os.Build
import android.os.ResultReceiver
import com.liuml.apptimelimiter.core.TaskControlWindow
import com.liuml.apptimelimiter.core.TaskControlWindowPolicy
import com.liuml.apptimelimiter.ipc.TargetTaskExitBridge

class TaskLimitBlockActivity : LimitBlockActivity()
class TaskFocusBlockActivity : FocusBlockActivity()
class TaskLocalPlanActivity : LocalPlanActivity()
class TaskPreOpenDecisionActivity : PreOpenDecisionActivity()

/** The activity is bound to the source task and can follow its fullscreen/freeform changes. */
internal object TaskControlLaunch {
    const val TASK = "control_origin_task"
    private const val WINDOW = "control_origin_window"
    const val RESPONSE = "control_task_response"
    const val REJECTED = 0
    const val SHOWN = 1
    const val PIN = 2
    const val EXIT = 3
    const val PIN_UNAVAILABLE = 4
    const val REQUEST_CODE = 0x5F00

    fun matches(activity: Activity, firstCreation: Boolean = false): Boolean {
        val window = TargetTaskExitBridge.controlWindow(activity)
        return activity.taskId >= 0 && activity.intent.getIntExtra(TASK, -1) == activity.taskId &&
            TaskControlWindowPolicy.canUseSameTask(window) &&
            (!firstCreation || activity.intent.getStringExtra(WINDOW) != TaskControlWindow.FREEFORM.name ||
                window == TaskControlWindow.FREEFORM)
    }

    @Suppress("DEPRECATION")
    fun receiver(intent: Intent): ResultReceiver? =
        runCatching { intent.getParcelableExtra<ResultReceiver>(RESPONSE) }.getOrNull()

    fun report(intent: Intent, shown: Boolean) {
        receiver(intent)?.send(if (shown) SHOWN else REJECTED, null)
    }

    @Suppress("DEPRECATION")
    fun start(activity: Activity, intent: Intent, component: Class<out Activity>) {
        val window = TargetTaskExitBridge.controlWindow(activity)
        check(TaskControlWindowPolicy.canUseSameTask(window))
        val launch = Intent(intent).apply {
            setClassName(BuildConfig.APPLICATION_ID, component.name)
            flags = Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(TASK, activity.taskId)
            putExtra(WINDOW, window.name)
        }
        val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        } else null
        activity.startActivityForResult(launch, REQUEST_CODE, options)
    }
}

package com.liuml.apptimelimiter.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.window.OnBackInvokedDispatcher

/** Same framing for target dialogs and the independent compatibility Activities. */
object PlanPopup {
    fun configure(window: Window?, colors: TargetUiColors) {
        if (window == null) return
        val metrics = window.decorView.resources.displayMetrics
        @Suppress("DEPRECATION")
        val availableWidth = if (android.os.Build.VERSION.SDK_INT >= 30)
            window.windowManager.currentWindowMetrics.bounds.width() else metrics.widthPixels
        val width = minOf((availableWidth * 0.90f).toInt(), (480 * metrics.density).toInt())
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setGravity(Gravity.CENTER)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(Color.alpha(colors.scrim) / 255f)
        window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    fun show(activity: Activity, content: View, colors: TargetUiColors, onBack: (() -> Unit)? = null): Dialog? {
        if (activity.isFinishing || activity.isDestroyed) return null
        val plan = content as? SessionPlanPanel
        fun handleBack() {
            if (onBack != null) onBack() else plan?.handleBack()
        }
        val dialog = object : Dialog(activity, android.R.style.Theme_Material_Light_Dialog_NoActionBar) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handleBack()
                return true
            }

            @Suppress("DEPRECATION")
            override fun onBackPressed() { handleBack() }
        }
        return runCatching {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setCancelable(false)
            dialog.setContentView(content)
            configure(dialog.window, colors)
            dialog.show()
            if (Build.VERSION.SDK_INT >= 33) {
                dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                ) { handleBack() }
            }
            configure(dialog.window, colors)
            dialog
        }.getOrElse {
            runCatching { dialog.dismiss() }
            null
        }
    }
}

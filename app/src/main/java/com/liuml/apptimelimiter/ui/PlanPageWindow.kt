package com.liuml.apptimelimiter.ui

import android.view.Window
import androidx.core.view.WindowCompat

internal object PlanPageWindow {
    fun configure(window: Window, colors: TargetUiColors) {
        window.statusBarColor = colors.background
        window.navigationBarColor = colors.background
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !colors.isDark
            isAppearanceLightNavigationBars = !colors.isDark
        }
    }
}

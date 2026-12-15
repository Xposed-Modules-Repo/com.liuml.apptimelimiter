package com.liuml.apptimelimiter

import android.app.Application

class TimeStopApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (android.os.Build.VERSION.SDK_INT >= 28 && getProcessName().endsWith(":root_execution")) return
        // On API 27 the worker must skip the same shared-store initialization.
        if (android.os.Build.VERSION.SDK_INT < 28 && runCatching {
                java.io.File("/proc/self/cmdline").readText().substringBefore('\u0000').endsWith(":root_execution")
            }.getOrDefault(false)) return
        HeadlessRootExit.install(this)
        AuthorityStartup.ensureStarted(this)
    }
}

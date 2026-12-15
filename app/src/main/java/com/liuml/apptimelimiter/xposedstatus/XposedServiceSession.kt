package com.liuml.apptimelimiter.xposedstatus

/** A snapshot and its fallback cache belong to the same live service identity. */
internal class XposedServiceSession(private val publish: (XposedFrameworkSnapshot) -> Unit) {
    private var identity: Any? = null
    private var successful: XposedFrameworkSnapshot? = null
    private var revision = 0L

    @Synchronized fun bind(service: Any) {
        identity = service
        successful = null
        publish(XposedFrameworkSnapshot(stale = true, errorMessage = "Xposed service refreshing", revision = ++revision))
    }
    @Synchronized fun isCurrent(service: Any): Boolean = identity === service
    @Synchronized fun accept(service: Any, snapshot: XposedFrameworkSnapshot) {
        if (identity !== service) return
        successful = snapshot.copy(revision = ++revision)
        publish(checkNotNull(successful))
    }
    @Synchronized fun fail(service: Any, error: String) {
        if (identity !== service) return
        publish((successful ?: XposedFrameworkSnapshot()).copy(connected = false, stale = true,
            errorMessage = error, revision = ++revision))
    }
    @Synchronized fun disconnect(service: Any) {
        if (identity !== service) return
        fail(service, "Xposed service disconnected")
        identity = null
    }
}

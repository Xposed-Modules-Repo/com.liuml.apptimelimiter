package com.liuml.apptimelimiter.security

/** The private challenge binds a direct Hook launch to the UID observed at Provider issuance. */
internal object ParentAuthTaskEntryPolicy {
    data class Caller(val packageName: String, val uid: Int)

    fun verifiedCaller(
        frameworkPackage: String?,
        installedUid: Int,
        launchedFromUid: Int,
        managerUid: Int,
        requireLaunchUid: Boolean,
    ): Caller? {
        if (frameworkPackage.isNullOrBlank() || installedUid < 0 || installedUid == managerUid) return null
        if (requireLaunchUid && launchedFromUid < 0) return null
        if (launchedFromUid >= 0 && launchedFromUid != installedUid) return null
        return Caller(frameworkPackage, installedUid)
    }

    fun permitsConsumption(
        issuedTaskCallerUid: Int?,
        targetPackage: String,
        caller: Caller?,
    ): Boolean = if (issuedTaskCallerUid == null) {
        caller == null
    } else {
        issuedTaskCallerUid >= 0 && caller != null && caller.uid == issuedTaskCallerUid && caller.packageName == targetPackage
    }
}

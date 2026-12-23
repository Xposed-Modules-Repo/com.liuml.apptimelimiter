package com.liuml.apptimelimiter.ipc

import android.content.Context
import android.os.Bundle

/** Release has no file reader, fault policy or response interception. */
internal object DailyLaunchTransportQa {
    @Suppress("UNUSED_PARAMETER")
    fun dispatch(
        context: Context,
        scope: () -> DailyLaunchTransportScope?,
        hasCommittedReceipt: (DailyLaunchTransportScope) -> Boolean,
        normalCall: () -> Bundle?,
    ): Bundle? = normalCall()
}

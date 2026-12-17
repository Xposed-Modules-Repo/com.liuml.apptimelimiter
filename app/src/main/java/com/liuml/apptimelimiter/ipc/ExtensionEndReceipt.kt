package com.liuml.apptimelimiter.ipc

import android.os.Bundle
import android.os.ResultReceiver

internal object ExtensionEndReceipt {
    const val REPLY_RECEIVER = "extension_ended_receiver"

    fun create(round: String, reply: ResultReceiver): Bundle = Bundle().apply {
        putString(RuleContract.KEY_EXTENSION_SESSION_ID, round)
        ResultReceiverTransport.put(this, REPLY_RECEIVER, reply)
    }

    fun replyFrom(payload: Bundle?): ResultReceiver? =
        ResultReceiverTransport.read(payload, REPLY_RECEIVER)
}

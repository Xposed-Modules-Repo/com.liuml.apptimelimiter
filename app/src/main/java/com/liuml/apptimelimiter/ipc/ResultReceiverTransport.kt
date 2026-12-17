package com.liuml.apptimelimiter.ipc

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import android.os.ResultReceiver

internal object ResultReceiverTransport {
    fun put(bundle: Bundle, key: String, receiver: ResultReceiver) {
        // Bundle records the runtime class name. Use the framework class while retaining
        // the original Binder callback so a target process can decode it.
        val parcel = Parcel.obtain()
        try {
            receiver.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            bundle.putParcelable(key, ResultReceiver.CREATOR.createFromParcel(parcel))
        } finally {
            parcel.recycle()
        }
    }

    @Suppress("DEPRECATION")
    fun read(bundle: Bundle?, key: String): ResultReceiver? =
        runCatching { bundle?.getParcelable<Parcelable>(key) as? ResultReceiver }.getOrNull()
}

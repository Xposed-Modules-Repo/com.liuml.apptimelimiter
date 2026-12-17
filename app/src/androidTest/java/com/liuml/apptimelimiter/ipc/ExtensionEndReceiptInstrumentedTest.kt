package com.liuml.apptimelimiter.ipc

import android.os.Bundle
import android.os.Parcel
import android.os.ResultReceiver
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.liuml.apptimelimiter.LimitBlockActivity
import com.liuml.apptimelimiter.TaskWarningActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ExtensionEndReceiptInstrumentedTest {
    @Test
    fun warningVisibleReceiptPassesFrameworkCallbackToTarget() {
        val returned = CountDownLatch(1)
        val warningCallback = object : ResultReceiver(null) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                if (resultCode == TaskWarningActivity.CLOCK &&
                    resultData?.getLong(TaskWarningActivity.DEADLINE) == 5_000L
                ) returned.countDown()
            }
        }
        val transport = Parcel.obtain()
        try {
            transport.writeBundle(Bundle().apply {
                ResultReceiverTransport.put(this, TaskWarningActivity.CALLBACK, warningCallback)
            })
            transport.setDataPosition(0)
            val targetPayload = transport.readBundle(ResultReceiver::class.java.classLoader)
            val callback = checkNotNull(ResultReceiverTransport.read(targetPayload, TaskWarningActivity.CALLBACK))
            assertEquals(ResultReceiver::class.java, callback.javaClass)
            callback.send(TaskWarningActivity.CLOCK, Bundle().apply {
                putLong(TaskWarningActivity.DEADLINE, 5_000L)
            })
            check(returned.await(2, TimeUnit.SECONDS))
        } finally {
            transport.recycle()
        }
    }

    @Test
    fun extensionEndRoundTripUsesFrameworkLoaderAndReturnsCooldownDeadline() {
        val returned = CountDownLatch(1)
        var receivedDeadline = 0L
        val managerReply = object : ResultReceiver(null) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                receivedDeadline = resultData?.getLong(LimitBlockActivity.EXTRA_COOLDOWN_ENDS_AT) ?: 0L
                returned.countDown()
            }
        }
        val transport = Parcel.obtain()
        try {
            transport.writeBundle(ExtensionEndReceipt.create("original-round", managerReply))
            transport.setDataPosition(0)
            val targetPayload = checkNotNull(transport.readBundle(ResultReceiver::class.java.classLoader))
            assertEquals("original-round", targetPayload.getString(RuleContract.KEY_EXTENSION_SESSION_ID))
            val reply = checkNotNull(ExtensionEndReceipt.replyFrom(targetPayload))
            assertEquals(ResultReceiver::class.java, reply.javaClass)
            reply.send(0, Bundle().apply {
                putLong(LimitBlockActivity.EXTRA_COOLDOWN_ENDS_AT, 42_000L)
            })
            check(returned.await(2, TimeUnit.SECONDS))
            assertEquals(42_000L, receivedDeadline)
        } finally {
            transport.recycle()
        }
    }
}

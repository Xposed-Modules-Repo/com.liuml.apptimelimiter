package com.liuml.apptimelimiter.xposedstatus

import android.os.Bundle
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.HashMap
import java.util.LinkedHashSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RemoteRuleParcelInstrumentedTest {
    @Suppress("DEPRECATION")
    @Test fun libxposedPutBundleRoundTripPreservesEmptyAndPopulatedJavaSets() {
        val updates = HashMap<String, Any>().apply {
            put("group_ids", remotePreferenceStringSet(emptySet<String>()))
            put("group.one.packages", remotePreferenceStringSet(setOf("one")))
            put("configured_packages", remotePreferenceStringSet(linkedSetOf("one", "two")))
            put("rule.one.version", 41L)
        }
        val outbound = Parcel.obtain()
        val inbound = Parcel.obtain()
        try {
            outbound.writeBundle(Bundle().apply { putSerializable("put", updates) })
            val bytes = outbound.marshall()
            inbound.unmarshall(bytes, 0, bytes.size)
            inbound.setDataPosition(0)
            // Exercise the actual Bundle/Parcel shape with a platform parent. This is not a
            // reproduction of the LSPosed daemon's class loader or acknowledgement behavior.
            val received = checkNotNull(inbound.readBundle(Bundle::class.java.classLoader))
                .getSerializable("put") as Map<*, *>
            listOf("group_ids", "group.one.packages", "configured_packages").forEach { key ->
                assertEquals(LinkedHashSet::class.java, checkNotNull(received[key]).javaClass)
                assertEquals(updates[key], received[key])
            }
            assertEquals(41L, received["rule.one.version"])
            assertFalse(received.containsKey("absent"))
        } finally {
            inbound.recycle()
            outbound.recycle()
        }
    }
}

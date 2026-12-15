package com.liuml.apptimelimiter

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.ipc.RuleAccessBridgeService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The instrumentation process runs inside the target app UID, so a second package cannot be
 * simulated from here: binding from the test context still reports the owner's UID as caller.
 * The bridge must therefore refuse that impersonation attempt. Verifying the positive bootstrap
 * path needs a separate client APK and is intentionally out of scope for this test.
 */
@RunWith(AndroidJUnit4::class)
class RuleProviderAccessInstrumentedTest {
    @Test
    fun prepareDirectPlanFixture() {
        val fixture = InstrumentationRegistry.getArguments().getString("prepareDirectPlanFixture") ?: return
        check(android.os.Build.HARDWARE in setOf("ranchu", "goldfish") && fixture == "dev.timestop.scheduleqa")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(AuthorityStartup.awaitReady(context))
        val repository = com.liuml.apptimelimiter.data.RuleRepository(context)
        check(fixture in repository.configuredPackages())
        check(repository.synchronizeAndVerifyRuleMirror())
        check(repository.grantRuleAccess(fixture))
        val uid = context.packageManager.getApplicationInfo(fixture, 0).uid
        val visibility = android.net.Uri.parse("content://com.liuml.apptimelimiter.rules/visibility")
        assertEquals(
            android.content.pm.PackageManager.PERMISSION_GRANTED,
            context.checkUriPermission(visibility, -1, uid, Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
        assertEquals(
            android.content.pm.PackageManager.PERMISSION_DENIED,
            context.checkUriPermission(visibility, -1, uid, Intent.FLAG_GRANT_WRITE_URI_PERMISSION),
        )
    }

    @Test
    fun bridgeRejectsAPackageThatDoesNotBelongToTheCallerUid() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ownerContext = instrumentation.targetContext
        val clientContext = instrumentation.context
        val clientPackage = clientContext.packageName
        assertFalse(clientPackage == ownerContext.packageName)

        val connected = CountDownLatch(1)
        var bridgeBinder: IBinder? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                bridgeBinder = service
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
        val bound = clientContext.bindService(
            Intent().setClassName(
                ownerContext.packageName,
                RuleAccessBridgeService::class.java.name,
            ),
            connection,
            Context.BIND_AUTO_CREATE,
        )
        try {
            assertTrue(bound)
            assertTrue(connected.await(3L, TimeUnit.SECONDS))
            val request = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                request.writeInterfaceToken(RuleAccessBridgeService.DESCRIPTOR)
                request.writeString(clientPackage)
                assertTrue(
                    bridgeBinder?.transact(
                        RuleAccessBridgeService.TRANSACTION_ENSURE_ACCESS,
                        request,
                        reply,
                        0,
                    ) == true,
                )
                reply.readException()
                assertEquals(0, reply.readInt())
                assertEquals("caller_mismatch", reply.readString())
            } finally {
                request.recycle()
                reply.recycle()
            }
        } finally {
            if (bound) runCatching { clientContext.unbindService(connection) }
        }
    }
}

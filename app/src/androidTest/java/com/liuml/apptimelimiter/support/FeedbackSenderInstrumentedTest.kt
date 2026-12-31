package com.liuml.apptimelimiter.support

import android.content.ContextWrapper
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.util.UUID

class FeedbackSenderInstrumentedTest {
    @Test
    fun evictedAttachmentRequestsRegenerationWithoutLaunchingTheChooser() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val attachment = File(base.cacheDir, "feedback-test-${UUID.randomUUID()}.txt")
        val draft = FeedbackSender.Draft("subject", "body", attachment, 10, "Choose how to share")
        var launched = false
        val context = object : ContextWrapper(base) {
            override fun startActivity(intent: Intent) {
                launched = true
            }
        }

        assertEquals(
            FeedbackSender.ShareLaunchResult.ATTACHMENT_UNAVAILABLE,
            FeedbackSender.share(context, draft),
        )
        assertFalse(launched)
    }
}

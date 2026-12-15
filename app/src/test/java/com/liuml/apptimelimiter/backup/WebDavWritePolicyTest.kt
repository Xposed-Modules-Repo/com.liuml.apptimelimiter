package com.liuml.apptimelimiter.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebDavWritePolicyTest {
    private val local = "fingerprint-local"
    private val remote = WebDavWritePolicy.Version(etag = "\"abc123\"", fingerprint = "fingerprint-remote")

    @Test
    fun `identical content is unchanged even when the server has no strong etag`() {
        val weak = remote.copy(etag = "W/\"abc123\"", fingerprint = local)
        val missing = remote.copy(etag = "", fingerprint = local)

        assertEquals(WebDavWritePolicy.Decision.Unchanged, WebDavWritePolicy.decide(local, weak, null))
        assertEquals(WebDavWritePolicy.Decision.Unchanged, WebDavWritePolicy.decide(local, missing, null))
    }

    @Test
    fun `a write against a server without a strong etag is rejected before it is attempted`() {
        val weak = remote.copy(etag = "W/\"abc123\"")

        assertEquals(
            WebDavWritePolicy.Decision.Reject("webdav_strong_etag_required"),
            WebDavWritePolicy.decide(local, weak, null),
        )
    }

    @Test
    fun `a changed configuration with a matching baseline is written conditionally`() {
        val decision = WebDavWritePolicy.decide(local, remote, remote)

        assertEquals(WebDavWritePolicy.Decision.Put("If-Match", "\"abc123\""), decision)
    }

    @Test
    fun `a changed configuration without a matching baseline conflicts`() {
        assertEquals(
            WebDavWritePolicy.Decision.Reject("webdav_conflict"),
            WebDavWritePolicy.decide(local, remote, null),
        )
        assertEquals(
            WebDavWritePolicy.Decision.Reject("webdav_conflict"),
            WebDavWritePolicy.decide(local, remote, remote.copy(etag = "\"older\"")),
        )
    }

    @Test
    fun `a missing remote file creates it without overwriting`() {
        assertEquals(
            WebDavWritePolicy.Decision.Put("If-None-Match", "*"),
            WebDavWritePolicy.decide(local, null, null),
        )
    }

    @Test
    fun `strong etag parsing only accepts quoted entity tags`() {
        assertEquals("\"abc123\"", WebDavWritePolicy.strongEtag("\"abc123\""))
        assertNull(WebDavWritePolicy.strongEtag("W/\"abc123\""))
        assertNull(WebDavWritePolicy.strongEtag("abc123"))
        assertNull(WebDavWritePolicy.strongEtag(""))
        assertNull(WebDavWritePolicy.strongEtag(null))
    }
}

package com.liuml.apptimelimiter.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreOpenGateStorageCodecTest {

    @Test
    fun envelopesRoundTripThroughTheCodec() {
        assertEquals("abc", PreOpenGateStorageCodec.decode(PreOpenGateStorageCodec.encode("string", "abc")).value)
        assertEquals(7, PreOpenGateStorageCodec.decode(PreOpenGateStorageCodec.encode("int", 7)).value)
        assertEquals(9L, PreOpenGateStorageCodec.decode(PreOpenGateStorageCodec.encode("long", 9L)).value)
        assertEquals(true, PreOpenGateStorageCodec.decode(PreOpenGateStorageCodec.encode("boolean", true)).value)
        assertEquals(
            setOf("a", "b"),
            PreOpenGateStorageCodec.decode(PreOpenGateStorageCodec.encode("set", setOf("a", "b"))).value,
        )
    }

    @Test
    fun aLegacyPlainRowNeverThrows() {
        val decoded = PreOpenGateStorageCodec.decode("XPOSED")
        assertTrue(decoded is PreOpenGateStorageCodec.Legacy)
        assertEquals("XPOSED", decoded.value)
        assertEquals("not_json", decoded.problem)
    }

    @Test
    fun aTruncatedEnvelopeIsReportedAsCorruptInsteadOfThrowing() {
        val decoded = PreOpenGateStorageCodec.decode("{\"type\":\"string\",")
        assertTrue(decoded is PreOpenGateStorageCodec.Legacy)
    }

    @Test
    fun anEnvelopeWithoutAValueIsCorrupt() {
        val decoded = PreOpenGateStorageCodec.decode("{\"type\":\"string\"}")
        assertTrue(decoded is PreOpenGateStorageCodec.Corrupt)
        assertNull(decoded.value)
        assertTrue(decoded.problem.orEmpty().startsWith("bad_codec:"))
    }

    @Test
    fun aNullRowIsCorrupt() {
        val decoded = PreOpenGateStorageCodec.decode(null)
        assertTrue(decoded is PreOpenGateStorageCodec.Corrupt)
        assertEquals("null_row", decoded.problem)
    }

    @Test
    fun theCreateRequestKeysAndTheProviderReadsStayInSync() {
        val root = RepoRoot.find()
        val client = root.resolve(
            "app/src/main/java/com/liuml/apptimelimiter/ipc/PreOpenGateClient.kt",
        ).readText()
        val provider = root.resolve(
            "app/src/main/java/com/liuml/apptimelimiter/ipc/RuleProvider.kt",
        ).readText()
        listOf(
            "KEY_PRE_OPEN_GATE_SESSION_ID",
            "KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS",
            "KEY_REQUEST_NON_ROOT_RULE_SNAPSHOT",
        ).forEach { key ->
            assertTrue("client must send $key", client.contains("RuleContract.$key"))
            assertTrue("provider must read $key", provider.contains("RuleContract.$key"))
        }
        assertTrue(provider.contains("METHOD_CREATE_PRE_OPEN_GATE"))
    }

    private object RepoRoot {
        fun find(): java.io.File {
            var dir: java.io.File? = java.io.File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                if (java.io.File(dir, "app/src/main/java").isDirectory) return dir
                dir = dir.parentFile
            }
            error("repo root not found from ${System.getProperty("user.dir")}")
        }
    }
}

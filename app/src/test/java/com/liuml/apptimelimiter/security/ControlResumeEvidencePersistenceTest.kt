package com.liuml.apptimelimiter.security

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class ControlResumeEvidencePersistenceTest {
    private class MemoryPreferences {
        val values = mutableMapOf<String, String>()
        var commitSucceeds = true
        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getAll" -> values.toMap()
                "contains" -> values.containsKey(args!![0])
                "getString" -> values[args!![0]] ?: args[1]
                "edit" -> editor()
                else -> error("Unexpected preference call ${method.name}")
            }
        } as SharedPreferences
        private fun editor(): SharedPreferences.Editor {
            val updates = mutableMapOf<String, String?>()
            return Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
                when (method.name) {
                    "putString" -> { updates[args!![0] as String] = args[1] as String?; proxy }
                    "remove" -> { updates[args!![0] as String] = null; proxy }
                    "commit" -> {
                        updates.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                        commitSucceeds
                    }
                    else -> error("Unexpected editor call ${method.name}")
                }
            } as SharedPreferences.Editor
        }
    }
    @Test fun previousBootRecordsDoNotConsumeNewBootCapacity() {
        val memory = MemoryPreferences()
        val old = ControlResumeEvidence(memory.prefs, 1) { true }
        repeat(128) { assertNotNull(old.register("session", "test.app$it", 10001, it + 1, 0)) }
        val current = ControlResumeEvidence(memory.prefs, 2) { true }
        assertNotNull(current.register("new", "test.new", 10002, 200, 0))
        assertEquals(setOf("test.new"), memory.values.keys)
    }
    @Test fun fullCurrentBootNeverEvictsLiveCapabilities() {
        val memory = MemoryPreferences()
        val store = ControlResumeEvidence(memory.prefs, 1) { true }
        val first = store.register("session", "test.first", 10001, 1, 0)!!
        repeat(127) { store.register("session", "test.app$it", 10001, it + 2, 0) }
        assertNull(store.register("new", "test.new", 10002, 200, 0))
        assertTrue(store.matches("session", "test.first", 10001, 1, first))
    }
    @Test fun confirmedDeadProcessIsReclaimedAndItsCapabilityCannotReplay() {
        val memory = MemoryPreferences()
        var dead = false
        val store = ControlResumeEvidence(memory.prefs, 1) { pid -> pid != 1 || !dead }
        val old = store.register("session", "test.old", 10001, 1, 0)!!
        repeat(127) { store.register("session", "test.app$it", 10001, it + 2, 0) }
        dead = true
        assertNotNull(store.register("new", "test.new", 10002, 200, 0))
        assertFalse(store.matches("session", "test.old", 10001, 1, old))
    }
    @Test fun failedPruneCannotPublishAnyCapabilityOrAuthorizeAnOldOne() {
        val memory = MemoryPreferences()
        val store = ControlResumeEvidence(memory.prefs, 1) { true }
        val first = store.register("session", "test.first", 10001, 1, 0)!!
        memory.values["test.bad"] = "invalid"
        memory.commitSucceeds = false
        assertNull(store.register("new", "test.new", 10002, 200, 0))
        assertFalse(store.matches("session", "test.first", 10001, 1, first))
    }
    @Test fun repeatedRegistrationPreservesCapabilityAndIdentityChangesRotateIt() {
        val memory = MemoryPreferences()
        val store = ControlResumeEvidence(memory.prefs, 1) { true }
        val first = store.register("session", "test.first", 10001, 1, 0)!!
        assertEquals(first, store.register("session", "test.first", 10001, 1, 10))
        val next = store.register("next", "test.first", 10001, 2, 20)!!
        assertNotEquals(first, next)
        assertFalse(store.matches("session", "test.first", 10001, 1, first))
        assertTrue(store.matches("next", "test.first", 10001, 2, next))
    }
}

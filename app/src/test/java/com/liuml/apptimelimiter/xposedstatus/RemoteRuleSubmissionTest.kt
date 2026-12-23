package com.liuml.apptimelimiter.xposedstatus

import android.content.SharedPreferences
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.ObjectStreamClass
import java.lang.reflect.Proxy
import java.util.HashMap
import java.util.LinkedHashSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteRuleSubmissionTest {
    @Test fun editorReceivesJavaSetsAndKeepsAnExplicitEmptyKey() {
        val editor = RecordingEditor()
        val mutableInput = linkedSetOf("one")
        replaceRemoteRulePreferences(editor.instance, mapOf(
            "group_ids" to emptySet<String>(),
            "group.one.packages" to mutableInput,
            "configured_packages" to linkedSetOf<Any>("one", 4, "two", "one"),
            "only_non_strings" to setOf(4),
            "rule.version" to 27L,
            "enabled" to true,
            "mode" to "XPOSED",
            "deleted" to null,
        ))
        mutableInput.add("later")

        assertEquals(listOf("clear", "commit"), editor.transactions)
        listOf("group_ids", "group.one.packages", "configured_packages", "only_non_strings").forEach {
            assertEquals(LinkedHashSet::class.java, editor.values.getValue(it)!!.javaClass)
        }
        assertEquals(emptySet<String>(), editor.values["group_ids"])
        assertEquals(setOf("one"), editor.values["group.one.packages"])
        assertEquals(setOf("one", "two"), editor.values["configured_packages"])
        assertEquals(emptySet<String>(), editor.values["only_non_strings"])
        assertEquals(27L, editor.values["rule.version"])
        assertEquals(true, editor.values["enabled"])
        assertEquals("XPOSED", editor.values["mode"])
        assertEquals(listOf("deleted"), editor.removals)
        assertFalse(editor.values.containsKey("absent"))
    }

    @Test fun returnedTrueReportsClientSubmissionWithUnverifiedReadback() {
        val diagnostic = submit(RecordingEditor())
        assertEquals("INFO", diagnostic.level)
        assertEquals("XPOSED_REMOTE_RULES_SUBMITTED", diagnostic.event)
        assertEquals("1:41", diagnostic.stateSignature)
        assertTrue("entries=1" in diagnostic.message)
        assertTrue("rulesetGeneration=41" in diagnostic.message)
        assertTrue("clientCommit=true" in diagnostic.message)
        assertTrue("remoteReadback=unverified" in diagnostic.message)
    }

    @Test fun serializedMapNeedsNoKotlinCollectionClasses() {
        val values = HashMap<String, Any>().apply {
            put("group_ids", remotePreferenceStringSet(emptySet<String>()))
            put("configured_packages", remotePreferenceStringSet(setOf("one", "two")))
            put("rule.one.version", 41L)
        }
        val bytes = ByteArrayOutputStream().also { output ->
            ObjectOutputStream(output).use { it.writeObject(values) }
        }.toByteArray()
        val decoded = object : ObjectInputStream(ByteArrayInputStream(bytes)) {
            override fun resolveClass(descriptor: ObjectStreamClass): Class<*> {
                if (descriptor.name.startsWith("kotlin.")) throw ClassNotFoundException(descriptor.name)
                return super.resolveClass(descriptor)
            }
        }.use { it.readObject() as Map<*, *> }
        assertEquals(values, decoded)
        assertEquals(LinkedHashSet::class.java, checkNotNull(decoded["group_ids"]).javaClass)
    }

    @Test fun falseCommitRemainsFailure() {
        val diagnostic = submit(RecordingEditor(commit = { false }))
        assertEquals("ERROR", diagnostic.level)
        assertEquals("XPOSED_REMOTE_RULES_SYNC_FAILED", diagnostic.event)
        assertEquals("Remote preferences commit failed", diagnostic.message)
    }

    @Test fun thrownCommitRemainsFailure() {
        val diagnostic = submit(RecordingEditor(commit = { throw IllegalStateException("service gone") }))
        assertEquals("ERROR", diagnostic.level)
        assertEquals("XPOSED_REMOTE_RULES_SYNC_FAILED", diagnostic.event)
        assertEquals("service gone", diagnostic.message)
    }

    private fun submit(editor: RecordingEditor) = runCatching {
        replaceRemoteRulePreferences(editor.instance, mapOf("group_ids" to emptySet<String>()))
        RemoteRuleSubmission(entries = 1, rulesetGeneration = 41L)
    }.toRemoteRuleSubmissionDiagnostic { it.message.orEmpty() }

    private class RecordingEditor(commit: () -> Boolean = { true }) {
        val values = linkedMapOf<String, Any?>()
        val removals = mutableListOf<String>()
        val transactions = mutableListOf<String>()
        val instance = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java),
        ) { proxy, method, arguments ->
            when (method.name) {
                "clear" -> proxy.also { transactions += "clear" }
                "commit" -> commit().also { transactions += "commit" }
                "remove" -> proxy.also { removals += arguments!![0] as String }
                "putStringSet", "putLong", "putBoolean", "putString" -> proxy.also {
                    values[arguments!![0] as String] = arguments[1]
                }
                else -> error("Unexpected editor operation: ${method.name}")
            }
        } as SharedPreferences.Editor
    }
}

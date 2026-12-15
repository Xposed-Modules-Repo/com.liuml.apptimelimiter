package com.liuml.apptimelimiter.ipc

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the Bundle contract between the manager (writer) and the panels (readers).
 *
 * `Bundle` keeps the concrete collection type: `putStringArrayList` is invisible to `getStringArray`
 * (the reader silently gets `null`, not an exception), so a mismatched pair degrades into "no data"
 * rather than a crash. That already happened once — the restriction page read the structured usage
 * rows with `getStringArray` and always fell back to recomputing them locally, throwing away the
 * sentences the manager had finished. This scan compares the accessor used on both ends for every
 * `RuleContract.KEY_*`, so the same drift cannot come back unnoticed.
 */
class GateBundleContractTest {
    private val scopedRoots = listOf("src/main/java", "app/src/main/java")

    private val putPattern = Regex("""put([A-Za-z]+)\(\s*RuleContract\.(KEY_[A-Z0-9_]+)""")
    private val getPattern = Regex("""get([A-Za-z]+)\(\s*RuleContract\.(KEY_[A-Z0-9_]+)""")

    /** Accessor names whose storage types are compatible; everything else must match exactly. */
    private val equivalents = mapOf(
        "String" to setOf("String"),
        "CharSequence" to setOf("String", "CharSequence"),
        "StringArray" to setOf("StringArray"),
        "StringArrayList" to setOf("StringArrayList"),
        "IntArray" to setOf("IntArray"),
        "LongArray" to setOf("LongArray"),
        "BooleanArray" to setOf("BooleanArray"),
    )

    private fun sourceRoot(): File = scopedRoots.map { File(it) }.firstOrNull { it.isDirectory }
        ?: error("cannot locate src/main/java from ${File(".").absolutePath}")

    private fun sources(root: File): List<File> =
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()

    private fun family(accessor: String): String = accessor

    private fun compatible(put: String, get: String): Boolean {
        if (put == get) return true
        val accepted = equivalents[put] ?: return false
        return get in accepted
    }

    @Test
    fun everyRewrittenBundleKeyUsesMatchingAccessors() {
        val root = sourceRoot()
        val writers = mutableMapOf<String, MutableSet<String>>()
        val readers = mutableMapOf<String, MutableSet<String>>()
        val places = mutableMapOf<String, String>()

        sources(root).forEach { file ->
            file.readLines().withIndex().forEach { (index, line) ->
                putPattern.findAll(line).forEach { match ->
                    writers.getOrPut(match.groupValues[2]) { mutableSetOf() } += family(match.groupValues[1])
                    places.putIfAbsent("put:${match.groupValues[2]}", "${file.path}:${index + 1}")
                }
                getPattern.findAll(line).forEach { match ->
                    readers.getOrPut(match.groupValues[2]) { mutableSetOf() } += family(match.groupValues[1])
                    places.putIfAbsent("get:${match.groupValues[2]}", "${file.path}:${index + 1}")
                }
            }
        }

        assertTrue("expected the contract scan to see some keys", writers.isNotEmpty() && readers.isNotEmpty())

        val mismatches = (writers.keys intersect readers.keys).flatMap { key ->
            val putTypes = writers.getValue(key)
            val getTypes = readers.getValue(key)
            val bad = putTypes.flatMap { put -> getTypes.filterNot { compatible(put, it) }.map { put to it } }
            bad.map { (put, get) ->
                "$key written with put$put (${places["put:$key"]}) but read with get$get (${places["get:$key"]})"
            }
        }

        assertTrue("Bundle accessor mismatch — the reader would silently see null: $mismatches", mismatches.isEmpty())
    }

    @Test
    fun structuredUsageRowsUseTheArrayListAccessorsOnBothEnds() {
        val root = sourceRoot()
        val text = root.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }
            .joinToString("\n") { it.readText() }

        listOf("KEY_GATE_USAGE_LABEL_KEYS", "KEY_GATE_USAGE_ARGS").forEach { key ->
            assertTrue(
                "$key must be written with putStringArrayList",
                Regex("""putStringArrayList\(\s*RuleContract\.$key""").containsMatchIn(text),
            )
            assertTrue(
                "$key must be read with getStringArrayList",
                Regex("""getStringArrayList\(\s*RuleContract\.$key""").containsMatchIn(text),
            )
            assertFalse(
                "$key must not be read with getStringArray",
                Regex("""getStringArray\(\s*RuleContract\.$key""").containsMatchIn(text),
            )
        }
    }
}

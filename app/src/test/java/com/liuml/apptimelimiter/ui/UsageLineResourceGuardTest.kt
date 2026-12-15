package com.liuml.apptimelimiter.ui

import com.liuml.apptimelimiter.core.SessionPlanUsagePolicy
import com.liuml.apptimelimiter.core.SimulationField
import com.liuml.apptimelimiter.core.UsageLine
import com.liuml.apptimelimiter.ipc.RuleContract
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Drift guard: core owns the keys, the UI owns the wording, and nothing forces the two to agree at
 * compile time. This test fails the build when a key is added or renamed in core without the
 * matching string in `res/values` / `res/values-zh`, so translations cannot silently fall back.
 */
class UsageLineResourceGuardTest {
    private val usageKeys: Set<String> = buildSet {
        SessionPlanUsagePolicy::class.java.declaredFields
            .filter { it.name.startsWith("KEY_") && it.type == String::class.java }
            .forEach { add(it.get(null) as String) }
        add(UsageLine.KEY_UNAVAILABLE)
    }

    private val simulationKeys: Set<String> =
        SimulationField.entries.mapTo(LinkedHashSet()) { it.labelKey }

    /** Keys core emits as a settled fact; they are never a failed read, so they need no `_missing`. */
    private val keysThatAreNeverMissing: Set<String> = setOf(SessionPlanUsagePolicy.KEY_NO_ALLOWANCE)

    @Test
    fun coreStillExposesTheKeysTheGuardCovers() {
        // If core grows a key, this count changes and the guard below starts covering it too.
        assertTrue("expected at least 10 usage keys, got $usageKeys", usageKeys.size >= 10)
        assertTrue(
            "expected the 6 simulation field keys, got $simulationKeys",
            simulationKeys.size == 6,
        )
    }

    @Test
    fun everyUsageKeyHasWordingAndAMissingVariant() {
        for (locale in listOf("values", "values-zh")) {
            val names = stringNames(locale)
            for (key in usageKeys) {
                assertTrue("$locale/strings.xml is missing <string name=\"$key\">", key in names)
                if (key in keysThatAreNeverMissing) {
                    assertFalse(
                        "$key is a settled fact, so a \"${key}_missing\" variant would claim a failed read",
                        UsageLineText.missingKey(key) in names,
                    )
                    continue
                }
                val missing = UsageLineText.missingKey(key)
                assertTrue(
                    "$locale/strings.xml is missing <string name=\"$missing\"> " +
                        "(a missing measurement must say so instead of rendering blank)",
                    missing in names,
                )
                assertTrue(
                    "UsageLineText has no resource mapping for $missing — add it to stringId()",
                    UsageLineText.stringId(missing) != 0,
                )
            }
        }
    }

    /**
     * REV-C1: "data unavailable" must never be phrased as "nothing is limited". On a page that lets
     * the app through, the second reading is a fail-open claim about a value nobody could read.
     */
    @Test
    fun unavailableWordingNeverClaimsThatNothingIsLimited() {
        val failOpenPhrases = listOf("no allowance", "nothing is limited", "没有生效", "没有限制", "无限制")
        for (locale in listOf("values", "values-zh")) {
            val strings = stringValues(locale)
            for (key in listOf("usage_line_unavailable", "usage_line_unavailable_missing")) {
                val text = strings[key] ?: error("$locale/strings.xml is missing $key")
                for (phrase in failOpenPhrases) {
                    assertFalse(
                        "$locale/$key must not say \"$phrase\" — it reports a failed read: $text",
                        text.contains(phrase, ignoreCase = true),
                    )
                }
                assertTrue(
                    "$locale/$key must actually say the data is unavailable: $text",
                    text.contains("unavailable", ignoreCase = true) || text.contains("不可用"),
                )
            }
            val noAllowance = strings["usage_line_no_allowance"]
                ?: error("$locale/strings.xml is missing usage_line_no_allowance")
            assertTrue(
                "$locale/usage_line_no_allowance must state the fact, not the failure: $noAllowance",
                noAllowance.contains("no allowance", ignoreCase = true) || noAllowance.contains("没有生效"),
            )
            assertNotEquals(
                "$locale: the settled fact and the failed read must never share wording",
                strings["usage_line_unavailable"],
                noAllowance,
            )
        }
    }

    @Test
    fun everySimulationKeyHasWording() {
        for (locale in listOf("values", "values-zh")) {
            val names = stringNames(locale)
            for (key in simulationKeys) {
                assertTrue("$locale/strings.xml is missing <string name=\"$key\">", key in names)
            }
        }
    }

    @Test
    fun everyUsageStringInXmlIsMappedByTheUi() {
        // The reverse direction: a string added to XML but forgotten in UsageLineText.stringId()
        // would render as a bare key on screen.
        for (locale in listOf("values", "values-zh")) {
            val usage = stringNames(locale).filter { it.startsWith("usage_line_") }
            val unmapped = usage.filter { UsageLineText.stringId(it) == 0 }
            assertTrue("$locale: strings without a UsageLineText mapping: $unmapped", unmapped.isEmpty())
        }
    }

    /**
     * The provider appends two rows of its own to the structured list. Nothing in `core` owns those
     * keys, so they need this explicit pin: if `ipc` renames them, the decision page starts printing
     * `usage_line_gate_*` verbatim and only a device would notice.
     */
    @Test
    fun gateOnlyRowsFromTheProviderHaveWordingAndMappings() {
        // The UI keeps literals so `ui` stays independent of `ipc`; this pins them together.
        assertTrue(
            "ui/UsageLineText.KEY_GATE_SUCCESS drifted from ipc/RuleContract",
            UsageLineText.KEY_GATE_SUCCESS == RuleContract.USAGE_LINE_GATE_SUCCESS,
        )
        assertTrue(
            "ui/UsageLineText.KEY_GATE_WAIT drifted from ipc/RuleContract",
            UsageLineText.KEY_GATE_WAIT == RuleContract.USAGE_LINE_GATE_WAIT,
        )
        val gateKeys = listOf(RuleContract.USAGE_LINE_GATE_SUCCESS, RuleContract.USAGE_LINE_GATE_WAIT)
        for (locale in listOf("values", "values-zh")) {
            val names = stringNames(locale)
            for (key in gateKeys) {
                assertTrue("$locale/strings.xml is missing <string name=\"$key\">", key in names)
            }
        }
        for (key in gateKeys) {
            assertTrue("UsageLineText has no mapping for $key", UsageLineText.stringId(key) != 0)
        }
    }

    private fun stringNames(locale: String): Set<String> {
        val document = localeDocument(locale)
        val nodes = document.getElementsByTagName("string")
        return (0 until nodes.length)
            .mapNotNull { (nodes.item(it) as? Element)?.getAttribute("name")?.takeIf(String::isNotBlank) }
            .toSet()
    }

    /** The rendered wording per key, so the guard can also pin what a row actually says. */
    private fun stringValues(locale: String): Map<String, String> {
        val nodes = localeDocument(locale).getElementsByTagName("string")
        return (0 until nodes.length).mapNotNull { index ->
            val element = nodes.item(index) as? Element ?: return@mapNotNull null
            val name = element.getAttribute("name").takeIf(String::isNotBlank) ?: return@mapNotNull null
            name to element.textContent.orEmpty().trim()
        }.toMap()
    }

    private fun localeDocument(locale: String) = run {
        val file = listOf(
            File("src/main/res/$locale/strings.xml"),
            File("app/src/main/res/$locale/strings.xml"),
        ).firstOrNull { it.exists() }
            ?: error("cannot locate res/$locale/strings.xml from ${File(".").absolutePath}")
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
    }
}

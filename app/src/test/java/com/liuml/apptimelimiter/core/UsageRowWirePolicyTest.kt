package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The decision page must survive every shape a ticket can arrive in. A shifted row would attach
 * the wrong number to the wrong sentence, so anything inconsistent collapses to an empty list.
 */
class UsageRowWirePolicyTest {

    private val rows = listOf(
        UsageLine("usage_line_daily_remaining", listOf("1 小时 20 分钟")),
        UsageLine("usage_line_daily_used", listOf("10 分钟"), UsageEmphasis.WARNING, depleted = true),
        UsageLine("usage_line_gate_wait", emptyList(), UsageEmphasis.MISSING),
    )

    @Test
    fun everyRowRoundTripsInOrder() {
        val encoded = UsageRowWirePolicy.encode(rows)!!

        assertEquals(rows, decode(encoded))
    }

    @Test
    fun emphasisDepletionAndArgumentCountsSurviveTheWireUnchanged() {
        val mixed = listOf(
            UsageLine("usage_line_daily_remaining", listOf("1 小时")),
            UsageLine("usage_line_daily_used", listOf("10 分钟"), UsageEmphasis.WARNING, depleted = true),
            UsageLine("usage_line_gate_success", listOf("3"), UsageEmphasis.NORMAL),
            UsageLine("usage_line_gate_wait", emptyList(), UsageEmphasis.MISSING),
        )
        val encoded = UsageRowWirePolicy.encode(mixed)!!

        assertEquals(listOf(1, 1, 1, 0), encoded.argCounts)
        assertEquals(
            listOf(
                UsageEmphasis.NORMAL.ordinal,
                UsageEmphasis.WARNING.ordinal,
                UsageEmphasis.NORMAL.ordinal,
                UsageEmphasis.MISSING.ordinal,
            ),
            encoded.emphasis,
        )
        assertEquals(listOf(false, true, false, false), encoded.depleted)
        assertEquals(mixed, decode(encoded))
    }

    @Test
    fun aRaggedArgumentListIsDroppedInsteadOfShifted() {
        val encoded = UsageRowWirePolicy.encode(rows)!!

        val decoded = UsageRowWirePolicy.decode(
            labelKeys = encoded.labelKeys,
            args = encoded.args + "extra",
            argCounts = encoded.argCounts.toIntArray(),
            emphasis = encoded.emphasis.toIntArray(),
            depleted = encoded.depleted.toBooleanArray(),
        )

        assertTrue("two args for one declared slot must not shift", decoded.isEmpty())
    }

    @Test
    fun disagreeingArrayLengthsAreDropped() {
        val encoded = UsageRowWirePolicy.encode(rows)!!

        val decoded = UsageRowWirePolicy.decode(
            labelKeys = encoded.labelKeys,
            args = encoded.args,
            argCounts = encoded.argCounts.dropLast(1).toIntArray(),
            emphasis = encoded.emphasis.toIntArray(),
            depleted = encoded.depleted.toBooleanArray(),
        )

        assertTrue(decoded.isEmpty())
    }

    @Test
    fun missingArraysAreDropped() {
        assertTrue(UsageRowWirePolicy.decode(null, emptyList(), null, null, null).isEmpty())
        assertTrue(UsageRowWirePolicy.decode(listOf("a"), emptyList(), null, intArrayOf(0), booleanArrayOf(false)).isEmpty())
    }

    @Test
    fun anUnknownEmphasisOrdinalDropsOnlyThatRow() {
        val decoded = UsageRowWirePolicy.decode(
            labelKeys = listOf("usage_line_daily_used", "usage_line_daily_remaining"),
            args = listOf("1", "2"),
            argCounts = intArrayOf(1, 1),
            emphasis = intArrayOf(99, UsageEmphasis.NORMAL.ordinal),
            depleted = booleanArrayOf(false, false),
        )

        assertEquals(listOf(UsageLine("usage_line_daily_remaining", listOf("2"))), decoded)
    }

    @Test
    fun aBlankKeyOrTooManyArgumentsCannotBeEncoded() {
        assertNull(UsageRowWirePolicy.encode(listOf(UsageLine(" "))))
        assertNull(
            UsageRowWirePolicy.encode(
                listOf(UsageLine("usage_line_daily_used", List(UsageRowWirePolicy.MAX_ARGS_PER_ROW + 1) { "x" })),
            ),
        )
        assertNull(UsageRowWirePolicy.encode(emptyList()))
    }

    private fun decode(encoded: UsageRowWirePolicy.Encoded): List<UsageLine> = UsageRowWirePolicy.decode(
        labelKeys = encoded.labelKeys,
        args = encoded.args,
        argCounts = encoded.argCounts.toIntArray(),
        emphasis = encoded.emphasis.toIntArray(),
        depleted = encoded.depleted.toBooleanArray(),
    )

    @Test
    fun finishedTextSurvivesTheWireWithItsFlags() {
        val encoded = UsageRowWirePolicy.encodeText(rows) { line ->
            when (line.labelKey) {
                "usage_line_daily_remaining" -> "今日剩余 1 小时 20 分钟"
                "usage_line_daily_used" -> "Successful entries today: 10 分钟"
                else -> "用量暂不可读"
            }
        }
        assertTrue("every row has a sentence here", encoded != null)
        val decoded = UsageRowWirePolicy.decodeText(
            texts = encoded!!.texts,
            emphasis = encoded.emphasis.toIntArray(),
            depleted = encoded.depleted.toBooleanArray(),
            missing = encoded.missing.toBooleanArray(),
        )

        assertEquals("今日剩余 1 小时 20 分钟", decoded[0].text)
        assertEquals(UsageEmphasis.NORMAL, decoded[0].emphasis)
        assertEquals("Successful entries today: 10 分钟", decoded[1].text)
        assertTrue("a depleted row stays depleted", decoded[1].depleted)
        assertEquals(UsageEmphasis.WARNING, decoded[1].emphasis)
        assertEquals("用量暂不可读", decoded[2].text)
        assertEquals("a missing row stays missing", UsageEmphasis.MISSING, decoded[2].emphasis)
        assertTrue("the text channel never invents a depletion flag", !decoded[0].depleted)
    }

    @Test
    fun aBlankSentenceOrRaggedArraysCannotCrossTheWire() {
        assertTrue(
            "an unformatted row must drop the set rather than render a blank line",
            UsageRowWirePolicy.encodeText(rows) { "" } == null,
        )
        val decoded = UsageRowWirePolicy.decodeText(
            texts = listOf("a", "b"),
            emphasis = intArrayOf(0),
            depleted = booleanArrayOf(false, false),
            missing = booleanArrayOf(false, false),
        )
        assertTrue("length mismatches yield no rows at all", decoded.isEmpty())
    }
}

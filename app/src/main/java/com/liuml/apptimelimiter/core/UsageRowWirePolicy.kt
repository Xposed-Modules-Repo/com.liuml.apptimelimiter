package com.liuml.apptimelimiter.core

/**
 * Wire format for usage rows crossing the rule channel.
 *
 * The decision page renders the same rows whether they came from a provider in this process or a
 * future one over the binder, so the encoding is pure data: resource keys, a flattened argument
 * list with per-row counts, and one emphasis ordinal plus one depletion flag per row. No model
 * object is serialized, and nothing here knows a locale.
 */
object UsageRowWirePolicy {

    /** No row needs more placeholders than this; a longer row is dropped, never truncated. */
    const val MAX_ARGS_PER_ROW = 8

    data class Encoded(
        val labelKeys: List<String>,
        val args: List<String>,
        val argCounts: List<Int>,
        val emphasis: List<Int>,
        val depleted: List<Boolean>,
    )

    /**
     * A finished sentence plus its styling flags.
     *
     * The target process renders panels with the *manager's* resource ids inside the module APK,
     * which do not exist in the target's `Resources`. Formatting must therefore happen in the
     * manager process; the wire only carries text from then on.
     */
    data class TextRow(
        val text: String,
        val emphasis: UsageEmphasis,
        val depleted: Boolean,
        val missing: Boolean,
    )

    data class EncodedText(
        val texts: List<String>,
        val emphasis: List<Int>,
        val depleted: List<Boolean>,
        val missing: List<Boolean>,
    )

    /** Formats every row up front; a blank result drops the whole set rather than one row. */
    fun encodeText(rows: List<UsageLine>, textOf: (UsageLine) -> String): EncodedText? {
        if (rows.isEmpty()) return null
        val texts = rows.map { row -> runCatching { textOf(row) }.getOrDefault("") }
        if (texts.any { it.isBlank() }) return null
        return EncodedText(
            texts = texts,
            emphasis = rows.map { it.emphasis.ordinal },
            depleted = rows.map { it.depleted },
            missing = rows.map { it.isMissing },
        )
    }

    /** Decodes finished rows; any length disagreement yields an empty list. */
    fun decodeText(
        texts: List<String>?,
        emphasis: IntArray?,
        depleted: BooleanArray?,
        missing: BooleanArray?,
    ): List<TextRow> {
        if (texts.isNullOrEmpty()) return emptyList()
        if (emphasis == null || depleted == null || missing == null) return emptyList()
        if (emphasis.size != texts.size || depleted.size != texts.size || missing.size != texts.size) {
            return emptyList()
        }
        return texts.mapIndexedNotNull { index, text ->
            val mode = UsageEmphasis.entries.getOrNull(emphasis[index]) ?: return@mapIndexedNotNull null
            if (text.isBlank()) return@mapIndexedNotNull null
            TextRow(text = text, emphasis = mode, depleted = depleted[index], missing = missing[index])
        }
    }

    /**
     * Returns `null` when any row cannot be expressed (blank key, too many arguments). A shortened
     * list would attach the wrong number to the wrong sentence, so the whole set is dropped.
     */
    fun encode(rows: List<UsageLine>): Encoded? {
        if (rows.isEmpty()) return null
        if (rows.any { it.labelKey.isBlank() || it.args.size > MAX_ARGS_PER_ROW }) return null
        return Encoded(
            labelKeys = rows.map { it.labelKey },
            args = rows.flatMap { it.args },
            argCounts = rows.map { it.args.size },
            emphasis = rows.map { it.emphasis.ordinal },
            depleted = rows.map { it.depleted },
        )
    }

    /**
     * Decodes a ticket. Any inconsistency — missing arrays, disagreeing lengths, an argument total
     * that does not match the counts, a negative or oversized count — yields an empty list.
     */
    fun decode(
        labelKeys: List<String>?,
        args: List<String>,
        argCounts: IntArray?,
        emphasis: IntArray?,
        depleted: BooleanArray?,
    ): List<UsageLine> {
        if (labelKeys.isNullOrEmpty()) return emptyList()
        if (argCounts == null || emphasis == null || depleted == null) return emptyList()
        if (argCounts.size != labelKeys.size || emphasis.size != labelKeys.size || depleted.size != labelKeys.size) {
            return emptyList()
        }
        if (argCounts.any { it < 0 || it > MAX_ARGS_PER_ROW }) return emptyList()
        if (argCounts.sumOf { it.toLong() } != args.size.toLong()) return emptyList()
        var cursor = 0
        return labelKeys.mapIndexedNotNull { index, key ->
            val count = argCounts[index]
            val rowArgs = if (count == 0) emptyList() else args.subList(cursor, cursor + count).toList()
            cursor += count
            val mode = UsageEmphasis.entries.getOrNull(emphasis[index])
            if (key.isBlank() || mode == null) return@mapIndexedNotNull null
            UsageLine(labelKey = key, args = rowArgs, emphasis = mode, depleted = depleted[index])
        }
    }
}

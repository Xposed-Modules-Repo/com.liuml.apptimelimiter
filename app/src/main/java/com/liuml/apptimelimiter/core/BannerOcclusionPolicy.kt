package com.liuml.apptimelimiter.core

/**
 * An axis-aligned rectangle in screen pixels.
 *
 * Deliberately not `android.graphics.Rect`: this file must stay pure so the occlusion rule can be
 * unit-tested without a device (A2 R3).
 */
data class BannerRect(
    val left: Long,
    val top: Long,
    val right: Long,
    val bottom: Long,
) {
    val width: Long get() = right - left
    val height: Long get() = bottom - top
    val hasArea: Boolean get() = width > 0L && height > 0L

    /** Overlap with [other], or `null` when they only touch or miss. */
    fun intersect(other: BannerRect): BannerRect? {
        val l = maxOf(left, other.left)
        val t = maxOf(top, other.top)
        val r = minOf(right, other.right)
        val b = minOf(bottom, other.bottom)
        return if (r > l && b > t) BannerRect(l, t, r, b) else null
    }

    companion object {
        /** Whole screen starting at the origin: `0,0,width,height`. */
        fun ofScreen(width: Long, height: Long): BannerRect = BannerRect(0L, 0L, width, height)
    }
}

/**
 * Visibility of the top warning banner when something else is on top of it (A2 R3).
 *
 * The audit's finding: `isActuallyVisible()` only checks the banner's own window focus, so a banner
 * that is completely covered by the restriction page still reported "visible", and the reminder was
 * then *claimed* and its quota spent while the user saw nothing. The fix is to ask a geometry
 * question before claiming: the fraction of the screen the covering surfaces actually occupy.
 *
 * Two thresholds live here, both with the same failure direction ("do not claim what the user cannot
 * see"):
 * - occlusion at or above [DEGRADE_THRESHOLD] means "do not treat as visible" and, when a
 *   full-screen banner would swallow touches, degrade it to a strip;
 * - a banner that is attached but has no window token, or that never confirms visibility after
 *   [MAX_VISIBILITY_RETRIES], is an orphan and must be removed rather than left in the slot
 *   (A2 R4: clearing the slot without `remove()` leaves the view on the decor forever).
 */
object BannerOcclusionPolicy {
    /** A2 R3: everything above this fraction counts as "the user cannot read the banner". */
    const val DEGRADE_THRESHOLD: Float = 0.35f

    /** How long a banner may go unconfirmed before an exhausted retry budget counts as orphaned. */
    const val STALE_AFTER_MILLIS: Long = 2_000L

    /** Retry budget shared with the visibility sampler; past this the slot is released. */
    const val MAX_VISIBILITY_RETRIES: Int = 3

    /**
     * Fraction of [screen] covered by the union of [rects], in `0f..1f`.
     *
     * The union matters: two panels that overlap by half must not report 1.5× the screen, and a
     * rectangle that hangs off the screen edge may only claim the part inside it (an over-large
     * `getGlobalVisibleRect` result would otherwise hide the banner for a wrong reason).
     */
    fun coveredFraction(rects: List<BannerRect>, screen: BannerRect): Float {
        if (!screen.hasArea) return 0f
        val clipped = rects.mapNotNull { it.intersect(screen) }.filter { it.hasArea }
        if (clipped.isEmpty()) return 0f
        val covered = unionArea(clipped)
        val total = screen.width.toDouble() * screen.height.toDouble()
        return (covered / total).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Whether the banner must give up full-screen mode (or be treated as not visible).
     *
     * The comparison is inclusive: exactly at the threshold counts as covered, because the cost of
     * degrading one strip too eagerly is cosmetic, while the cost of a hidden full-screen banner is
     * an invisible view that still eats every touch (A2 R3).
     */
    fun shouldDegrade(fraction: Float, threshold: Float = DEGRADE_THRESHOLD): Boolean {
        require(threshold in 0f..1f) { "threshold must be a fraction in 0f..1f, was $threshold" }
        return fraction >= threshold
    }

    /**
     * Whether a banner has become an orphan and must be detached instead of kept in the slot.
     *
     * Three ways to be an orphan, in the order they can be observed:
     * 1. not attached to a window at all — the A2 R4 moment, where the slot is cleared but the view
     *    stays on the decor;
     * 2. attached but without a window token — it can never become visible, so waiting is pointless;
     * 3. still unconfirmed after [maxRetries] samples and [staleAfterMillis] of lifetime — stop
     *    retrying and release the slot, otherwise every later `dismissBanner` returns early because
     *    the slot is empty (the orphan-banner repro in the audit).
     *
     * A negative age is treated as "just created" (elapsed clock gone backwards): the age check must
     * never be the reason a healthy banner is torn down.
     */
    fun shouldDetach(
        isAttached: Boolean,
        hasWindowToken: Boolean,
        ageMillis: Long,
        retryCount: Int,
        staleAfterMillis: Long = STALE_AFTER_MILLIS,
        maxRetries: Int = MAX_VISIBILITY_RETRIES,
    ): Boolean {
        if (!isAttached) return true
        if (!hasWindowToken) return true
        val age = ageMillis.coerceAtLeast(0L)
        return retryCount >= maxRetries && age >= staleAfterMillis
    }

    /** Area of the union, computed with a vertical sweep over the distinct x edges. */
    private fun unionArea(rects: List<BannerRect>): Double {
        val xs = rects.flatMap { listOf(it.left, it.right) }.distinct().sorted()
        var area = 0.0
        for (index in 0 until xs.size - 1) {
            val left = xs[index]
            val right = xs[index + 1]
            if (right <= left) continue
            val spans = rects
                .filter { it.left < right && it.right > left }
                .map { it.top to it.bottom }
                .sortedBy { it.first }
            var coveredHeight = 0L
            var spanStart = Long.MIN_VALUE
            var spanEnd = Long.MIN_VALUE
            for ((top, bottom) in spans) {
                if (spanStart == Long.MIN_VALUE) {
                    spanStart = top
                    spanEnd = bottom
                } else if (top <= spanEnd) {
                    spanEnd = maxOf(spanEnd, bottom)
                } else {
                    coveredHeight += spanEnd - spanStart
                    spanStart = top
                    spanEnd = bottom
                }
            }
            if (spanStart != Long.MIN_VALUE) coveredHeight += spanEnd - spanStart
            area += coveredHeight.toDouble() * (right - left).toDouble()
        }
        return area
    }
}

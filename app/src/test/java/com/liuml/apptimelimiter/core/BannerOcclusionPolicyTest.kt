package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract of [BannerOcclusionPolicy] (A2 R3 / R4): the occlusion ratio is a union of the covering
 * rectangles clipped to the screen, the threshold is inclusive, and an orphan banner is detached
 * instead of being left in the slot.
 */
class BannerOcclusionPolicyTest {

    private val screen = BannerRect.ofScreen(100L, 100L)
    private val epsilon = 1e-4f

    @Test
    fun noRectanglesMeansNoOcclusion() {
        assertEquals(0f, BannerOcclusionPolicy.coveredFraction(emptyList(), screen), epsilon)
    }

    @Test
    fun aPanelMatchingTheScreenCoversEverything() {
        assertEquals(1f, BannerOcclusionPolicy.coveredFraction(listOf(screen), screen), epsilon)
    }

    @Test
    fun halfTheScreenIsHalfCovered() {
        val half = BannerRect(0L, 0L, 100L, 50L)
        assertEquals(0.5f, BannerOcclusionPolicy.coveredFraction(listOf(half), screen), epsilon)
    }

    @Test
    fun overlappingRectanglesAreCountedOnce() {
        val duplicated = listOf(screen, screen)
        assertEquals(1f, BannerOcclusionPolicy.coveredFraction(duplicated, screen), epsilon)

        val overlapping = listOf(BannerRect(0L, 0L, 100L, 60L), BannerRect(0L, 40L, 100L, 100L))
        assertEquals(1f, BannerOcclusionPolicy.coveredFraction(overlapping, screen), epsilon)
    }

    @Test
    fun sideBySideRectanglesAddUp() {
        val left = BannerRect(0L, 0L, 50L, 100L)
        val right = BannerRect(50L, 0L, 100L, 100L)
        assertEquals(1f, BannerOcclusionPolicy.coveredFraction(listOf(left, right), screen), epsilon)
    }

    @Test
    fun rectanglesHangingOffScreenAreClipped() {
        val wide = BannerRect(-100L, 0L, 50L, 100L)
        assertEquals(0.5f, BannerOcclusionPolicy.coveredFraction(listOf(wide), screen), epsilon)
    }

    @Test
    fun touchingRectanglesHaveNoOverlap() {
        val left = BannerRect(0L, 0L, 50L, 100L)
        val right = BannerRect(50L, 0L, 100L, 100L)
        assertNull(left.intersect(right))
    }

    @Test
    fun aDegenerateScreenReportsNoOcclusion() {
        assertEquals(0f, BannerOcclusionPolicy.coveredFraction(listOf(screen), BannerRect.ofScreen(0L, 0L)), epsilon)
        assertEquals(0f, BannerOcclusionPolicy.coveredFraction(emptyList(), BannerRect(0L, 0L, 0L, 100L)), epsilon)
    }

    @Test
    fun theThresholdIsInclusiveOnTheDegradeSide() {
        assertFalse(BannerOcclusionPolicy.shouldDegrade(0.349f))
        assertTrue(BannerOcclusionPolicy.shouldDegrade(BannerOcclusionPolicy.DEGRADE_THRESHOLD))
        assertTrue(BannerOcclusionPolicy.shouldDegrade(0.351f))
        assertTrue(BannerOcclusionPolicy.shouldDegrade(1f))
    }

    @Test
    fun aCustomThresholdIsHonoured() {
        assertTrue(BannerOcclusionPolicy.shouldDegrade(0.2f, threshold = 0.2f))
        assertFalse(BannerOcclusionPolicy.shouldDegrade(0.199f, threshold = 0.2f))
    }

    @Test
    fun aThresholdOutsideTheUnitIntervalIsAProgrammerError() {
        assertThrows(IllegalArgumentException::class.java) { BannerOcclusionPolicy.shouldDegrade(0.5f, 1.5f) }
        assertThrows(IllegalArgumentException::class.java) { BannerOcclusionPolicy.shouldDegrade(0.5f, -0.1f) }
    }

    @Test
    fun aDetachedBannerIsAnOrphan() {
        assertTrue(BannerOcclusionPolicy.shouldDetach(isAttached = false, hasWindowToken = true, ageMillis = 0L, retryCount = 0))
    }

    @Test
    fun aBannerWithoutAWindowTokenIsAnOrphan() {
        // Attached but tokenless: it can never become visible, so keeping the slot only hides the
        // orphan from `dismissBanner` (A2 R4).
        assertTrue(BannerOcclusionPolicy.shouldDetach(isAttached = true, hasWindowToken = false, ageMillis = 0L, retryCount = 0))
    }

    @Test
    fun aStaleBannerWithExhaustedRetriesIsDetached() {
        assertTrue(
            BannerOcclusionPolicy.shouldDetach(
                isAttached = true,
                hasWindowToken = true,
                ageMillis = BannerOcclusionPolicy.STALE_AFTER_MILLIS,
                retryCount = BannerOcclusionPolicy.MAX_VISIBILITY_RETRIES,
            ),
        )
        assertFalse(
            BannerOcclusionPolicy.shouldDetach(
                isAttached = true,
                hasWindowToken = true,
                ageMillis = BannerOcclusionPolicy.STALE_AFTER_MILLIS - 1L,
                retryCount = BannerOcclusionPolicy.MAX_VISIBILITY_RETRIES,
            ),
        )
        assertFalse(
            BannerOcclusionPolicy.shouldDetach(
                isAttached = true,
                hasWindowToken = true,
                ageMillis = BannerOcclusionPolicy.STALE_AFTER_MILLIS,
                retryCount = BannerOcclusionPolicy.MAX_VISIBILITY_RETRIES - 1,
            ),
        )
    }

    @Test
    fun aNegativeAgeIsTreatedAsFresh() {
        // Elapsed clock rolled back: the age is clamped to zero, so the stale-age branch cannot fire
        // while the retry budget still has room.
        assertFalse(
            BannerOcclusionPolicy.shouldDetach(
                isAttached = true,
                hasWindowToken = true,
                ageMillis = -5_000L,
                retryCount = 1,
            ),
        )
        // An exhausted budget still wins: a banner that never confirmed visibility must not keep the
        // slot forever just because the clock looks young.
        assertTrue(
            BannerOcclusionPolicy.shouldDetach(
                isAttached = true,
                hasWindowToken = true,
                ageMillis = -5_000L,
                retryCount = BannerOcclusionPolicy.MAX_VISIBILITY_RETRIES,
                staleAfterMillis = 0L,
            ),
        )
    }
}

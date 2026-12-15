package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportDispositionPolicyTest {

    private fun candidate(
        packageName: String = "com.example.app",
        installed: Boolean = true,
        hasValidLimits: Boolean = true,
        duplicatedGroupMembership: Boolean = false,
    ) = ImportCandidate(
        packageName = packageName,
        installed = installed,
        hasValidLimits = hasValidLimits,
        duplicatedGroupMembership = duplicatedGroupMembership,
    )

    @Test
    fun anInstalledRuleWithSaneLimitsIsApplied() {
        assertEquals(ImportDisposition.APPLY, ImportDispositionPolicy.dispositionFor(candidate()))
    }

    @Test
    fun anUninstalledRuleIsKeptButNotApplied() {
        assertEquals(
            ImportDisposition.KEEP_UNINSTALLED,
            ImportDispositionPolicy.dispositionFor(candidate(installed = false)),
        )
    }

    @Test
    fun anUninstalledRuleIsKeptEvenWhenItsLimitsLookWrong() {
        val kept = ImportDispositionPolicy.dispositionFor(
            candidate(installed = false, hasValidLimits = false, duplicatedGroupMembership = true),
        )

        assertEquals(
            "nothing is applied for a missing package, so its stored limits cannot hurt yet",
            ImportDisposition.KEEP_UNINSTALLED,
            kept,
        )
    }

    @Test
    fun limitsOutsideTheAllowedRangeAreSkipped() {
        assertEquals(
            ImportDisposition.SKIP_INVALID,
            ImportDispositionPolicy.dispositionFor(candidate(hasValidLimits = false)),
        )
    }

    @Test
    fun aPackageInTwoGroupsIsSkipped() {
        assertEquals(
            ImportDisposition.SKIP_INVALID,
            ImportDispositionPolicy.dispositionFor(candidate(duplicatedGroupMembership = true)),
        )
    }

    @Test
    fun bothFaultsStillProduceOneSkip() {
        val skipped = ImportDispositionPolicy.dispositionFor(
            candidate(hasValidLimits = false, duplicatedGroupMembership = true),
        )

        assertEquals(ImportDisposition.SKIP_INVALID, skipped)
        assertEquals(1, ImportDispositionPolicy.preview(listOf(candidate(hasValidLimits = false))).skip)
    }

    @Test
    fun anUninstalledMemberNeverKeepsAGroupAlive() {
        val kept = ImportDispositionPolicy.groupsToKeep(
            groupMembers = mapOf("morning" to setOf("com.gone.app")),
            appliedPackages = emptySet(),
        )

        assertEquals(emptySet<String>(), kept)
    }

    @Test
    fun aGroupWithOneAppliedMemberSurvives() {
        val kept = ImportDispositionPolicy.groupsToKeep(
            groupMembers = mapOf("morning" to setOf("com.a", "com.b")),
            appliedPackages = setOf("com.b"),
        )

        assertEquals(setOf("morning"), kept)
    }

    @Test
    fun anEmptyGroupSurvivesWithoutMembers() {
        val kept = ImportDispositionPolicy.groupsToKeep(
            groupMembers = mapOf("unused" to emptySet()),
            appliedPackages = emptySet(),
        )

        assertEquals(setOf("unused"), kept)
    }

    @Test
    fun previewCountsMatchTheDispositions() {
        val batch = listOf(
            candidate("com.a"),
            candidate("com.b", hasValidLimits = false),
            candidate("com.c", installed = false),
            candidate("com.d", duplicatedGroupMembership = true),
            candidate("com.e"),
        )

        val preview = ImportDispositionPolicy.preview(batch)

        assertEquals(ImportPreview(apply = 2, keepUninstalled = 1, skip = 2), preview)
        assertEquals(batch.size, preview.total)
        assertEquals(
            preview.apply + preview.keepUninstalled + preview.skip,
            batch.size,
        )
    }

    @Test
    fun previewIsOrderIndependent() {
        val batch = listOf(
            candidate("com.a"),
            candidate("com.b", hasValidLimits = false),
            candidate("com.c", installed = false),
            candidate("com.d"),
        )

        assertEquals(
            ImportDispositionPolicy.preview(batch),
            ImportDispositionPolicy.preview(batch.reversed()),
        )
        assertEquals(
            ImportDispositionPolicy.groupsToKeep(mapOf("g" to setOf("com.a", "com.b")), setOf("com.a")),
            ImportDispositionPolicy.groupsToKeep(mapOf("g" to setOf("com.b", "com.a")), setOf("com.a")),
        )
    }

    @Test
    fun anEmptyBatchPreviewsAsNothing() {
        assertEquals(ImportPreview(0, 0, 0), ImportDispositionPolicy.preview(emptyList()))
        assertEquals(0, ImportDispositionPolicy.preview(emptyList()).total)
    }

    @Test
    fun groupsReferencingPackagesOutsideTheBatchAreDropped() {
        val kept = ImportDispositionPolicy.groupsToKeep(
            groupMembers = mapOf("ghost" to setOf("com.not.in.file")),
            appliedPackages = setOf("com.a"),
        )

        assertEquals(emptySet<String>(), kept)
    }
}

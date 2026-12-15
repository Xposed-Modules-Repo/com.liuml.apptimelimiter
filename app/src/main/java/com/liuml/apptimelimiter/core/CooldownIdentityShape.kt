package com.liuml.apptimelimiter.core

/**
 * Shape contract for the two cooldown identity spellings.
 *
 * A record is keyed by the stable identity (`app:<cooldownMillis>` or
 * `group-fallback:<groupId>:<cooldownMillis>`); the legacy spelling inserted the rule or
 * group version in the middle (`app:<version>:<cooldownMillis>`,
 * `group-fallback:<groupId>:<version>:<cooldownMillis>`). Only an exact stable/legacy pair
 * can be migrated.
 *
 * A mismatch is "this is not the pair we can migrate", never "the store is corrupt":
 * throwing here rolled the whole transaction back and the Hook translated the exception
 * into a full-length cooldown, so a grouped target could never leave the cooldown page.
 */
object CooldownIdentityShape {
    const val APP = "app"
    const val GROUP_FALLBACK = "group-fallback"

    fun isVersionedPair(identity: String, legacyIdentity: String): Boolean {
        if (identity == legacyIdentity) return false
        val parts = identity.split(':')
        val legacyParts = legacyIdentity.split(':')
        return when (parts.firstOrNull()) {
            APP -> parts.size == 2 &&
                legacyParts.size == 3 &&
                legacyParts[0] == APP &&
                legacyParts[2] == parts[1]
            GROUP_FALLBACK -> parts.size == 3 &&
                legacyParts.size == 4 &&
                legacyParts[0] == GROUP_FALLBACK &&
                legacyParts[1] == parts[1] &&
                legacyParts[3] == parts[2]
            else -> false
        }
    }
}

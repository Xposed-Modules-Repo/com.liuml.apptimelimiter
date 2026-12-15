package com.liuml.apptimelimiter.migration

import com.liuml.apptimelimiter.data.RuleRepository

/** Restores values, but never reuses an identity already observed by a running Hook. */
internal object RollbackIdentityPolicy {
    fun restore(
        before: Map<String, *>,
        current: Map<String, *>,
        wallClockMillis: Long = System.currentTimeMillis(),
    ): Map<String, *> {
        val snapshots = listOf(before, current)
        val versionKeys = snapshots.flatMap { it.keys }.filterTo(mutableSetOf(), ::isVersionKey)
        val packages = mutableSetOf<String>()
        val groups = mutableSetOf<String>()
        snapshots.forEach { snapshot ->
            packages += strings(snapshot[RuleRepository.KEY_PACKAGES])
            groups += strings(snapshot[RuleRepository.KEY_GROUP_IDS])
            snapshot.forEach { (key, value) ->
                when {
                    key.startsWith("rule.") -> key.removePrefix("rule.").substringBeforeLast('.', "")
                        .takeIf(String::isNotEmpty)?.let(packages::add)
                    key.startsWith("group.") -> {
                        key.removePrefix("group.").substringBeforeLast('.', "")
                            .takeIf(String::isNotEmpty)?.let(groups::add)
                        if (key.endsWith(".packages")) packages += strings(value)
                    }
                    key.startsWith(RuleRepository.KEY_PACKAGE_GROUP_PREFIX) -> {
                        packages += key.removePrefix(RuleRepository.KEY_PACKAGE_GROUP_PREFIX)
                        (value as? String)?.takeIf(String::isNotEmpty)?.let(groups::add)
                    }
                    key.startsWith(RuleRepository.KEY_PACKAGE_GROUP_VERSION_PREFIX) ->
                        packages += key.removePrefix(RuleRepository.KEY_PACKAGE_GROUP_VERSION_PREFIX)
                }
            }
        }
        packages.forEach {
            versionKeys += "rule.$it.version"
            versionKeys += RuleRepository.KEY_PACKAGE_GROUP_VERSION_PREFIX + it
        }
        groups.forEach { versionKeys += "group.$it.version" }
        versionKeys += RuleRepository.KEY_RULESET_GENERATION
        versionKeys += RuleRepository.KEY_PROTECTION_MODE_GENERATION
        val upper = snapshots.maxOf { snapshot ->
            versionKeys.maxOf { key ->
                val value = snapshot[key]
                check(value == null || value is Long) { "invalid_rollback_version" }
                value ?: 0L
            }
        }.coerceAtLeast(RuleRepository.DEFAULT_PROTECTION_MODE_GENERATION)
        check(upper < Long.MAX_VALUE) { "rollback_version_exhausted" }
        val next = maxOf(upper + 1L, wallClockMillis)
        return before.toMutableMap().apply {
            // Removed targets retain version-only tombstones, outside configured_packages and
            // group_ids. No current rule content, group name or membership survives rollback.
            versionKeys.forEach { put(it, next) }
        }
    }

    private fun strings(value: Any?): Set<String> = (value as? Set<*>)?.filterIsInstance<String>()?.toSet().orEmpty()

    private fun isVersionKey(key: String): Boolean =
        key == RuleRepository.KEY_RULESET_GENERATION || key == RuleRepository.KEY_PROTECTION_MODE_GENERATION ||
            key.startsWith(RuleRepository.KEY_PACKAGE_GROUP_VERSION_PREFIX) ||
            ((key.startsWith("rule.") || key.startsWith("group.")) && key.endsWith(".version"))
}

package com.liuml.apptimelimiter.data

import android.os.SystemClock

/** Successful remote reads of executable Provider snapshots. This is display evidence only. */
internal object OnboardingTargetContact {
    private data class Read(val rule: Long, val group: Long, val mode: Long, val at: Long)
    private val reads = LinkedHashMap<String, Read>()
    @Synchronized fun record(pkg: String, rule: Long, group: Long, mode: Long) {
        reads.remove(pkg)
        reads[pkg] = Read(rule, group, mode, SystemClock.elapsedRealtime())
        if (reads.size > 128) reads.remove(reads.keys.first())
    }
    @Synchronized fun isCurrent(pkg: String, rule: Long, group: Long, mode: Long): Boolean =
        reads[pkg]?.let {
            it.rule == rule && it.group == group && it.mode == mode &&
                SystemClock.elapsedRealtime() - it.at in 0L..120_000L
        } == true
}

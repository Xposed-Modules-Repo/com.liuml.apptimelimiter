package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppThemeColor
import com.liuml.apptimelimiter.data.AppThemeMode
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class SettingsTheme(val mode: AppThemeMode, val color: AppThemeColor)

/**
 * A failed synchronous write can change the shared preference cache before reporting failure.
 * Retain only that exact unconfirmed transition across recreation of the same Activity.
 * A confirmed save/import or an observed different value supersedes it.
 */
internal class SettingsThemeWriteBoundary {
    private data class RejectedWrite(val confirmed: SettingsTheme, val cached: SettingsTheme)

    private var rejected: RejectedWrite? = null

    fun rejectedSave(confirmed: SettingsTheme, requested: SettingsTheme, before: SettingsTheme, after: SettingsTheme) {
        if (after != before && after == requested && after != confirmed) {
            rejected = RejectedWrite(confirmed, after)
        } else if (rejected?.cached != after) {
            rejected = null
        }
    }

    fun visibleAuthority(cached: SettingsTheme): SettingsTheme {
        rejected?.takeIf { it.cached == cached }?.let { return it.confirmed }
        rejected = null
        return cached
    }

    fun confirmedChange() {
        rejected = null
    }
}

/** Serializes this Activity's synchronous settings save against a cancellable backup import. */
internal class SettingsThemeImportOrder {
    data class State(val active: Long? = null, val lastCommit: Long? = null) {
        val commitPending: Boolean get() = active != null && active == lastCommit
    }

    private val sequence = AtomicLong()
    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()

    fun tryBegin(): Long? {
        val token = sequence.incrementAndGet()
        while (true) {
            val current = mutableState.value
            if (current.active != null) return null
            if (mutableState.compareAndSet(current, current.copy(active = token))) return token
        }
    }

    fun canSaveSettings(draftRevision: Int, currentRevision: Int): Boolean =
        draftRevision == currentRevision && mutableState.value.active == null

    fun isPendingCommit(token: Long): Boolean = mutableState.value.let { it.active == token && it.commitPending }

    fun publishCommit(token: Long) {
        mutableState.update { if (it.active == token) it.copy(lastCommit = token) else it }
    }

    fun completeJob(token: Long) {
        mutableState.update { if (it.active == token && !it.commitPending) it.copy(active = null) else it }
    }

    fun acknowledgeCommit(token: Long) {
        mutableState.update { if (it.active == token && it.commitPending) it.copy(active = null) else it }
    }
}

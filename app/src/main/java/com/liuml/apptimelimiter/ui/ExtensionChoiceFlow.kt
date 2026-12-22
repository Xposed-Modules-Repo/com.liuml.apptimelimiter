package com.liuml.apptimelimiter.ui

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.liuml.apptimelimiter.core.ExtensionOpportunity
import com.liuml.apptimelimiter.core.ExtensionOpportunity.Phase
import com.liuml.apptimelimiter.ipc.RuleContract
import java.time.LocalDate
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class ExtensionConfirmation(
    val session: String,
    val minutes: Int,
    val elapsed: Long,
    val day: String,
    val requestId: String = java.util.UUID.randomUUID().toString(),
)

/** Shared by successive embedded hosts for one target-owned round. */
internal class LocalExtensionChoice(var maxMinutes: Int, val markPresented: () -> Boolean) {
    var firstRenderedAt = 0L
    var state = ExtensionOpportunity(untimedChoice = true)
    var confirmation: ExtensionConfirmation? = null
}

/** Shared, main-thread UI projection of one authoritative opportunity. */
internal class ExtensionChoiceFlow(
    private val context: Context,
    private val target: String,
    private val panel: WindowRestrictionPanel,
    val session: String,
    private val processSession: String = "",
    private val incident: String = "",
    private val eligible: () -> Boolean,
    private val onConfirm: (ExtensionConfirmation) -> Unit,
    private val onEnded: () -> Unit,
    private val requireWindowFocus: Boolean = true,
    private val local: LocalExtensionChoice? = null,
    private val submissionEligible: () -> Boolean = eligible,
    private val reserveBeforeRendering: Boolean = false,
) {
    private data class Snapshot(val opportunity: ExtensionOpportunity, val maxMinutes: Int)
    private sealed interface Reply {
        data class Available(val snapshot: Snapshot) : Reply
        data object Denied : Reply
        data object Unavailable : Reply
    }

    private val handler = Handler(Looper.getMainLooper())
    private val attempts = ExtensionFlowAttempts()
    private var snapshot: Snapshot? = null
    private var selectedMinutes: Int? = null
    private var active = true
    private var confirmation: ExtensionConfirmation? = null
    private var invalidatedSubmission: ExtensionConfirmation? = null
    val isSubmitting: Boolean
        get() = (confirmation ?: local?.confirmation)?.let {
            active && !ended && submissionEligible() && it != invalidatedSubmission
        } == true

    fun ownsSubmission(choice: ExtensionConfirmation): Boolean =
        isSubmitting && (confirmation ?: local?.confirmation) == choice
    private var checking = false
    private var opening = false
    private var entryFirstRenderedAt = 0L
    var ended = false
        private set

    private val ticker = Runnable { refresh() }
    private val saveSelection = Runnable {
        val minutes = selectedMinutes
        if (active && !ended && confirmation == null && eligible() &&
            snapshot?.opportunity?.phase == Phase.CHOOSING && minutes != null
        ) {
            request("select", minutes, showChecking = false)
        }
    }

    init {
        panel.configureExtensionChoice(
            onOpen = ::open,
            onSelect = { minutes ->
                if (local != null) {
                    if (active && !ended && eligible()) local.state =
                        local.state.advance("select", SystemClock.elapsedRealtime(), local.maxMinutes, minutes)
                    return@configureExtensionChoice
                }
                val current = snapshot
                if (active && !ended && confirmation == null && eligible() && current?.opportunity?.phase == Phase.CHOOSING &&
                    minutes in 1..current.maxMinutes
                ) {
                    selectedMinutes = minutes
                    handler.removeCallbacks(saveSelection)
                    handler.postDelayed(saveSelection, 150L)
                }
            },
            onConfirm = ::submit,
            onCancel = ::close,
        )
    }

    fun refresh() {
        handler.removeCallbacks(ticker)
        if (!active || ended) return
        if (!submissionEligible()) {
            (confirmation ?: local?.confirmation)?.let { invalidatedSubmission = it }
            invalidateRequests()
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Hidden)
            return
        }
        if (local != null) {
            refreshLocal(local)
            return
        }
        val current = snapshot
        val pending = confirmation
        if (pending != null) {
            if (!isSubmitting) return
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Submitting(
                maxOf(1, pending.minutes, current?.maxMinutes ?: 0), pending.minutes,
            ))
            return
        }
        if (!eligible()) {
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Hidden)
            handler.postDelayed(ticker, 250L)
            return
        }
        if (checking) {
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Checking)
            return
        }
        if (current == null) {
            request("read", allowRetry = true)
            return
        }
        if (current.maxMinutes < 1) {
            close()
            return
        }
        when (current.opportunity.phase) {
            Phase.NEW -> {
                val now = SystemClock.elapsedRealtime()
                if (entryFirstRenderedAt == 0L) entryFirstRenderedAt = now
                if (!reserveBeforeRendering) panel.renderExtensionChoice(ExtensionChoiceControls.State.Entry())
                val ready = if (reserveBeforeRendering) panel.isActuallyVisible() &&
                    (!requireWindowFocus || panel.hasWindowFocus()) else panel.isExtensionEntryReady(requireWindowFocus)
                if (now - entryFirstRenderedAt >= ExtensionOpportunity.ENTRY_MILLIS &&
                    !ready
                ) {
                    close()
                    return
                }
                if (ready) request("visible", showChecking = false)
                handler.postDelayed(ticker, 32L)
            }
            Phase.ENTRY -> {
                val remaining = current.opportunity.deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) {
                    close()
                    return
                }
                panel.renderExtensionChoice(ExtensionChoiceControls.State.Entry(current.opportunity.deadline))
                handler.postDelayed(ticker, remaining)
            }
            Phase.CHOOSING -> panel.renderExtensionChoice(ExtensionChoiceControls.State.Choosing(
                current.maxMinutes,
                (selectedMinutes ?: current.opportunity.minutes).coerceIn(1, current.maxMinutes),
            ))
            Phase.CHOOSING_HIDDEN, Phase.CLOSED -> end()
        }
    }

    private fun open() {
        // This callback is emitted by the attached native button after a completed click.
        if (!active || ended || !eligible() || !panel.isExtensionEntryReady(requireWindowFocus)) return
        val now = SystemClock.elapsedRealtime()
        if (local != null) {
            if (local.state.phase != Phase.ENTRY || now >= local.state.deadline) return
            local.state = local.state.advance("open", now, local.maxMinutes)
            refresh()
            return
        }
        val current = snapshot?.opportunity ?: return
        if (current.phase == Phase.ENTRY && now < current.deadline) request("open")
    }

    private fun submit() {
        if (local != null) {
            if (!active || ended || !eligible() || local.confirmation != null ||
                local.state.phase != Phase.CHOOSING) return
            val choice = ExtensionConfirmation(session, local.state.minutes, SystemClock.elapsedRealtime(), LocalDate.now().toString())
            local.confirmation = choice
            refresh()
            onConfirm(choice)
            return
        }
        val current = snapshot ?: return
        if (!active || ended || confirmation != null || !eligible() || current.opportunity.phase != Phase.CHOOSING) return
        val minutes = selectedMinutes ?: current.opportunity.minutes
        if (minutes !in 1..current.maxMinutes) return
        val confirmed = ExtensionConfirmation(session, minutes, SystemClock.elapsedRealtime(), LocalDate.now().toString())
        confirmation = confirmed
        invalidateRequests()
        refresh()
        onConfirm(confirmed)
    }

    fun submissionFinished(allowReselect: Boolean) {
        if (local != null) {
            local.confirmation = null
            if (allowReselect && isChoosingLocally()) refresh() else close()
            return
        }
        if (confirmation == null || !active || ended) return
        confirmation = null
        if (allowReselect) {
            snapshot = null
            selectedMinutes = null
            refresh()
        } else close()
    }

    private fun isChoosingLocally(): Boolean =
        local?.state?.phase == Phase.CHOOSING && submissionEligible()

    fun close() {
        if (local != null) {
            if (!active || ended || local.confirmation != null) return
            local.state = local.state.copy(phase = Phase.CLOSED)
            end()
            return
        }
        if (!active || ended || confirmation != null) return
        // This call can race the orphaned read/open/select on another worker. The authority
        // serializes transitions and never reopens CLOSED for the same session.
        execute { call("close", 0) }
        end()
    }

    /** A genuine departure forfeits the offer. Host replacement uses detach instead. */
    fun closeOnDeparture() {
        if (local != null || opening || snapshot != null || checking) close()
    }

    /** Host replacement discards callbacks while leaving authority state available to its successor. */
    fun detach() {
        active = false
        invalidateRequests()
    }

    private fun end() {
        if (ended) return
        ended = true
        invalidateRequests()
        panel.renderExtensionChoice(ExtensionChoiceControls.State.Hidden)
        onEnded()
    }

    private fun refreshLocal(choice: LocalExtensionChoice) {
        choice.confirmation?.let {
            if (!isSubmitting) return
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Submitting(choice.maxMinutes, it.minutes))
            return
        }
        if (!eligible()) {
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Hidden)
            handler.postDelayed(ticker, 250L)
            return
        }
        if (choice.state.phase == Phase.NEW) {
            val now = SystemClock.elapsedRealtime()
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Entry())
            if (choice.firstRenderedAt == 0L) choice.firstRenderedAt = now
            if (!panel.isExtensionEntryReady(requireWindowFocus)) {
                if (now - choice.firstRenderedAt >= ExtensionOpportunity.ENTRY_MILLIS) close()
                else handler.postDelayed(ticker, 16L)
                return
            }
            if (!startLocalEntry(choice)) return
        }
        when (choice.state.phase) {
            Phase.ENTRY -> {
                val remaining = choice.state.deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) close() else {
                    panel.renderExtensionChoice(ExtensionChoiceControls.State.Entry(choice.state.deadline))
                    handler.postDelayed(ticker, remaining)
                }
            }
            Phase.CHOOSING -> panel.renderExtensionChoice(
                ExtensionChoiceControls.State.Choosing(choice.maxMinutes, choice.state.minutes)
            )
            else -> end()
        }
    }

    private fun startLocalEntry(choice: LocalExtensionChoice): Boolean {
        if (!choice.markPresented()) {
            close()
            return false
        }
        choice.state = choice.state.advance("visible", SystemClock.elapsedRealtime(), choice.maxMinutes)
        return true
    }

    private fun invalidateRequests() {
        attempts.invalidate()
        checking = false
        opening = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun request(
        action: String, minutes: Int = 0, allowRetry: Boolean = false, showChecking: Boolean = true,
        budgetEndsAt: Long = SystemClock.elapsedRealtime() + ExtensionFlowAttempts.QUERY_BUDGET_MILLIS,
    ) {
        val token = attempts.begin(allowRetry) ?: return
        if (action == "open") opening = true
        if (showChecking) {
            checking = true
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Checking)
        }
        val now = SystemClock.elapsedRealtime()
        val timeoutMillis = ExtensionFlowAttempts.attemptMillis(now, budgetEndsAt, allowRetry)
        val deadline = now + timeoutMillis
        lateinit var timeout: Runnable
        fun complete(response: Reply) {
            val reply = if (SystemClock.elapsedRealtime() >= deadline) Reply.Unavailable else response
            val completed = attempts.complete(token, failed = reply == Reply.Unavailable)
            if (completed == ExtensionFlowAttempts.Completion.Ignore) return
            if (action == "open") opening = false
            handler.removeCallbacks(timeout)
            if (completed == ExtensionFlowAttempts.Completion.Retry && SystemClock.elapsedRealtime() < budgetEndsAt) {
                request(action, minutes, allowRetry = false, showChecking = showChecking, budgetEndsAt = budgetEndsAt)
                return
            }
            checking = false
            when (reply) {
                is Reply.Available -> {
                    snapshot = reply.snapshot
                    selectedMinutes = selectedMinutes?.takeIf { reply.snapshot.maxMinutes > 0 }
                        ?.coerceAtMost(reply.snapshot.maxMinutes)
                    refresh()
                }
                Reply.Denied, Reply.Unavailable -> {
                    if (action == "select") refresh() else close()
                }
            }
        }
        timeout = Runnable { complete(Reply.Unavailable) }
        if (timeoutMillis == 0L) {
            complete(Reply.Unavailable)
            return
        }
        handler.postDelayed(timeout, timeoutMillis)
        if (!execute {
                val reply = call(action, minutes)
                handler.post { complete(reply) }
            }) complete(Reply.Unavailable)
    }

    private fun call(action: String, minutes: Int): Reply {
        val reply = runCatching {
            context.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_EXTENSION_OPPORTUNITY, target,
                Bundle().apply {
                    putString(RuleContract.KEY_EXTENSION_SESSION_ID, session)
                    putString(RuleContract.KEY_PROCESS_SESSION_ID, processSession)
                    putString(RuleContract.KEY_INCIDENT_ID, incident)
                    putString(RuleContract.KEY_EXTENSION_ACTION, action)
                    putInt(RuleContract.KEY_EXTENSION_MINUTES, minutes)
                    putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, 2)
                })
        }.getOrNull() ?: return Reply.Unavailable
        if (!reply.getBoolean(RuleContract.KEY_OK)) {
            val reason = reply.getString("reason")
            return if (reply.getString(RuleContract.KEY_MESSAGE) in TRANSIENT_FAILURES ||
                reply.getString(RuleContract.KEY_GATE_RESULT_CODE) == "UNAVAILABLE" &&
                (reason == "migration_not_ready" || reason == "authority_not_ready")
            ) Reply.Unavailable
            else Reply.Denied
        }
        val phase = runCatching { Phase.valueOf(reply.getString(RuleContract.KEY_EXTENSION_PHASE).orEmpty()) }
            .getOrNull() ?: return Reply.Unavailable
        val maxMinutes = reply.getInt(RuleContract.KEY_EXTENSION_MAX_MINUTES).coerceIn(0, 30)
        return Reply.Available(Snapshot(ExtensionOpportunity(
            phase, reply.getLong(RuleContract.KEY_EXTENSION_DEADLINE),
            reply.getInt(RuleContract.KEY_EXTENSION_MINUTES, 1),
        ), maxMinutes))
    }

    private fun execute(task: () -> Unit): Boolean = try {
        workers.execute(task)
        true
    } catch (_: RejectedExecutionException) {
        false
    }

    private companion object {
        val TRANSIENT_FAILURES = setOf(
            "provider_exception", "extension_opportunity_unavailable", "migration_not_ready", "authority_not_ready",
        )
        val workers = ThreadPoolExecutor(0, 4, 30L, TimeUnit.SECONDS, SynchronousQueue()) { task ->
            Thread(task, "TimeStop-ExtensionOpportunity").apply { isDaemon = true }
        }
    }
}

/** A timed-out or detached attempt can never overwrite a newer result. */
internal class ExtensionFlowAttempts {
    class Attempt internal constructor(val allowRetry: Boolean)
    enum class Completion { Ignore, Retry, Apply }

    private var current: Attempt? = null

    fun begin(allowRetry: Boolean): Attempt? {
        if (current != null) return null
        return Attempt(allowRetry).also { current = it }
    }

    fun complete(attempt: Attempt, failed: Boolean): Completion {
        if (current !== attempt) return Completion.Ignore
        current = null
        return if (failed && attempt.allowRetry) Completion.Retry else Completion.Apply
    }

    fun invalidate() {
        current = null
    }

    companion object {
        const val QUERY_BUDGET_MILLIS = 3_000L

        fun attemptMillis(now: Long, budgetEndsAt: Long, allowRetry: Boolean): Long {
            val remaining = (budgetEndsAt - now).coerceAtLeast(0L)
            return if (allowRetry) minOf(remaining, QUERY_BUDGET_MILLIS / 2L) else remaining
        }
    }
}

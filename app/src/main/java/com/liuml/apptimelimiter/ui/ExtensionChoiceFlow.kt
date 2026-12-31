package com.liuml.apptimelimiter.ui

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewTreeObserver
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

/**
 * Presentation evidence scoped by the host to one exact restriction round. The opportunity
 * consumed by the authority and its elapsed deadline remain the only source of eligibility.
 */
internal class ExtensionEntryPresentation {
    internal var wasActionable = false
    internal var firstPresentedAt = 0L
    var expired = false
        private set

    internal fun expire(): Boolean {
        if (expired || !wasActionable) return false
        expired = true
        return true
    }
}

/** Shared by successive embedded hosts for one target-owned round. */
internal class LocalExtensionChoice(var maxMinutes: Int, val markPresented: () -> Boolean) {
    var presentedAt = 0L
    var queuedOpenAt = 0L
    var state = ExtensionOpportunity(untimedChoice = true)
    val entryPresentation = ExtensionEntryPresentation()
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
    private val groupLocalRequest: ((Bundle) -> Boolean)? = null,
    private val sharedHandoff: Boolean = false,
    private val trace: (String) -> Unit = {},
    private val entryPresentation: ExtensionEntryPresentation = local?.entryPresentation ?: ExtensionEntryPresentation(),
    private val onEntryExpired: () -> Unit = {},
    private val managerPresentation: (() -> String?)? = null,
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
    private var closingReason: String? = null
    private var presentedAt = if (managerPresentation != null) entryPresentation.firstPresentedAt else 0L
    private var queuedOpenAt = 0L
    private var nextQueryAt = 0L
    private val reportedReasons = mutableSetOf<String>()
    private var entryFrame: ViewTreeObserver.OnPreDrawListener? = null
    private var wasEligible = false

    private fun report(reason: String) {
        if (!reportedReasons.add(reason)) return
        trace("round=$session;$reason")
    }

    private fun refreshAfter(delay: Long) = handler.postDelayed(ticker, delay.coerceAtLeast(16L))

    private fun awaitEntryFrame(onPresented: (Long) -> Unit) {
        panel.renderExtensionChoice(ExtensionChoiceControls.State.Entry())
        if (!panel.isExtensionEntryLaidOut(requireWindowFocus)) {
            report("reason=waiting_window;focus=${panel.hasWindowFocus()}")
        }
        if (entryFrame == null && panel.isAttachedToWindow) {
            val observer = panel.viewTreeObserver
            entryFrame = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (!active || ended || !eligible() || !panel.isExtensionEntryLaidOut(requireWindowFocus)) return true
                    clearEntryFrame()
                    val now = SystemClock.elapsedRealtime()
                    panel.renderExtensionChoice(ExtensionChoiceControls.State.Entry(now + ExtensionOpportunity.ENTRY_MILLIS))
                    if (panel.isExtensionEntryReady(requireWindowFocus)) {
                        entryPresentation.wasActionable = true
                        onPresented(now)
                        panel.post {
                            if (active && !ended) report("reason=entry_actionable;deadline=${now + ExtensionOpportunity.ENTRY_MILLIS}")
                        }
                        handler.post(ticker)
                    } else panel.renderExtensionChoice(ExtensionChoiceControls.State.Entry())
                    return true
                }
            }.also(observer::addOnPreDrawListener)
            panel.invalidate()
        }
        refreshAfter(250L)
    }

    private fun clearEntryFrame() {
        val observer = panel.viewTreeObserver
        if (observer.isAlive) entryFrame?.let(observer::removeOnPreDrawListener)
        entryFrame = null
    }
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
        panel.setExtensionOfferExpired(entryPresentation.expired)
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
            onCancel = { close("user_cancel") },
        )
    }

    fun refresh() {
        handler.removeCallbacks(ticker)
        if (!active || ended) return
        val canInteract = eligible()
        if (canInteract && !wasEligible) nextQueryAt = 0L
        wasEligible = canInteract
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
            clearEntryFrame()
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Hidden)
            handler.postDelayed(ticker, 250L)
            return
        }
        if (sharedHandoff && closingReason != null) {
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Hidden)
            requestWhenReady("close", showChecking = false)
            return
        }
        if (checking) {
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Checking)
            return
        }
        if (current == null) {
            requestWhenReady("read")
            return
        }
        if (current.maxMinutes < 1) {
            close("authority_ineligible")
            return
        }
        when (current.opportunity.phase) {
            Phase.NEW -> requestWhenReady("reserve")
            Phase.RESERVED -> {
                val now = SystemClock.elapsedRealtime()
                if (presentedAt == 0L) {
                    awaitEntryFrame {
                        presentedAt = it
                        if (managerPresentation != null) entryPresentation.firstPresentedAt = it
                    }
                    return
                }
                if (!renderPendingEntry(now, presentedAt, queuedOpenAt)) return
                requestWhenReady("start_entry", showChecking = false)
            }
            Phase.ENTRY -> {
                val remaining = current.opportunity.deadline - SystemClock.elapsedRealtime()
                if (queuedOpenAt in 1 until current.opportunity.deadline &&
                    SystemClock.elapsedRealtime() - queuedOpenAt <= ExtensionOpportunity.RECOVERY_MILLIS) {
                    requestWhenReady("open", showChecking = false)
                    return
                }
                if (remaining <= 0L) {
                    close("entry_timeout")
                    return
                }
                renderActionableEntry(current.opportunity.deadline)
                handler.postDelayed(ticker, remaining)
            }
            Phase.CHOOSING -> panel.renderExtensionChoice(ExtensionChoiceControls.State.Choosing(
                current.maxMinutes,
                (selectedMinutes ?: current.opportunity.minutes).coerceIn(1, current.maxMinutes),
            ))
            Phase.CHOOSING_HIDDEN, Phase.CLOSED -> {
                report("reason=authority_closed")
                end()
            }
        }
    }

    private fun renderActionableEntry(deadline: Long) {
        panel.renderExtensionChoice(ExtensionChoiceControls.State.Entry(deadline))
        if (entryPresentation.wasActionable || !panel.isAttachedToWindow) return
        if (panel.isExtensionEntryReady(requireWindowFocus)) {
            entryPresentation.wasActionable = true
            clearEntryFrame()
        } else if (entryFrame == null) {
            // A replacement host can have a live deadline before its first layout.
            val observer = panel.viewTreeObserver
            entryFrame = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (SystemClock.elapsedRealtime() >= deadline || !active || ended) {
                        clearEntryFrame()
                    } else if (eligible() && panel.isExtensionEntryReady(requireWindowFocus)) {
                        entryPresentation.wasActionable = true
                        clearEntryFrame()
                    }
                    return true
                }
            }.also(observer::addOnPreDrawListener)
        }
    }

    private fun open() {
        // This callback is emitted by the attached native button after a completed click.
        if (!active || ended || !eligible() || !panel.isExtensionEntryReady(requireWindowFocus)) return
        val now = SystemClock.elapsedRealtime()
        if (local != null) {
            if (local.state.phase == Phase.RESERVED && local.presentedAt > 0L &&
                now < local.presentedAt + ExtensionOpportunity.ENTRY_MILLIS) {
                local.queuedOpenAt = now
                return
            }
            if (local.state.phase != Phase.ENTRY || now >= local.state.deadline) return
            local.state = local.state.advance("open", now, local.maxMinutes)
            refresh()
            return
        }
        val current = snapshot?.opportunity ?: return
        if (current.phase == Phase.RESERVED && presentedAt > 0L && now < presentedAt + ExtensionOpportunity.ENTRY_MILLIS) {
            queuedOpenAt = now
        } else if (current.phase == Phase.ENTRY && now < current.deadline) {
            queuedOpenAt = now
            requestWhenReady("open", showChecking = false)
        }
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

    fun close(reason: String = "closed") {
        if (active && !ended) report("reason=$reason")
        if (local != null) {
            if (!active || ended || local.confirmation != null) return
            local.state = local.state.copy(phase = Phase.CLOSED)
            end(entryTimedOut = reason == "entry_timeout")
            return
        }
        if (!active || ended || confirmation != null) return
        if (sharedHandoff) {
            if (closingReason == null) {
                invalidateRequests()
                closingReason = reason
            }
            panel.renderExtensionChoice(ExtensionChoiceControls.State.Hidden)
            requestWhenReady("close", showChecking = false)
            return
        }
        // This call can race the orphaned read/open/select on another worker. The authority
        // serializes transitions and never reopens CLOSED for the same session.
        execute { call("close", 0) }
        end(entryTimedOut = reason == "entry_timeout")
    }

    /** A genuine departure forfeits the offer. Host replacement uses detach instead. */
    fun closeOnDeparture() {
        if (sharedHandoff) {
            report("reason=group_host_departed")
            detach()
        } else if (local != null || opening || snapshot != null || checking) close("departure")
    }

    /** Host replacement discards callbacks while leaving authority state available to its successor. */
    fun detach() {
        active = false
        invalidateRequests()
    }

    private fun end(entryTimedOut: Boolean = false) {
        if (ended) return
        ended = true
        invalidateRequests()
        val newlyExpired = entryTimedOut && entryPresentation.expire()
        if (newlyExpired) panel.setExtensionOfferExpired(true)
        panel.renderExtensionChoice(ExtensionChoiceControls.State.Hidden)
        if (newlyExpired) onEntryExpired()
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
        if (groupLocalRequest != null) {
            if (choice.state.phase == Phase.NEW) {
                requestWhenReady("prepare_local")
                return
            }
            if (choice.state.phase == Phase.RESERVED) {
                val now = SystemClock.elapsedRealtime()
                if (choice.presentedAt == 0L) {
                    awaitEntryFrame { choice.presentedAt = it }
                    return
                }
                if (!renderPendingEntry(now, choice.presentedAt, choice.queuedOpenAt)) return
                requestWhenReady("start_local", showChecking = false)
                return
            }
        } else if (choice.state.phase == Phase.NEW) {
            awaitEntryFrame { now -> startLocalEntry(choice, now) }
            return
        }
        when (choice.state.phase) {
            Phase.ENTRY -> {
                val remaining = choice.state.deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) close("entry_timeout") else {
                    renderActionableEntry(choice.state.deadline)
                    handler.postDelayed(ticker, remaining)
                }
            }
            Phase.CHOOSING -> panel.renderExtensionChoice(
                ExtensionChoiceControls.State.Choosing(choice.maxMinutes, choice.state.minutes)
            )
            else -> {
                report("reason=authority_closed")
                end()
            }
        }
    }

    private fun renderPendingEntry(now: Long, first: Long, queued: Long): Boolean {
        val deadline = first + ExtensionOpportunity.ENTRY_MILLIS
        if (now >= deadline && (queued == 0L || now - queued > ExtensionOpportunity.RECOVERY_MILLIS)) {
            close("entry_timeout")
            return false
        }
        renderActionableEntry(deadline)
        return true
    }

    private fun startLocalEntry(choice: LocalExtensionChoice, now: Long): Boolean {
        if (!choice.markPresented()) {
            close()
            return false
        }
        choice.state = choice.state.advance("visible", now, choice.maxMinutes)
        return true
    }

    private fun invalidateRequests() {
        clearEntryFrame()
        attempts.invalidate()
        checking = false
        opening = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun requestWhenReady(action: String, showChecking: Boolean = true) {
        val now = SystemClock.elapsedRealtime()
        if (action in setOf("read", "reserve", "prepare_local") &&
            (!panel.isActuallyVisible() || (requireWindowFocus && !panel.hasWindowFocus()))) {
            report("reason=waiting_window;focus=${panel.hasWindowFocus()}")
            refreshAfter(250L)
            return
        }
        if (now < nextQueryAt) {
            refreshAfter(nextQueryAt - now)
            return
        }
        request(action, allowRetry = true, showChecking = showChecking)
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
                    if (action == "close" && sharedHandoff) {
                        if (reply.snapshot.opportunity.phase == Phase.CLOSED) {
                            end(entryTimedOut = closingReason == "entry_timeout")
                        }
                        return
                    }
                    report("reason=authority_${reply.snapshot.opportunity.phase.name.lowercase(java.util.Locale.ROOT)}")
                    if (local != null && groupLocalRequest != null) {
                        val state = reply.snapshot.opportunity.copy(untimedChoice = true)
                        local.maxMinutes = reply.snapshot.maxMinutes
                        local.state = if (state.phase == Phase.ENTRY && local.queuedOpenAt in 1 until state.deadline)
                            state.advance("open", local.queuedOpenAt, local.maxMinutes) else state
                    } else snapshot = reply.snapshot
                    selectedMinutes = selectedMinutes?.takeIf { reply.snapshot.maxMinutes > 0 }
                        ?.coerceAtMost(reply.snapshot.maxMinutes)
                    refresh()
                }
                Reply.Denied -> {
                    if (sharedHandoff) {
                        report("reason=authority_denied")
                        detach()
                        panel.renderExtensionChoice(ExtensionChoiceControls.State.Hidden)
                    } else close("authority_denied")
                }
                Reply.Unavailable -> {
                    report("reason=query_unavailable;action=$action")
                    // A new visibility/resume refresh can retry. Failure alone never forfeits.
                    nextQueryAt = SystemClock.elapsedRealtime() + RETRY_THROTTLE_MILLIS
                    if (action != "select") refreshAfter(RETRY_THROTTLE_MILLIS)
                }
            }
        }
        timeout = Runnable { complete(Reply.Unavailable) }
        if (timeoutMillis == 0L) {
            complete(Reply.Unavailable)
            return
        }
        handler.postDelayed(timeout, timeoutMillis)
        val firstPresented = local?.presentedAt ?: presentedAt
        val openAt = queuedOpenAt
        if (!execute {
                val reply = call(action, minutes, firstPresented, openAt)
                handler.post { complete(reply) }
            }) complete(Reply.Unavailable)
    }

    private fun call(action: String, minutes: Int, firstPresented: Long = 0L, openAt: Long = 0L): Reply {
        val reply = runCatching {
            val extras = Bundle().apply {
                putString(RuleContract.KEY_EXTENSION_SESSION_ID, session)
                putString(RuleContract.KEY_PROCESS_SESSION_ID, processSession)
                putString(RuleContract.KEY_INCIDENT_ID, incident)
                putString(RuleContract.KEY_EXTENSION_ACTION, action)
                putInt(RuleContract.KEY_EXTENSION_MINUTES, minutes)
                putInt(RuleContract.KEY_EXTENSION_FLOW_VERSION, if (groupLocalRequest == null || sharedHandoff)
                    RuleContract.EXTENSION_FLOW_VERSION_UNTIMED else RuleContract.EXTENSION_FLOW_VERSION_LOCAL)
                putBoolean(RuleContract.KEY_EXTENSION_SHARED_HANDOFF, sharedHandoff)
                if (managerPresentation != null) {
                    val stamp = managerPresentation.invoke() ?: return Reply.Unavailable
                    putString(RuleContract.KEY_EXTENSION_MANAGER_PRESENTATION, stamp)
                }
                putLong(RuleContract.KEY_EXTENSION_PRESENTED_ELAPSED,
                    if (action == "open") openAt else firstPresented)
            }
            if (groupLocalRequest?.invoke(extras) == false) return Reply.Unavailable
            context.contentResolver.call(RuleContract.CONTENT_URI, RuleContract.METHOD_EXTENSION_OPPORTUNITY, target, extras)
        }.getOrNull() ?: return Reply.Unavailable
        if (!reply.getBoolean(RuleContract.KEY_OK)) {
            return if (reply.getString(RuleContract.KEY_MESSAGE) in TRANSIENT_FAILURES) Reply.Unavailable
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
        const val RETRY_THROTTLE_MILLIS = 2_000L
        val TRANSIENT_FAILURES = setOf("provider_exception", "extension_opportunity_unavailable", "authority_not_ready", "migration_not_ready",
            "stale_session", "group_usage_pending")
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

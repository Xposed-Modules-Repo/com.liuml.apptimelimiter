package com.liuml.apptimelimiter.ipc

import android.content.Context
import android.os.Bundle

/** Synchronous IPC; callers must dispatch these methods off the UI thread. */
class PreOpenGateClient(
    context: Context,
    private val packageName: String,
    private val trace: ((String) -> Unit)? = null,
) {
    private val resolver = context.contentResolver
    private val owners = linkedMapOf<String, Long>()

    private fun rememberOwner(token: String, bundle: Bundle?) {
        if (bundle?.getBoolean(RuleContract.KEY_OK, false) != true) return
        synchronized(owners) {
            owners.remove(token)
            owners[token] = bundle.getLong(RuleContract.KEY_GATE_OWNER_GENERATION, 0L)
            while (owners.size > 8) owners.remove(owners.keys.first())
        }
    }

    private fun call(method: String, extras: Bundle = Bundle()): Bundle? {
        val attempt = runCatching {
            resolver.call(RuleContract.CONTENT_URI, method, packageName, extras)
        }
        val result = attempt.getOrNull()
        if (result == null) {
            val detail = attempt.exceptionOrNull()?.javaClass?.simpleName ?: "empty"
            trace?.invoke("provider_call_failed;method=$method;detail=$detail")
        } else if (result.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION) == 0 &&
            method == RuleContract.METHOD_CREATE_PRE_OPEN_GATE
        ) {
            trace?.invoke("provider_reply_without_protocol;reason=${result.getString(RuleContract.KEY_MESSAGE).orEmpty()}")
        }
        return result
    }

    fun capabilities(): Bundle? = call(RuleContract.METHOD_GET_CONTROL_CAPABILITIES)

    fun issueControlEntryToken(): String? = call(RuleContract.METHOD_ISSUE_CONTROL_ENTRY_TOKEN)
        ?.takeIf { it.getBoolean(RuleContract.KEY_OK) }
        ?.getString(RuleContract.KEY_CONTROL_ENTRY_TOKEN)
        ?.takeIf { it.isNotBlank() }

    fun create(token: String, sessionId: String, maxPlanMillis: Long?, nonRoot: Boolean = false,
        extensionRound: String? = null): Bundle? {
        return call(RuleContract.METHOD_CREATE_PRE_OPEN_GATE, request(token).apply {
            putString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID, sessionId)
            putLong(RuleContract.KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS, maxPlanMillis ?: -1L)
            putBoolean(RuleContract.KEY_REQUEST_NON_ROOT_RULE_SNAPSHOT, nonRoot)
            extensionRound?.let { putString(RuleContract.KEY_PRE_OPEN_EXTENSION_ROUND, it) }
        })?.takeIf {
            // Older providers may return OK without implementing the ticket protocol.
            it.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 0) >= 2 &&
                (!it.getBoolean(RuleContract.KEY_OK, false) ||
                    (it.getString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN) == token &&
                        it.getString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID) == sessionId))
        }?.also { rememberOwner(token, it) }
    }

    internal fun createLegacy(token: String, sessionId: String, maxPlanMillis: Long?, waitSeconds: Long): Bundle? =
        call(RuleContract.METHOD_CREATE_PRE_OPEN_GATE, Bundle().apply {
            putString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN, token)
            putString(RuleContract.KEY_PRE_OPEN_GATE_SESSION_ID, sessionId)
            putLong(RuleContract.KEY_PRE_OPEN_GATE_MAX_PLAN_MILLIS, maxPlanMillis ?: -1L)
            putLong(RuleContract.KEY_PRE_OPEN_GATE_WAIT_SECONDS, waitSeconds)
        })

    internal fun cancelLegacy(token: String): Bundle? = call(RuleContract.METHOD_CANCEL_PRE_OPEN_GATE, request(token))

    fun read(token: String): Bundle? = call(RuleContract.METHOD_GET_PRE_OPEN_GATE, request(token))

    fun cancel(token: String): Bundle? {
        // A disposing embedded container must not cancel a newer external container's claim.
        // Reading a ticket does not transfer ownership to a new client instance.
        val owner = synchronized(owners) { owners[token] } ?: return null
        return identityRequest(token)?.let {
            it.putLong(RuleContract.KEY_GATE_OWNER_GENERATION, owner)
            call(RuleContract.METHOD_CANCEL_PRE_OPEN_GATE, it)
        }
    }

    fun claim(token: String, lease: Bundle? = null): Bundle? = identityRequest(token, lease)?.let {
        call(RuleContract.METHOD_CLAIM_PRE_OPEN_GATE, it)
    }?.also { rememberOwner(token, it) }

    fun submit(token: String, ownerGeneration: Long, requestId: String, action: String,
        durationMillis: Long, lease: Bundle? = null, extensionChoice: Boolean? = null): Bundle? = identityRequest(token, lease)?.let {
        it.putLong(RuleContract.KEY_GATE_OWNER_GENERATION, ownerGeneration)
        it.putString(RuleContract.KEY_GATE_REQUEST_ID, requestId)
        it.putString(RuleContract.KEY_PRE_OPEN_GATE_ACTION, action)
        it.putLong(RuleContract.KEY_PRE_OPEN_GATE_PLAN_MILLIS, durationMillis)
        it.remove(RuleContract.KEY_PRE_OPEN_EXTENSION_CHOICE)
        extensionChoice?.let { choice -> it.putBoolean(RuleContract.KEY_PRE_OPEN_EXTENSION_CHOICE, choice) }
        call(RuleContract.METHOD_SUBMIT_PRE_OPEN_GATE, it)
    }

    /** Empty requestId asks for the final ticket outcome, including completion by the manager UI. */
    fun query(token: String, requestId: String, lease: Bundle? = null): Bundle? = identityRequest(token, lease)?.let {
        it.putString(RuleContract.KEY_GATE_REQUEST_ID, requestId)
        call(RuleContract.METHOD_QUERY_PRE_OPEN_GATE_RESULT, it)
    }

    companion object {
        // Target-controller capability in the same-task bridge READY reply. Old targets omit it.
        const val KEY_READ_RECEIPT_ON_RESUME = "read_receipt_on_resume"
    }

    private fun request(token: String) = Bundle().apply {
        putString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN, token)
        putInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 2)
    }

    private fun identityRequest(token: String, lease: Bundle? = null): Bundle? = (lease ?: read(token))?.takeIf {
        it.getBoolean(RuleContract.KEY_OK, false) && it.getInt(RuleContract.KEY_CONTROL_PROTOCOL_VERSION, 0) >= 2
            && it.getString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN) == token
    }?.let { Bundle(it).apply { putString(RuleContract.KEY_PRE_OPEN_GATE_TOKEN, token) } }
}

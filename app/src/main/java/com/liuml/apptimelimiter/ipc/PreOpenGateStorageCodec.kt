package com.liuml.apptimelimiter.ipc

import org.json.JSONArray
import org.json.JSONObject

/**
 * Decodes one `state` row of the manager database.
 *
 * Rows are JSON envelopes written by [ManagerControlDatabase]; rows written before that codec
 * existed (or finished by a crashed writer) hold plain values. A single such row used to make
 * `getAll()` throw [org.json.JSONException], which surfaced as a failed `create_pre_open_gate`
 * call and degraded every pre-open prompt to `ticket_rejected`. Decoding therefore never throws:
 * a non-JSON row is returned as a plain string, and a malformed envelope is reported as a reason.
 */
object PreOpenGateStorageCodec {

    sealed interface Decoded {
        val value: Any?
        val problem: String?
    }

    data class Ok(override val value: Any?) : Decoded {
        override val problem: String? get() = null
    }

    data class Legacy(override val value: String) : Decoded {
        override val problem: String get() = "not_json"
    }

    data class Corrupt(override val problem: String) : Decoded {
        override val value: Any? get() = null
    }

    fun decode(raw: String?): Decoded {
        if (raw == null) return Corrupt("null_row")
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return Legacy(raw)
        return runCatching {
            when (json.getString("type")) {
                "set" -> json.getJSONArray("value").let { array ->
                    (0 until array.length()).map { array.getString(it) }.toSet()
                }
                "int" -> json.getInt("value")
                "long" -> json.getLong("value")
                "float" -> json.getDouble("value").toFloat()
                "boolean" -> json.getBoolean("value")
                else -> json.getString("value")
            }
        }.fold(onSuccess = { Ok(it) }, onFailure = { Corrupt("bad_codec:" + it.javaClass.simpleName) })
    }

    /** Envelope used by [ManagerControlDatabase] writers; kept here so tests can round-trip it. */
    fun encode(type: String, value: Any?): String = when {
        type == "set" -> JSONObject().put("type", type)
            .put("value", JSONArray((value as? Set<*>)?.filterIsInstance<String>().orEmpty())).toString()
        else -> JSONObject().put("type", type).put("value", value).toString()
    }
}

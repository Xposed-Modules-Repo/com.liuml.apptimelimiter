package com.liuml.apptimelimiter.backup

/** A baseline is learned only from a verified upload or an identical remote configuration. */
internal object WebDavWritePolicy {
    data class Version(val etag: String, val fingerprint: String)
    sealed interface Decision {
        data class Put(val header: String, val value: String) : Decision
        data object Unchanged : Decision
        data class Reject(val reason: String) : Decision
    }

    fun strongEtag(value: String?): String? = value?.takeIf {
        it.length in 2..512 && it.first() == '"' && it.last() == '"' &&
            it.substring(1, it.lastIndex).all { c -> c.code == 0x21 || c.code in 0x23..0x7e || c.code in 0x80..0xff }
    }

    fun decide(local: String, remote: Version?, baseline: Version?): Decision {
        if (remote == null) return Decision.Put("If-None-Match", "*")
        // Identical content is the one case that needs no conditional write, so it must be
        // reported as Unchanged even when the server exposes only a weak or missing ETag.
        // Requiring a strong ETag first turned a healthy "already in sync" state into a
        // failure on such servers.
        if (remote.fingerprint == local) return Decision.Unchanged
        val etag = strongEtag(remote.etag) ?: return Decision.Reject("webdav_strong_etag_required")
        if (baseline == null || baseline != remote) return Decision.Reject("webdav_conflict")
        return Decision.Put("If-Match", etag)
    }

    fun requireWriteSuccess(status: Int) {
        check(status !in setOf(409, 412)) { "webdav_conflict" }
        check(status in setOf(200, 201, 204)) { "webdav_http_$status" }
    }
}

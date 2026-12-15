package com.liuml.apptimelimiter.security

import android.content.SharedPreferences
import org.json.JSONObject

/** Authenticated transport ownership, not a claim that Android independently attests window focus.
 * Hook emits this capability only from its resumed/focused Activity path after PIN handoff.
 * The manager's accessibility adapter supplies in-process evidence instead.
 */
class ControlResumeEvidence(
    private val prefs: SharedPreferences,
    private val boot: Int,
    private val processAlive: (Int) -> Boolean = ::processMayBeAlive,
) {
    private var healthy = true
    @Synchronized fun register(session: String, pkg: String, uid: Int, pid: Int, now: Long): String? {
        if (!healthy || session.isBlank() || session.length > 160 || boot < 0 || pid <= 0 || uid < 0 ||
            !com.liuml.apptimelimiter.core.PackageNamePolicy.isValid(pkg)) return null
        if (!prune()) return null
        val existing = read(pkg)
        if (existing != null && existing.optString("session") == session && existing.optInt("uid") == uid &&
            existing.optInt("pid") == pid && existing.optInt("boot") == boot) return existing.optString("capability")
        if (!prefs.contains(pkg) && prefs.all.size >= 128) return null
        val capability = java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID().toString()
        val value = JSONObject().put("session", session).put("uid", uid).put("pid", pid).put("boot", boot)
            .put("capability", capability).put("created", now)
        val previous = prefs.getString(pkg, null)
        return if (prefs.edit().putString(pkg, value.toString()).commit()) capability else {
            healthy = false
            runCatching { prefs.edit().putString(pkg, previous).commit() }
            null
        }
    }

    @Synchronized fun matches(session: String, pkg: String, uid: Int, pid: Int, capability: String): Boolean {
        val r = read(pkg) ?: return false
        return healthy && capability.isNotBlank() && r.optInt("boot") == boot && r.optString("session") == session &&
            r.optInt("uid") == uid && r.optInt("pid") == pid && r.optString("capability") == capability
    }

    private fun prune(): Boolean {
        val stale = prefs.all.keys.filter { pkg ->
            val value = read(pkg)
            value == null || value.optInt("boot", -1) != boot ||
                value.optInt("pid", -1) <= 0 || value.optInt("uid", -1) < 0 ||
                value.optString("session").isBlank() || value.optString("capability").isBlank() ||
                !processAlive(value.optInt("pid"))
        }
        if (stale.isEmpty()) return true
        val editor = prefs.edit()
        stale.forEach(editor::remove)
        if (!editor.commit()) healthy = false
        return healthy
    }

    private fun read(pkg: String): JSONObject? = runCatching { JSONObject(prefs.getString(pkg, null) ?: return null) }.getOrNull()

    companion object {
        private fun processMayBeAlive(pid: Int): Boolean = try {
            // Signal 0 only checks existence/permission. EPERM is not evidence of a dead owner.
            android.system.Os.kill(pid, 0)
            true
        } catch (error: android.system.ErrnoException) {
            error.errno != android.system.OsConstants.ESRCH
        } catch (_: Exception) {
            true
        }
        @Volatile private var accessibilityEvidence: Triple<String, String, Long>? = null
        fun reportAccessibilityForeground(pkg: String, session: String, now: Long) {
            accessibilityEvidence = Triple(pkg, session, now)
        }
        fun accessibilityMatches(pkg: String, session: String, now: Long): Boolean = accessibilityEvidence?.let {
            it.first == pkg && it.second == session && now - it.third in 0L..1_000L
        } == true
    }
}

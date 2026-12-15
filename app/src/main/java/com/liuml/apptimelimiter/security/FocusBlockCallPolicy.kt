package com.liuml.apptimelimiter.security

/**
 * REV-C4 / A-25: who may make the focus block page visible.
 *
 * The page itself stays exported because the LSPosed hook starts it from inside the target
 * process, and `android:exported="false"` would silently disable every focus block on that path;
 * a signature permission cannot help either, because the hook runs under a foreign app's UID and
 * the platform only grants signature permissions to apps signed with our certificate. The
 * enforceable rule left is caller attestation:
 *
 *  * the package named in the intent itself (the hooked target app), or
 *  * this app (the accessibility fallback starts it in-process).
 *
 * A shell `am start`, a replayed intent handed over by an unrelated app, or any other package is
 * rejected before the page touches the authority. When the platform cannot attest the caller at
 * all (`null`) the launch is allowed, because refusing would break every real focus block; that
 * case is recorded by the caller rather than silently trusted.
 */
object FocusBlockCallPolicy {
    fun isTrusted(caller: String?, expectedPackage: String, selfPackage: String): Boolean {
        if (caller.isNullOrBlank()) return true
        return caller == expectedPackage || caller == selfPackage
    }

    /** True when the platform refused to name a caller and the page had to fall back to trust. */
    fun isUnattested(caller: String?): Boolean = caller.isNullOrBlank()
}

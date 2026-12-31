package com.liuml.apptimelimiter.localization

import android.content.Context
import android.content.res.Resources
import com.liuml.apptimelimiter.data.AppLanguageMode
import com.liuml.apptimelimiter.data.RuleRepository
import java.util.Locale

/**
 * Single answer to "does this screen speak English?".
 *
 * Before REV-C3 every screen derived the answer itself with
 * `resources.configuration.locales[0].language == "en"` (a few used `!= "zh"`), so the two forms
 * disagreed for every third language and none of them honoured the appearance toggle. This mirrors
 * [AppLocaleController.resolvedLanguage] and adds the settings lookup, because an explicit
 * language mode must win over the system locale.
 *
 * It lives in `localization/` rather than `ui/` so `security/` (biometric prompts) can use it
 * without depending on the presentation layer.
 */
object UiLanguage {
    private const val MODE_TTL_MILLIS = 1_000L

    @Volatile private var cachedMode: AppLanguageMode? = null
    @Volatile private var cachedAtMillis = 0L

    /** Replaceable so a caller (or a test) never depends on a hard-wired clock. */
    @Volatile internal var elapsedRealtime: () -> Long = { android.os.SystemClock.elapsedRealtime() }

    /** Language mode from global settings, cached briefly: it is read from composition. */
    fun mode(context: Context): AppLanguageMode {
        val now = elapsedRealtime()
        val cached = cachedMode
        if (cached != null && now - cachedAtMillis in 0..MODE_TTL_MILLIS) return cached
        val fresh = RuleRepository(context.applicationContext).getGlobalSettings().languageMode
        cachedMode = fresh
        cachedAtMillis = now
        return fresh
    }

    fun isEnglish(context: Context): Boolean =
        isEnglish(mode(context), Resources.getSystem().configuration.locales.get(0)?.language)

    /** Same answer for a mode the caller already holds (e.g. from a settings snapshot). */
    fun isEnglish(mode: AppLanguageMode, context: Context): Boolean =
        isEnglish(mode, Resources.getSystem().configuration.locales.get(0)?.language)

    /** Resolve startup wording without opening the rule repository or trusting launch data. */
    internal fun startupEnglish(
        mode: AppLanguageMode?,
        activityLanguage: String?,
        systemLanguage: String? = Resources.getSystem().configuration.locales.get(0)?.language,
    ): Boolean = if (mode != null) isEnglish(mode, systemLanguage)
        else isEnglish(AppLanguageMode.SYSTEM, activityLanguage ?: systemLanguage)

    /**
     * Pure part, unit tested. Mirrors [AppLocaleController.resolvedLanguage]: an explicit mode
     * wins, `SYSTEM` follows the system locale and treats anything that is not Chinese as English
     * (a missing locale therefore means English, exactly like the controller).
     */
    fun isEnglish(mode: AppLanguageMode, systemLanguage: String?): Boolean = when (mode) {
        AppLanguageMode.ENGLISH -> true
        AppLanguageMode.SIMPLIFIED_CHINESE -> false
        AppLanguageMode.SYSTEM -> systemLanguage?.lowercase(Locale.ROOT) != Locale.CHINESE.language
    }
}

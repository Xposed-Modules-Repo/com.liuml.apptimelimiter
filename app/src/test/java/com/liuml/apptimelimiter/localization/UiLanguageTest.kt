package com.liuml.apptimelimiter.localization

import com.liuml.apptimelimiter.data.AppLanguageMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * REV-C3 / A-28: every screen used to answer "English?" itself with
 * `configuration.locales[0].language == "en"` (some used `!= "zh"`). The explicit appearance
 * setting must win over the system locale, and `SYSTEM` must agree with
 * [AppLocaleController.resolvedLanguage].
 */
class UiLanguageTest {
    @Test
    fun explicitEnglishWinsOverAChineseSystemLocale() {
        assertTrue(UiLanguage.isEnglish(AppLanguageMode.ENGLISH, "zh"))
        assertTrue(UiLanguage.isEnglish(AppLanguageMode.ENGLISH, null))
    }

    @Test
    fun explicitChineseWinsOverAnEnglishSystemLocale() {
        assertFalse(UiLanguage.isEnglish(AppLanguageMode.SIMPLIFIED_CHINESE, "en"))
        assertFalse(UiLanguage.isEnglish(AppLanguageMode.SIMPLIFIED_CHINESE, null))
    }

    @Test
    fun systemModeFollowsTheSystemLocaleForEveryThirdLanguage() {
        assertTrue(UiLanguage.isEnglish(AppLanguageMode.SYSTEM, "en"))
        assertTrue(UiLanguage.isEnglish(AppLanguageMode.SYSTEM, "ja"))
        assertFalse(UiLanguage.isEnglish(AppLanguageMode.SYSTEM, "zh"))
        assertFalse(UiLanguage.isEnglish(AppLanguageMode.SYSTEM, "ZH"))
    }

    @Test
    fun unknownSystemLocaleFallsBackToEnglishLikeTheLocaleController() {
        // AppLocaleController treats a missing locale as "not Chinese", i.e. English.
        assertTrue(UiLanguage.isEnglish(AppLanguageMode.SYSTEM, null))
    }

    @Test
    fun startupLanguageUsesReadableAppModeEvenWhenTheActivityUsesAnotherLanguage() {
        assertTrue(UiLanguage.startupEnglish(AppLanguageMode.ENGLISH, "zh", "zh"))
        assertFalse(UiLanguage.startupEnglish(AppLanguageMode.SIMPLIFIED_CHINESE, "en", "en"))
        assertFalse(UiLanguage.startupEnglish(AppLanguageMode.SYSTEM, "en", "zh"))
        assertTrue(UiLanguage.startupEnglish(AppLanguageMode.SYSTEM, "zh", "en"))
    }

    @Test
    fun startupLanguageFallsBackToTheEffectiveActivityLocaleThenTheSystem() {
        assertTrue(UiLanguage.startupEnglish(null, "en", "zh"))
        assertFalse(UiLanguage.startupEnglish(null, "zh", "en"))
        assertFalse(UiLanguage.startupEnglish(null, null, "zh"))
        assertTrue(UiLanguage.startupEnglish(null, null, "ja"))
        assertTrue(UiLanguage.startupEnglish(null, null, null))
    }
}

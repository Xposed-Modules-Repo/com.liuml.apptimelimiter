package com.liuml.apptimelimiter

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.core.SessionPlanUsagePolicy
import com.liuml.apptimelimiter.core.UsageEmphasis
import com.liuml.apptimelimiter.core.UsageLine
import com.liuml.apptimelimiter.data.AppLanguageMode
import com.liuml.apptimelimiter.localization.AppLocaleController
import com.liuml.apptimelimiter.ui.UsageLineText
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RestrictionUsageLocaleInstrumentedTest {
    private val zero = UsageLine(SessionPlanUsagePolicy.KEY_QUOTA_REMAINING, listOf("0:00"),
        UsageEmphasis.WARNING, depleted = true)
    private val missing = UsageLine.missing(SessionPlanUsagePolicy.KEY_GROUP_DAILY)
    private val positive = UsageLine(SessionPlanUsagePolicy.KEY_QUOTA_REMAINING, listOf("12:34"))

    @Test fun englishBaseCanRenderChineseThenEnglishOnTheSameContext() =
        assertBothPageLanguages(AppLanguageMode.ENGLISH, "en", "0:00 left", firstEnglish = false)

    @Test fun chineseBaseCanRenderEnglishThenChineseOnTheSameContext() =
        assertBothPageLanguages(AppLanguageMode.SIMPLIFIED_CHINESE, "zh", "剩余 0:00", firstEnglish = true)

    private fun assertBothPageLanguages(mode: AppLanguageMode, baseLanguage: String, baseZero: String,
        firstEnglish: Boolean) {
        val context = AppLocaleController.wrap(InstrumentationRegistry.getInstrumentation().targetContext, mode)
        listOf(firstEnglish, !firstEnglish).forEach { pageEnglish ->
            val resources = LimitBlockActivity.restrictionUsageResources(context, pageEnglish)
            assertEquals(
                if (pageEnglish) listOf("0:00 left", "Group today: usage data unavailable", "12:34 left")
                else listOf("剩余 0:00", "分组今日用量暂不可用", "剩余 12:34"),
                listOf(zero, missing, positive).map { UsageLineText.format(resources, it) },
            )
            assertEquals(baseLanguage, context.resources.configuration.locales[0].language)
            assertEquals(baseZero, UsageLineText.format(context.resources, zero))
        }
    }
}

package com.liuml.apptimelimiter.update

import java.util.concurrent.RejectedExecutionException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpdateFailureRecoveryTest {
    @Test fun preparationFailureCompletesSubscribersAndAllowsRetry() {
        val tasks = mutableListOf<() -> Unit>()
        val results = mutableListOf<String>()
        val runner = UpdateCheckRunner<String>({ tasks += it }, { it() }, { "error:${it.message}" })
        runner.check({ error("settings_unreadable") }, results::add)
        runner.check({ error("must_join_first_request") }, results::add)
        tasks.removeAt(0)()
        assertEquals(listOf("error:settings_unreadable", "error:settings_unreadable"), results)
        assertFalse(runner.isRunning())
        runner.check({ "retry_ok" }, results::add)
        tasks.removeAt(0)()
        assertEquals("retry_ok", results.last())
    }

    @Test fun executorRejectionDoesNotPoisonNextCheck() {
        var reject = true
        val results = mutableListOf<String>()
        val runner = UpdateCheckRunner<String>({ if (reject) throw RejectedExecutionException() else it() }, { it() }, { "error" })
        runner.check({ "first" }, results::add)
        assertFalse(runner.isRunning())
        reject = false
        runner.check({ "second" }, results::add)
        assertEquals(listOf("error", "second"), results)
    }

    @Test fun dispatcherFailureAndLateDuplicateDeliveryCannotConsumeReentrantRetry() {
        val deliveries = mutableListOf<() -> Unit>()
        val results = mutableListOf<String>()
        val runner = UpdateCheckRunner<String>({ it() }, { deliveries += it; throw RejectedExecutionException() }, { "error" })
        runner.check({ "first" }) {
            results += it
            runner.check({ "retry" }, results::add)
        }
        deliveries.forEach { it() }
        assertEquals(listOf("first", "retry"), results)
        assertFalse(runner.isRunning())
    }

    @Test fun publishedMigrationPageWithoutPinnedVersionSelectsModern64() {
        val page = JSONArray().put(release(52, "0.11.13", "app-migration.apk"))
            .put(release(63, "0.11.24")).put(release(64, "0.11.25"))
        val result = selectModernMigrationRelease(page, false) as UpdateCheckResult.Available
        assertEquals("64-0.11.25", result.release.version)
    }

    @Test fun migrationSelectionRejectsPreviewWrongFlavorAndUntrustedAssets() {
        val page = JSONArray().put(release(70, "0.12.0").put("prerelease", true))
            .put(release(69, "0.12.0").put("draft", true))
            .put(release(68, "0.11.29", "app-legacy.apk"))
            .put(release(67, "0.11.28", "app-migration.apk"))
            .put(release(66, "0.11.27", url = "https://example.com/app.apk"))
            .put(release(65, "0.11.26").put("assets", JSONArray()))
            .put(release(64, "0.11.25"))
        assertEquals("64-0.11.25", (selectModernMigrationRelease(page, true) as UpdateCheckResult.Available).release.version)
    }

    @Test fun missingCompatibleMigrationReleaseIsAnErrorNotUpToDate() {
        assertTrue(selectModernMigrationRelease(JSONArray(), false) is UpdateCheckResult.Error)
        assertTrue(selectModernMigrationRelease(JSONArray().put(release(52, "0.11.13")), true) is UpdateCheckResult.Error)
    }

    private fun release(code: Int, version: String, asset: String = "app.apk",
                        url: String = "$OFFICIAL_REPOSITORY_URL/releases/download/$code-$version/$asset") = JSONObject()
        .put("tag_name", "$code-$version").put("draft", false).put("prerelease", false)
        .put("assets", JSONArray().put(JSONObject().put("name", asset).put("browser_download_url", url)))
}

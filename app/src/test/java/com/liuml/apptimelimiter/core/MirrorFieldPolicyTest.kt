package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A4 P1-2：世界可读镜像白名单的边界。
 *
 * 这里断言的是“哪些键会写进任何人都能读的 `rules` 文件”。放宽一条等于把私有材料
 * 暴露给同设备任意应用，所以每条用例都写明它守的是哪一类泄漏。
 */
class MirrorFieldPolicyTest {

    @Test
    fun knownRuleFieldsAreMirrored() {
        assertTrue(MirrorFieldPolicy.isAllowed("rule.com.example.app.limit_seconds"))
        assertTrue(MirrorFieldPolicy.isAllowed("rule.com.example.app.daily_limit_seconds"))
        assertTrue(MirrorFieldPolicy.isAllowed("rule.com.example.app.schedule_windows"))
        assertTrue(MirrorFieldPolicy.isAllowed("rule.com.example.app.runtime_revision"))
        // 旧 Hook 在 R1 仍从镜像读每应用冷却，删早了会让冷却在升级瞬间失效。
        assertTrue(MirrorFieldPolicy.isAllowed("rule.com.example.app.runtime_cooldown_ends_at"))
    }

    @Test
    fun unknownRuleFieldsAreDenied() {
        assertFalse(MirrorFieldPolicy.isAllowed("rule.com.example.app.child_lock_pin"))
        assertFalse(MirrorFieldPolicy.isAllowed("rule.com.example.app.salt"))
        assertFalse(MirrorFieldPolicy.isAllowed("rule.com.example.app.verifier"))
        assertFalse(MirrorFieldPolicy.isAllowed("rule.com.example.app.some_future_field"))
    }

    @Test
    fun parentAuthRuntimeIsNeverMirrored() {
        assertFalse(MirrorFieldPolicy.isAllowed("runtime.parent_auth.daily.unlock_count"))
        assertFalse(MirrorFieldPolicy.isAllowed("runtime.parent_auth.challenge.token"))
        assertFalse(MirrorFieldPolicy.isAllowed("runtime.parent_auth.override.expires_at"))
    }

    @Test
    fun extensionRuntimeStaysForR1() {
        // R1 只收紧家长授权画像；扩展运行时等旧 Hook 被覆盖后再裁。
        assertTrue(MirrorFieldPolicy.isAllowed("runtime.extension.session.remaining_ms"))
        assertTrue(MirrorFieldPolicy.isAllowed("runtime.extension.daily.used_count"))
    }

    @Test
    fun deviceKeysAreNeverMirrored() {
        assertFalse(MirrorFieldPolicy.isAllowed("device.parent_auth.state"))
        assertFalse(MirrorFieldPolicy.isAllowed("device.protection_generation"))
    }

    @Test
    fun globalWhitelistIsClosedAndDisjointFromExclusions() {
        assertTrue(MirrorFieldPolicy.isAllowed("global.child_lock_enabled"))
        assertTrue(MirrorFieldPolicy.isAllowed("global.language_mode"))
        assertTrue(MirrorFieldPolicy.isAllowed("global.pomodoro_config"))

        // 诊断/更新/图标/兼容模式这些只服务管理端，镜像里不出现。
        assertFalse(MirrorFieldPolicy.isAllowed("global.diagnostics_enabled"))
        assertFalse(MirrorFieldPolicy.isAllowed("global.automatic_update_check_enabled"))
        assertFalse(MirrorFieldPolicy.isAllowed("global.launcher_icon_hidden"))

        // 名单里没登记的新键一律不写：默认失败关闭。
        assertFalse(MirrorFieldPolicy.isAllowed("global.brand_new_setting"))

        val overlap = MirrorFieldPolicy.ALLOWED_GLOBAL_KEYS
            .intersect(MirrorFieldPolicy.NOT_MIRRORED_GLOBAL_KEYS)
        assertTrue("允许与排除名单不得重叠：$overlap", overlap.isEmpty())
        MirrorFieldPolicy.ALLOWED_GLOBAL_KEYS.forEach { key ->
            assertTrue("$key 在允许名单里却被判定拒绝", MirrorFieldPolicy.isAllowed(key))
        }
        MirrorFieldPolicy.NOT_MIRRORED_GLOBAL_KEYS.forEach { key ->
            assertFalse("$key 在排除名单里却被判定允许", MirrorFieldPolicy.isAllowed(key))
        }
    }

    @Test
    fun storageMarkersAndPackageIndexAreMirrored() {
        // 这些键是目标进程选镜像/缓存的前提，缺了会让旧进程读不到规则。
        assertTrue(MirrorFieldPolicy.isAllowed("storage.initialized"))
        assertTrue(MirrorFieldPolicy.isAllowed("storage.primary_initialized"))
        assertTrue(MirrorFieldPolicy.isAllowed("storage.ruleset_generation"))
        assertTrue(MirrorFieldPolicy.isAllowed("configured_packages"))
        assertTrue(MirrorFieldPolicy.isAllowed("group_ids"))
        assertTrue(MirrorFieldPolicy.isAllowed(MirrorFieldPolicy.KEY_MIRROR_SCHEMA))
    }

    @Test
    fun packageGroupIndexNeedsAPackageName() {
        assertTrue(MirrorFieldPolicy.isAllowed("package_group.com.example.app"))
        assertTrue(MirrorFieldPolicy.isAllowed("package_group_version.com.example.app"))
        assertFalse(MirrorFieldPolicy.isAllowed("package_group."))
        assertFalse(MirrorFieldPolicy.isAllowed("package_group"))
    }

    @Test
    fun projectionKeepsOnlyAllowedKeysAndReportsTheRest() {
        val values = mapOf<String, Any>(
            "rule.com.example.app.enabled" to true,
            "runtime.parent_auth.daily.unlock_count" to 3,
            "device.token" to "secret",
            "global.language_mode" to "SYSTEM",
            "mystery" to 1,
        )
        val projection = MirrorFieldPolicy.project(values)

        assertEquals(setOf("rule.com.example.app.enabled", "global.language_mode"), projection.keys)
        assertEquals(
            listOf("device.token", "mystery", "runtime.parent_auth.daily.unlock_count"),
            MirrorFieldPolicy.deniedKeys(values),
        )
    }

    @Test
    fun savedOffAndOnAreProjectedWithoutRevealingPrivateExtensionSettings() {
        for (allowed in listOf(false, true)) {
            val projection = MirrorFieldPolicy.project(mapOf(
                "global.extension_enabled" to allowed,
                "global.extension_seconds" to 2L,
                "global.extension_daily_limit" to 3L,
                "global.extension_session_limit" to 4L,
                "global.extension_free_daily_limit" to 5L,
                "runtime.parent_auth.ticket" to "private",
                "configured_packages" to setOf("example.app.enabled", "example.app.optout"),
                "rule.example.app.optout.allow_ordinary_extension" to false,
            ))
            assertEquals(allowed, projection["rule.example.app.enabled.plan_extension_capability_v1"])
            assertEquals(false, projection["rule.example.app.optout.plan_extension_capability_v1"])
            assertFalse(projection.keys.any { it.startsWith("global.extension_") })
            assertFalse(projection.containsKey("runtime.parent_auth.ticket"))
        }
    }

    @Test
    fun onlyAnAuthoritativeDefaultCanSupplyAValueWhenTheOldKeyIsMissing() {
        val derived = "rule.example.app.plan_extension_capability_v1"
        val configured = mapOf("configured_packages" to setOf("example.app"))
        assertNull(MirrorFieldPolicy.project(emptyMap<String, Any>())[derived])
        assertEquals(true, MirrorFieldPolicy.project(configured)[derived])
        assertEquals(true, MirrorFieldPolicy.project(configured + (derived to false))[derived])
        assertNull(MirrorFieldPolicy.project(mapOf(
            derived to true,
            "configured_packages" to setOf("example.app"),
            "global.extension_enabled" to "invalid",
        ))[derived])
    }

    @Test
    fun capabilityReaderDistinguishesMissingWrongTypeAndDifferentVersionFromEitherBoolean() {
        val pkg = "example.app"
        val key = "rule.$pkg.plan_extension_capability_v1"
        fun read(values: Map<String, Any>): Boolean? =
            MirrorFieldPolicy.readPlanExtensionCapability(pkg) { candidate, default ->
                (values[candidate] as Boolean?) ?: default
            }

        assertNull(read(emptyMap()))
        assertNull(read(mapOf("rule.$pkg.plan_extension_capability_v2" to true)))
        assertNull(read(mapOf(key to "true")))
        assertNull(read(mapOf(key to 1)))
        assertEquals(false, read(mapOf(key to false)))
        assertEquals(true, read(mapOf(key to true)))
    }

    @Test
    fun groupOverridesPersonalOptOutOnlyWhenItsIndexedMembershipExists() {
        val input = mapOf(
            "configured_packages" to setOf("example.app"),
            "rule.example.app.allow_ordinary_extension" to false,
            "package_group.example.app" to "group",
            "group.group.name" to "fixture",
        )
        val derived = "rule.example.app.plan_extension_capability_v1"
        assertEquals(false, MirrorFieldPolicy.project(input)[derived])
        val members = input + ("group.group.packages" to setOf("example.app"))
        assertEquals(true, MirrorFieldPolicy.project(members)[derived])
        assertEquals(false, MirrorFieldPolicy.project(members + ("global.extension_enabled" to false))[derived])
    }

    @Test
    fun emptyMirrorStillCarriesASchema() {
        assertEquals(MirrorFieldPolicy.SCHEMA, MirrorFieldPolicy.schemaFor(emptyList()))
        assertEquals(MirrorFieldPolicy.SCHEMA, MirrorFieldPolicy.schemaFor(setOf("global.language_mode")))
    }

    /**
     * A4 P1-2 收尾：`unregisteredDeniedKeys` 只报“忘了登记”的键。
     *
     * 刻意不进镜像的键（`NOT_MIRRORED_GLOBAL_KEYS`）与 `mirror_schema` 不算噪音；
     * 真正危险的是新写的 `global.*` / 新前缀没登记——那才是会静默漏进镜像或静默被裁的那类。
     */
    @Test
    fun unregisteredDeniedKeysOnlyReportKeysNobodyRegistered() {
        val values = mapOf(
            "global.open_usage_tip_enabled" to true,       // 显式登记为“不进镜像”
            "mirror_schema" to 1,                          // 镜像自身元数据
            "global.brand_new_flag" to true,               // 忘了登记
            "rule.com.example.app.daily_limit_seconds" to 600L, // 允许（真实后缀，见 RuleRepository 写点）
        )

        val reported = MirrorFieldPolicy.unregisteredDeniedKeys(values)

        assertEquals(listOf("global.brand_new_flag"), reported)
        assertTrue("故意排除的键不该出现在告警里", "global.open_usage_tip_enabled" !in reported)
        assertTrue("允许的键不该出现在告警里", "rule.com.example.app.daily_limit_seconds" !in reported)
    }
}

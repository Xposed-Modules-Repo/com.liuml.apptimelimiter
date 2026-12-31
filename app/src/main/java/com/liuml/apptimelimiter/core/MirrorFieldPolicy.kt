package com.liuml.apptimelimiter.core

/**
 * A4 P1-2 / R1：世界可读规则镜像 `rules` 的字段白名单。
 *
 * 镜像文件对同设备任意应用可读（`MODE_WORLD_READABLE` 或 LSPosed 的跨进程偏好区），
 * 所以只允许写“Hook 判定真正需要的键”。判定依据是 Hook 通过 `XSharedPreferences`
 * 的读点，加上存储引导需要的标记；**不在白名单里的一律不写**。
 *
 * 当前是 R1 口径（只收紧、不删旧键）：
 * - `runtime.parent_auth.*`（家长解锁画像）从本次起不再镜像；
 * - `runtime.extension.*` 与 `group.<gid>.runtime_cooldown*` 暂时保留，等旧 Hook 被覆盖
 *   后的 R2 再裁（见 `docs/audit-20261119/A4-数据与状态-方案.md` §2.3/§2.4）。
 *
 * Modern 的权威规则在私有规则库中，镜像始终由白名单投影生成。
 */
object MirrorFieldPolicy {

    /** 镜像 schema：R1 = 1。R2 收紧时需要它来区分“旧版全量镜像”。 */
    const val SCHEMA: Int = 1

    /** 写进镜像的 schema 标记键；它只存在于镜像，不写 `rules_manager`。 */
    const val KEY_MIRROR_SCHEMA: String = "mirror_schema"
    /** Public rendering hint, never a grant. The suffix distinguishes pre-projection mirrors. */
    const val PLAN_EXTENSION_CAPABILITY_V1: String = "plan_extension_capability_v1"
    fun planExtensionCapabilityKey(packageName: String): String =
        "$PREFIX_RULE$packageName.$PLAN_EXTENSION_CAPABILITY_V1"

    fun readPlanExtensionCapability(
        packageName: String,
        getBoolean: (key: String, defaultValue: Boolean) -> Boolean,
    ): Boolean? = runCatching {
        val key = planExtensionCapabilityKey(packageName)
        // Opposite defaults distinguish an absent key from either stored Boolean value.
        val value = getBoolean(key, false)
        val confirmed = getBoolean(key, true)
        value.takeIf { it == confirmed }
    }.getOrNull()

    const val KEY_RETAINED_PORTABLE_PACKAGES = "storage.portable_retained_packages"

    const val PREFIX_RULE: String = "rule."
    const val PREFIX_GROUP: String = "group."
    const val PREFIX_PACKAGE_GROUP: String = "package_group."
    const val PREFIX_PACKAGE_GROUP_VERSION: String = "package_group_version."
    const val PREFIX_EXTENSION_RUNTIME: String = "runtime.extension."
    const val PREFIX_PARENT_AUTH_RUNTIME: String = "runtime.parent_auth."
    const val PREFIX_DEVICE: String = "device."
    /** 当日用量的镜像投影（见 [MirrorUsagePolicy]）：只在测量新鲜时写入，过期即删除。 */
    const val PREFIX_RUNTIME_USAGE: String = MirrorUsagePolicy.PREFIX_RUNTIME_USAGE

    /** 顶层精确键：迁移与 `knownPackages` 需要，`prepareRuleStorage` 也依赖这些标记。 */
    val EXACT_KEYS: Set<String> = setOf(
        "configured_packages",
        "group_ids",
        "storage.ruleset_generation",
        "storage.initialized",
        "storage.primary_initialized",
        KEY_MIRROR_SCHEMA,
    )

    /**
     * `rule.<pkg>.<suffix>` 允许的后缀。
     *
     * 这份集合直接对照 `RuleRepository` 的写点（`"${prefix}..."` 的字面后缀）与 Hook 读点；
     * 新增规则字段必须先在这里登记，否则守卫测试会红。
     */
    val RULE_SUFFIXES: Set<String> = setOf(
        "version",
        "enabled",
        "limit_seconds",
        "mode",
        "name",
        "packages",
        "daily_enabled",
        "daily_limit_seconds",
        "daily_reduction",
        "daily_launch_limit_enabled",
        "daily_launch_limit",
        "per_launch_enabled",
        "per_launch_limit_seconds",
        "allow_ordinary_extension",
        PLAN_EXTENSION_CAPABILITY_V1,
        "session_planning_enabled",
        "pre_open_skip_allowed",
        "pre_open_wait_enabled",
        "pre_open_wait_seconds",
        "pre_open_wait_step_seconds",
        "pre_open_wait_max_seconds",
        "pre_open_wait_escalation_enabled",
        "schedule_enabled",
        "schedule_mode",
        "schedule_windows",
        "cooldown_enabled",
        "cooldown_seconds",
        "runtime_revision",
        // R1：旧 Hook 的每应用冷却/会话运行期仍从镜像读，R2 才裁。
        "runtime_cooldown_boot_count",
        "runtime_cooldown_ends_at",
        "runtime_cooldown_ends_elapsed_at",
        "runtime_cooldown_handled_incidents",
        "runtime_cooldown_incident",
        "runtime_cooldown_source_package",
        "runtime_cooldown_started_at",
        "runtime_cooldown_started_elapsed_at",
        "runtime_session_boot_count",
        "runtime_session_group_version",
        "runtime_session_handled_segments",
        "runtime_session_id",
        "runtime_session_inactive_elapsed_ms",
        "runtime_session_member_revision",
        "runtime_session_owner",
        "runtime_session_owner_seen_elapsed_ms",
        "runtime_session_used_ms",
    )

    /** `group.<gid>.<suffix>` 允许的后缀（分组配置 + 修订号 + R1 运行期冷却）。 */
    val GROUP_SUFFIXES: Set<String> = setOf(
        "version",
        "name",
        "packages",
        "enabled",
        "daily_enabled",
        "daily_limit_seconds",
        "daily_reduction",
        "daily_launch_limit_enabled",
        "daily_launch_limit",
        "per_launch_enabled",
        "per_launch_limit_seconds",
        "session_planning_enabled",
        "pre_open_skip_allowed",
        "pre_open_wait_enabled",
        "pre_open_wait_seconds",
        "pre_open_wait_step_seconds",
        "pre_open_wait_max_seconds",
        "pre_open_wait_escalation_enabled",
        "schedule_enabled",
        "schedule_mode",
        "schedule_windows",
        "cooldown_enabled",
        "cooldown_seconds",
        "runtime_revision",
        "membership_revision",
        "group_runtime_revision",
        "group_membership_revision",
        // R1：旧 Hook 的组冷却镜像兜底，R2 删除。
        "runtime_cooldown_boot_count",
        "runtime_cooldown_ends_at",
        "runtime_cooldown_ends_elapsed_at",
        "runtime_cooldown_handled_incidents",
        "runtime_cooldown_incident",
        "runtime_cooldown_source_package",
        "runtime_cooldown_started_at",
        "runtime_cooldown_started_elapsed_at",
        "runtime_session_boot_count",
        "runtime_session_group_version",
        "runtime_session_handled_segments",
        "runtime_session_id",
        "runtime_session_inactive_elapsed_ms",
        "runtime_session_member_revision",
        "runtime_session_owner",
        "runtime_session_owner_seen_elapsed_ms",
        "runtime_session_used_ms",
    )

    /**
     * 允许镜像的 `global.*` 键（用户可见配置与主题/文案）。
     *
     * 只放 Hook 需要读的布尔与展示配置；`child_lock_enabled` 是清单里明确允许的布尔，
     * 真正的 PIN/盐/校验值在 `security/ChildLockRepository` 的私有 SP，从不进 `rules_manager`。
     */
    val ALLOWED_GLOBAL_KEYS: Set<String> = setOf(
        "global.exit_warning_enabled",
        SessionReplanPolicy.ENABLED_KEY,
        SessionReplanPolicy.REVISION_KEY,
        "global.full_screen_exit_warning_enabled",
        "global.exit_warning_vibration_enabled",
        "global.usage_milestone_reminder_enabled",
        "global.language_mode",
        "global.theme_mode",
        "global.theme_color",
        "global.time_quotes_enabled",
        "global.built_in_time_quotes_enabled",
        "global.custom_time_quotes",
        "global.protection_mode",
        "global.protection_mode_generation",
        "global.non_root_protection_enabled",
        "global.shizuku_enhancement_enabled",
        "global.child_lock_enabled",
        "global.limit_enforcement_mode",
        "global.pomodoro_config",
    )

    /**
     * 明确**不**镜像的 `global.*` 键：只服务管理端 UI/诊断/更新，Hook 通过 IPC 或规则体读取。
     *
     * 这些键不是“遗漏”，而是登记过的排除项；新出现的 `global.*` 键必须落到
     * [ALLOWED_GLOBAL_KEYS] 或这里之一，否则守卫测试报红。
     */
    val NOT_MIRRORED_GLOBAL_KEYS: Set<String> = setOf(
        "global.automatic_update_check_enabled",
        "global.non_root_compatibility_mode",
        "global.extension_enabled",
        "global.extension_seconds",
        "global.extension_daily_limit",
        "global.extension_session_limit",
        "global.extension_free_daily_limit",
        "global.diagnostics_enabled",
        "global.launcher_icon_hidden",
        "global.usage_stats_enabled",
        // 管理端专用的“使用引导已看过”标记：只有管理端 UI 读它决定是否再弹一次提示，
        // Hook 判定完全不需要，所以不进镜像（也不该为了“省事”加回白名单）。
        "global.open_usage_tip_enabled",
    )

    /** 单键判定：true 才允许写进世界可读镜像。未知键默认 false（失败关闭）。 */
    fun isAllowed(key: String): Boolean {
        if (key in EXACT_KEYS) return true
        if (key in ALLOWED_GLOBAL_KEYS) return true
        if (key in NOT_MIRRORED_GLOBAL_KEYS) return false
        if (key.startsWith(PREFIX_DEVICE)) return false
        if (key.startsWith(PREFIX_PARENT_AUTH_RUNTIME)) return false
        if (key.startsWith(PREFIX_EXTENSION_RUNTIME)) return true // R1 保留
        // Usage projections are the only way a hooked process learns today's usage when the
        // provider is unreachable; they are numbers already shown to the user, not secrets.
        if (key.startsWith(PREFIX_RUNTIME_USAGE)) return MirrorUsagePolicy.isUsageKey(key)
        if (key.startsWith(PREFIX_PACKAGE_GROUP) || key.startsWith(PREFIX_PACKAGE_GROUP_VERSION)) {
            return key.length > PREFIX_PACKAGE_GROUP.length
        }
        if (key.startsWith(PREFIX_RULE)) {
            val suffix = key.removePrefix(PREFIX_RULE)
            // `rule.<pkg>.<suffix>`：包名允许带点，所以从尾部匹配完整后缀。
            return RULE_SUFFIXES.any { suffix == it || suffix.endsWith(".$it") }
        }
        if (key.startsWith(PREFIX_GROUP)) {
            val suffix = key.removePrefix(PREFIX_GROUP)
            return GROUP_SUFFIXES.any { suffix == it || suffix.endsWith(".$it") }
        }
        return false
    }

    /**
     * 投影：只保留允许镜像的键。
     *
     * 调用方要求 `Map<String, *>`（`SharedPreferences.all` 的类型）。
     */
    fun project(values: Map<String, *>): Map<String, *> =
        values.filterKeys { isAllowed(it) && !it.endsWith(".$PLAN_EXTENSION_CAPABILITY_V1") }.toMutableMap().apply {
            // Only the manager can resolve both settings. The original global switch and
            // every quota parameter remain private. Missing projected hints mean unknown.
            val stored = values["global.extension_enabled"]
            if (stored != null && stored !is Boolean) return@apply
            val candidates = (values["configured_packages"] as? Set<*>).orEmpty().filterIsInstance<String>() +
                values.keys.filter { it.startsWith(PREFIX_PACKAGE_GROUP) }.map { it.removePrefix(PREFIX_PACKAGE_GROUP) }
            candidates.filter(PackageNamePolicy::isValid).forEach { pkg ->
                val group = (values["$PREFIX_PACKAGE_GROUP$pkg"] as? String)?.takeIf(String::isNotBlank)
                val grouped = group != null && values.containsKey("$PREFIX_GROUP$group.name") &&
                    pkg in (values["$PREFIX_GROUP$group.packages"] as? Set<*>).orEmpty()
                val personal = values["$PREFIX_RULE$pkg.allow_ordinary_extension"]
                when {
                    stored == false -> put(planExtensionCapabilityKey(pkg), false)
                    grouped -> put(planExtensionCapabilityKey(pkg), true)
                    personal == null -> put(planExtensionCapabilityKey(pkg), true)
                    personal is Boolean -> put(planExtensionCapabilityKey(pkg), personal)
                }
            }
        }

    /** 被裁掉的键（用于诊断与守卫测试；不写日志到世界可读区）。 */
    fun deniedKeys(values: Map<String, *>): List<String> =
        values.keys.filterNot { isAllowed(it) }.sorted()

    /**
     * 被白名单拒绝、且**没有显式登记**为“本来就不进镜像”的键。
     *
     * [deniedKeys] 会把 `global.open_usage_tip_enabled` 这类刻意不进镜像的键也算进来，
     * 用它做告警会在每次同步都报一遍噪音。这里只报“没登记过的”：新增字段忘了登记时，
     * 数据层会把数量发布出去（`MIRROR_FIELDS_PRUNED`），由界面层异步落诊断。
     */
    fun unregisteredDeniedKeys(values: Map<String, *>): List<String> =
        values.keys.filterNot { isAllowed(it) || it in NOT_MIRRORED_GLOBAL_KEYS || it == KEY_RETAINED_PORTABLE_PACKAGES }.sorted()

    /** 按当前键集推导镜像 schema；为空时仍返回 [SCHEMA]（空镜像也是 R1 写的）。 */
    fun schemaFor(keys: Collection<String>): Int = SCHEMA
}

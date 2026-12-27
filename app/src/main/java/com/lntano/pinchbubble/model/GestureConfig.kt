package com.lntano.pinchbubble.model

import java.util.Collections

/**
 * 分应用控制模式。
 * 使用显式字符串值做持久化映射，不依赖 Enum.valueOf，天然免疫 R8 混淆。
 */
enum class FilterMode(val storageValue: String) {
    BLACKLIST("BLACKLIST"),
    WHITELIST("WHITELIST"),
    ;

    companion object {
        fun fromStorage(raw: String?): FilterMode = when (raw) {
            WHITELIST.storageValue -> WHITELIST
            else -> BLACKLIST
        }
    }
}

/**
 * 共享配置契约（纯标准库，严禁引入 AndroidX / Compose / R 引用，供 hook 层与 ui 层共用）。
 */
data class GestureConfig(
    val enabled: Boolean = true,
    val pinchToEnter: Boolean = true,
    val spreadToExit: Boolean = true,
    val thresholdDp: Int = DEFAULT_THRESHOLD_DP,
    val ignoreOnKeyguard: Boolean = true,
    val filterMode: FilterMode = FilterMode.BLACKLIST,
    val blacklistPackages: Set<String> = emptySet(),
    val whitelistPackages: Set<String> = emptySet(),
) {
    /**
     * 当前生效模式对应的已选包名集合。
     */
    val activeFilterPackages: Set<String>
        get() = when (filterMode) {
            FilterMode.BLACKLIST -> blacklistPackages
            FilterMode.WHITELIST -> whitelistPackages
        }

    /**
     * 判断是否为系统内置硬排除目标（SystemUI、本模块自身、当前默认桌面），任意模式下均禁止进气泡。
     */
    fun isBuiltinExcluded(packageName: String?, homePackage: String?): Boolean {
        if (packageName.isNullOrBlank()) return true
        if (packageName == SYSTEMUI_PACKAGE) return true
        if (packageName == MODULE_PACKAGE) return true
        return !homePackage.isNullOrBlank() && packageName == homePackage
    }

    /**
     * 判断指定前台包名是否应禁止三指 / 四指收拢进入气泡手势（纯内存 O(1) 判定）。
     */
    fun shouldIgnorePackage(packageName: String?, homePackage: String?): Boolean {
        if (isBuiltinExcluded(packageName, homePackage)) return true
        val pkg = packageName ?: return true
        return when (filterMode) {
            FilterMode.BLACKLIST -> pkg in blacklistPackages
            FilterMode.WHITELIST -> pkg !in whitelistPackages
        }
    }

    /**
     * 无法可靠获取前台包名时的捏合策略：黑名单默认放行，白名单默认忽略。
     */
    fun isPinchAllowedForUnknownForeground(): Boolean = filterMode == FilterMode.BLACKLIST

    fun sanitized(): GestureConfig = copy(
        thresholdDp = thresholdDp.coerceIn(MIN_THRESHOLD_DP, MAX_THRESHOLD_DP),
        blacklistPackages = toImmutableHashSet(blacklistPackages),
        whitelistPackages = toImmutableHashSet(whitelistPackages),
    )

    companion object {
        const val MODULE_PACKAGE = "com.lntano.pinchbubble"
        const val SYSTEMUI_PACKAGE = "com.android.systemui"
        const val LOG_TAG = "PinchBubble"

        const val REMOTE_PREFS_NAME = "pinch_bubble_prefs"
        const val KEY_ENABLED = "gesture_enabled"
        const val KEY_PINCH_TO_ENTER = "pinch_to_enter"
        const val KEY_SPREAD_TO_EXIT = "spread_to_exit"
        const val KEY_THRESHOLD_DP = "threshold_dp"
        const val KEY_IGNORE_KEYGUARD = "ignore_keyguard"
        const val KEY_FILTER_MODE = "filter_mode"
        const val KEY_BLACKLIST_PACKAGES = "blacklist_packages"
        const val KEY_WHITELIST_PACKAGES = "whitelist_packages"

        // 旧版单名单键，仅在 !prefs.contains(KEY_BLACKLIST_PACKAGES) 时执行一次性迁移
        const val KEY_EXCLUDED_PACKAGES = "excluded_packages"

        const val MIN_THRESHOLD_DP = 20
        const val MAX_THRESHOLD_DP = 80
        const val DEFAULT_THRESHOLD_DP = 40
        const val THRESHOLD_STEP_DP = 5

        const val GESTURE_TIMEOUT_MS = 4_000L
        const val TRIGGER_COOLDOWN_MS = 1_500L
        const val MAX_LOG_ENTRIES = 30

        const val ACTION_STATUS_PING = "com.lntano.pinchbubble.action.STATUS_PING"
        const val ACTION_CLEAR_LOGS = "com.lntano.pinchbubble.action.CLEAR_LOGS"

        const val EXTRA_CONTROLLER_READY = "controller_ready"
        const val EXTRA_MONITOR_READY = "monitor_ready"
        const val EXTRA_CONFIG_SYNCED = "config_synced"
        const val EXTRA_INSTALL_MS = "install_ms"
        const val EXTRA_HOME_PACKAGE = "home_package"
        const val EXTRA_LOGS = "logs"
        const val EXTRA_PENDING_TRANSITIONS = "pending_transitions"
        const val EXTRA_QUEUE_STUCK = "queue_stuck"
        const val EXTRA_QUEUE_BUSY_MS = "queue_busy_ms"

        /**
         * 统一从 RemotePreferences 原始值构建不可变配置快照。
         * 严格以 hasBlacklistKey（即 prefs.contains("blacklist_packages")）判断是否已迁移，
         * 避免用户手动清空黑名单后重启又从旧键 excluded_packages 复活数据。
         */
        fun fromRaw(
            enabled: Boolean,
            pinchToEnter: Boolean,
            spreadToExit: Boolean,
            thresholdDp: Int,
            ignoreOnKeyguard: Boolean,
            filterModeRaw: String?,
            hasBlacklistKey: Boolean,
            blacklistRaw: Set<String>?,
            whitelistRaw: Set<String>?,
            legacyExcludedRaw: String?,
        ): GestureConfig {
            val resolvedBlacklist = if (hasBlacklistKey) {
                blacklistRaw.orEmpty()
            } else {
                parseExcludedPackages(legacyExcludedRaw)
            }
            return GestureConfig(
                enabled = enabled,
                pinchToEnter = pinchToEnter,
                spreadToExit = spreadToExit,
                thresholdDp = thresholdDp,
                ignoreOnKeyguard = ignoreOnKeyguard,
                filterMode = FilterMode.fromStorage(filterModeRaw),
                blacklistPackages = resolvedBlacklist,
                whitelistPackages = whitelistRaw.orEmpty(),
            ).sanitized()
        }

        fun parseExcludedPackages(raw: String?): Set<String> {
            if (raw.isNullOrBlank()) return emptySet()
            return toImmutableHashSet(raw.lineSequence().asIterable())
        }

        fun encodeExcludedPackages(packages: Set<String>): String =
            packages.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
                .joinToString("\n")

        private fun toImmutableHashSet(source: Iterable<String>): Set<String> {
            val copy = HashSet<String>()
            for (item in source) {
                val trimmed = item.trim()
                if (trimmed.isNotEmpty()) {
                    copy.add(trimmed)
                }
            }
            return if (copy.isEmpty()) {
                Collections.emptySet()
            } else {
                Collections.unmodifiableSet(copy)
            }
        }
    }
}

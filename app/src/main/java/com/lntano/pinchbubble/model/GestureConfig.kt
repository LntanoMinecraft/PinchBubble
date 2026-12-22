package com.lntano.pinchbubble.model

/**
 * 共享配置契约（纯标准库，严禁引入 AndroidX / Compose / R 引用，供 hook 层与 ui 层共用）。
 */
data class GestureConfig(
    val enabled: Boolean = true,
    val pinchToEnter: Boolean = true,
    val spreadToExit: Boolean = true,
    val thresholdDp: Int = DEFAULT_THRESHOLD_DP,
    val ignoreOnKeyguard: Boolean = true,
    val excludedPackages: Set<String> = emptySet(),
) {
    /**
     * 判断指定前台包名是否应忽略三指 / 四指进入气泡手势。
     * 内置始终排除 SystemUI、本模块自身与当前默认桌面（Launcher），防止桌面误触。
     */
    fun shouldIgnorePackage(packageName: String?, homePackage: String?): Boolean {
        if (packageName.isNullOrBlank()) return true
        if (packageName == SYSTEMUI_PACKAGE) return true
        if (packageName == MODULE_PACKAGE) return true
        if (!homePackage.isNullOrBlank() && packageName == homePackage) return true
        return packageName in excludedPackages
    }

    fun sanitized(): GestureConfig = copy(
        thresholdDp = thresholdDp.coerceIn(MIN_THRESHOLD_DP, MAX_THRESHOLD_DP),
        excludedPackages = excludedPackages.map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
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

        fun parseExcludedPackages(raw: String?): Set<String> {
            if (raw.isNullOrBlank()) return emptySet()
            return raw.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        }

        fun encodeExcludedPackages(packages: Set<String>): String =
            packages.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
                .joinToString("\n")
    }
}

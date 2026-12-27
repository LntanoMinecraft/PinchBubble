package com.lntano.pinchbubble.data

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.UserManager
import com.lntano.pinchbubble.model.GestureConfig
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class ServiceStatus(
    val connected: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val apiVersion: Int = 0,
    val systemUiInScope: Boolean = false,
    val targetState: String? = null,
)

data class SystemUiProbeResult(
    val responded: Boolean = false,
    val controllerReady: Boolean = false,
    val monitorReady: Boolean = false,
    val configSynced: Boolean = false,
    val installMs: Long = 0L,
    val homePackage: String = "",
    val logs: List<String> = emptyList(),
    val pendingTransitions: Int = -1,
    val queueStuck: Boolean = false,
    val queueBusyMs: Long = 0L,
)

/**
 * 封装 Modern libxposed API 102 XposedService、RemotePreferences 读写及 SystemUI 按需探针。
 * 零 Root 权限、零后台保活轮询。
 */
object XposedServiceBridge {
    private val listenerRegistered = AtomicBoolean(false)

    @Volatile
    private var serviceRef: XposedService? = null

    private val _status = MutableStateFlow(ServiceStatus())
    val status: StateFlow<ServiceStatus> = _status.asStateFlow()

    private val _config = MutableStateFlow(GestureConfig())
    val config: StateFlow<GestureConfig> = _config.asStateFlow()

    fun ensureRegistered() {
        if (!listenerRegistered.compareAndSet(false, true)) return
        try {
            XposedServiceHelper.registerListener(
                object : XposedServiceHelper.OnServiceListener {
                    override fun onServiceBind(service: XposedService) {
                        serviceRef = service
                        refreshServiceStatus()
                    }

                    override fun onServiceDied(service: XposedService) {
                        if (serviceRef === service) {
                            serviceRef = null
                            _status.value = ServiceStatus(connected = false)
                        }
                    }
                },
            )
        } catch (_: Throwable) {
            listenerRegistered.set(false)
        }
    }

    fun refreshServiceStatus() {
        val service = serviceRef
        if (service == null) {
            _status.value = ServiceStatus(connected = false)
            return
        }
        val inScope = runCatching {
            service.scope.contains(GestureConfig.SYSTEMUI_PACKAGE)
        }.getOrDefault(false)
        val runningState = runCatching {
            service.runningTargets
                .firstOrNull { it.processName == GestureConfig.SYSTEMUI_PACKAGE }
                ?.state
                ?.name
        }.getOrNull()

        _status.value = ServiceStatus(
            connected = true,
            frameworkName = runCatching { service.frameworkName }.getOrDefault("LSPosed"),
            frameworkVersion = runCatching { service.frameworkVersion }.getOrDefault(""),
            apiVersion = runCatching { service.apiVersion }.getOrDefault(102),
            systemUiInScope = inScope,
            targetState = runningState,
        )
    }

    fun readConfig(context: Context): GestureConfig {
        val prefs = remotePreferencesOrNull(context) ?: return _config.value
        return try {
            val hasBlacklistKey = prefs.contains(GestureConfig.KEY_BLACKLIST_PACKAGES)
            val loaded = GestureConfig.fromRaw(
                enabled = prefs.getBoolean(GestureConfig.KEY_ENABLED, true),
                pinchToEnter = prefs.getBoolean(GestureConfig.KEY_PINCH_TO_ENTER, true),
                spreadToExit = prefs.getBoolean(GestureConfig.KEY_SPREAD_TO_EXIT, true),
                thresholdDp = prefs.getInt(
                    GestureConfig.KEY_THRESHOLD_DP,
                    GestureConfig.DEFAULT_THRESHOLD_DP,
                ),
                ignoreOnKeyguard = prefs.getBoolean(GestureConfig.KEY_IGNORE_KEYGUARD, true),
                filterModeRaw = prefs.getString(GestureConfig.KEY_FILTER_MODE, null),
                hasBlacklistKey = hasBlacklistKey,
                blacklistRaw = if (hasBlacklistKey) {
                    prefs.getStringSet(GestureConfig.KEY_BLACKLIST_PACKAGES, null)
                } else {
                    null
                },
                whitelistRaw = prefs.getStringSet(GestureConfig.KEY_WHITELIST_PACKAGES, null),
                legacyExcludedRaw = if (hasBlacklistKey) {
                    null
                } else {
                    prefs.getString(GestureConfig.KEY_EXCLUDED_PACKAGES, null)
                },
            )
            _config.value = loaded
            loaded
        } catch (_: Throwable) {
            _config.value
        }
    }

    fun writeConfig(context: Context, config: GestureConfig): Boolean {
        val clean = config.sanitized()
        _config.value = clean
        val prefs = remotePreferencesOrNull(context) ?: return false
        return runCatching {
            prefs.edit()
                .putBoolean(GestureConfig.KEY_ENABLED, clean.enabled)
                .putBoolean(GestureConfig.KEY_PINCH_TO_ENTER, clean.pinchToEnter)
                .putBoolean(GestureConfig.KEY_SPREAD_TO_EXIT, clean.spreadToExit)
                .putInt(GestureConfig.KEY_THRESHOLD_DP, clean.thresholdDp)
                .putBoolean(GestureConfig.KEY_IGNORE_KEYGUARD, clean.ignoreOnKeyguard)
                .putString(GestureConfig.KEY_FILTER_MODE, clean.filterMode.storageValue)
                .putStringSet(GestureConfig.KEY_BLACKLIST_PACKAGES, HashSet(clean.blacklistPackages))
                .putStringSet(GestureConfig.KEY_WHITELIST_PACKAGES, HashSet(clean.whitelistPackages))
                .remove(GestureConfig.KEY_EXCLUDED_PACKAGES)
                .apply()
            true
        }.getOrDefault(false)
    }

    fun requestSystemUiScope(onResult: (approved: Boolean, message: String?) -> Unit) {
        val service = serviceRef
        if (service == null) {
            onResult(false, "LSPosed service unavailable")
            return
        }
        try {
            service.requestScope(
                listOf(GestureConfig.SYSTEMUI_PACKAGE),
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: MutableList<String>) {
                        refreshServiceStatus()
                        onResult(approved.contains(GestureConfig.SYSTEMUI_PACKAGE), null)
                    }

                    override fun onScopeRequestFailed(message: String) {
                        refreshServiceStatus()
                        onResult(false, message)
                    }
                },
            )
        } catch (t: Throwable) {
            onResult(false, t.message)
        }
    }

    /**
     * 仅在用户进入页面或点击刷新时向 SystemUI 发送一次显式有序广播，拉取内存状态与环形日志。
     */
    suspend fun probeSystemUi(context: Context): SystemUiProbeResult = withContext(Dispatchers.IO) {
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference(SystemUiProbeResult(responded = false))

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val ok = resultCode == Activity.RESULT_OK && resultData == "ok"
                val extras: Bundle? = getResultExtras(false)
                if (ok && extras != null) {
                    resultRef.set(
                        SystemUiProbeResult(
                            responded = true,
                            controllerReady = extras.getBoolean(GestureConfig.EXTRA_CONTROLLER_READY, false),
                            monitorReady = extras.getBoolean(GestureConfig.EXTRA_MONITOR_READY, false),
                            configSynced = extras.getBoolean(GestureConfig.EXTRA_CONFIG_SYNCED, false),
                            installMs = extras.getLong(GestureConfig.EXTRA_INSTALL_MS, 0L),
                            homePackage = extras.getString(GestureConfig.EXTRA_HOME_PACKAGE).orEmpty(),
                            logs = extras.getStringArrayList(GestureConfig.EXTRA_LOGS).orEmpty(),
                            pendingTransitions = extras.getInt(GestureConfig.EXTRA_PENDING_TRANSITIONS, -1),
                            queueStuck = extras.getBoolean(GestureConfig.EXTRA_QUEUE_STUCK, false),
                            queueBusyMs = extras.getLong(GestureConfig.EXTRA_QUEUE_BUSY_MS, 0L),
                        ),
                    )
                }
                latch.countDown()
            }
        }

        try {
            val intent = Intent(GestureConfig.ACTION_STATUS_PING)
                .setPackage(GestureConfig.SYSTEMUI_PACKAGE)
            context.sendOrderedBroadcast(
                intent,
                null,
                receiver,
                null,
                Activity.RESULT_CANCELED,
                null,
                null,
            )
            latch.await(1_400L, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
        }
        resultRef.get()
    }

    suspend fun clearSystemUiLogs(context: Context): Boolean = withContext(Dispatchers.IO) {
        val latch = CountDownLatch(1)
        val okRef = AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                okRef.set(resultCode == Activity.RESULT_OK)
                latch.countDown()
            }
        }
        try {
            val intent = Intent(GestureConfig.ACTION_CLEAR_LOGS)
                .setPackage(GestureConfig.SYSTEMUI_PACKAGE)
            context.sendOrderedBroadcast(
                intent,
                null,
                receiver,
                null,
                Activity.RESULT_CANCELED,
                null,
                null,
            )
            latch.await(1_000L, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
        }
        okRef.get()
    }

    private fun remotePreferencesOrNull(context: Context): SharedPreferences? {
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (um != null && !um.isUserUnlocked) return null
        val service = serviceRef ?: return null
        return runCatching {
            service.getRemotePreferences(GestureConfig.REMOTE_PREFS_NAME)
        }.getOrNull()
    }
}

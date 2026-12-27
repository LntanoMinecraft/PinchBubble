package com.lntano.pinchbubble.hook

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.MotionEvent
import com.lntano.pinchbubble.model.GestureConfig
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Proxy
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * SystemUI 主进程内的三指 / 四指气泡手势协调器。
 *
 * 启动防卡开机策略（对齐 ScreenPolicy 经验）：
 * 1. onPackageReady 阶段仅挂载极轻量反射钩子（BubbleController 捕获 + Application.onCreate），耗时 < 10ms；
 * 2. InputMonitorCompat、默认桌面解析、RemotePreferences 与状态广播均延后 12 秒，在低优先级守护线程完成重活后再切回主线程注册；
 * 3. 全量 try-catch 兜底，任何异常均只记日志并安全回退，绝不影响 SystemUI 正常绘制与触摸分发。
 */
internal class SystemUiBubbleHook(
    private val module: XposedInterface,
    private val classLoader: ClassLoader,
) {
    private val controllerBridge = BubbleControllerBridge(classLoader, module, ::recordLog)
    private val recognizer = FourFingerGestureRecognizer()

    private val appCreated = AtomicBoolean(false)
    private val deferredStarted = AtomicBoolean(false)
    private val logLock = Any()
    private val recentLogs = ArrayDeque<String>(GestureConfig.MAX_LOG_ENTRIES)

    @Volatile
    private var appContextRef: Context? = null

    @Volatile
    private var homePackageRef: String? = null

    @Volatile
    private var configSnapshot: GestureConfig = GestureConfig()

    @Volatile
    private var configSynced: Boolean = false

    @Volatile
    private var hookInstallMs: Long = 0L

    @Volatile
    private var loggedTaskLookupFailure: Boolean = false

    // 强引用保持，避免 GC 回收动态注册的监听器与输入通道
    @Volatile
    private var inputMonitorRef: Any? = null

    @Volatile
    private var inputReceiverRef: Any? = null

    @Volatile
    private var inputListenerRef: Any? = null

    @Volatile
    private var remotePrefsRef: SharedPreferences? = null

    @Volatile
    private var prefsChangeListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    @Volatile
    private var statusReceiverRef: BroadcastReceiver? = null

    @Volatile
    private var unlockReceiverRef: BroadcastReceiver? = null

    @Volatile
    private var homeChangeReceiverRef: BroadcastReceiver? = null

    fun install(startElapsedMs: Long) {
        val captureHooks = controllerBridge.installCaptureHooks()
        hookApplicationOnCreate()
        hookInstallMs = (SystemClock.elapsedRealtime() - startElapsedMs).coerceAtLeast(0L)
        recordLog(
            Log.INFO,
            "SystemUI hooks installed (captureHooks=$captureHooks, ${hookInstallMs}ms)",
            null,
        )
    }

    private fun hookApplicationOnCreate() {
        try {
            val onCreate = Application::class.java.getDeclaredMethod("onCreate")
            module.hook(onCreate).intercept { chain ->
                val result = chain.proceed()
                try {
                    val app = chain.thisObject as? Application
                    if (app != null && appCreated.compareAndSet(false, true)) {
                        appContextRef = app.applicationContext
                        scheduleDeferredSetup(app)
                    }
                } catch (t: Throwable) {
                    recordLog(Log.ERROR, "Application.onCreate hook failed: ${t.message}", t)
                }
                result
            }
        } catch (t: Throwable) {
            recordLog(Log.ERROR, "Hook Application.onCreate unavailable: ${t.message}", t)
        }
    }

    /**
     * 延迟 12 秒再于 MIN_PRIORITY 守护线程装配重资源（InputMonitorCompat、RemotePreferences 等），
     * 避免开机关键期与 SystemUI 抢占主线程或触发 PROC_START_TIMEOUT。
     */
    private fun scheduleDeferredSetup(app: Application) {
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.postDelayed(
            {
                if (!deferredStarted.compareAndSet(false, true)) return@postDelayed
                val worker = Thread(
                    {
                        try {
                            refreshHomePackage(app)
                            bindRemotePreferencesOrAwaitUnlock(app, mainHandler)
                            installInputMonitorSafely(mainHandler)
                            mainHandler.post {
                                registerStatusProbeReceiver(app)
                                registerHomeChangeReceiver(app)
                            }
                        } catch (t: Throwable) {
                            recordLog(Log.ERROR, "Deferred setup failed: ${t.message}", t)
                        }
                    },
                    "PinchBubble-Init",
                )
                worker.isDaemon = true
                worker.priority = Thread.MIN_PRIORITY
                worker.start()
            },
            DEFERRED_SETUP_DELAY_MS,
        )
    }

    private fun bindRemotePreferencesOrAwaitUnlock(app: Application, mainHandler: Handler) {
        val unlocked = isUserUnlocked(app)
        if (unlocked) {
            bindRemotePreferences()
            return
        }

        // Direct Boot 期间用户尚未解锁，监听 ACTION_USER_UNLOCKED 后再加载远程偏好
        recordLog(Log.INFO, "Direct Boot active; deferring RemotePreferences until unlock", null)
        mainHandler.post {
            try {
                if (unlockReceiverRef != null) return@post
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        if (intent?.action != Intent.ACTION_USER_UNLOCKED) return
                        runCatching { app.unregisterReceiver(this) }
                        unlockReceiverRef = null
                        val loader = Thread(
                            {
                                refreshHomePackage(app)
                                bindRemotePreferences()
                            },
                            "PinchBubble-Unlock",
                        )
                        loader.isDaemon = true
                        loader.priority = Thread.MIN_PRIORITY
                        loader.start()
                    }
                }
                unlockReceiverRef = receiver
                app.registerReceiver(
                    receiver,
                    IntentFilter(Intent.ACTION_USER_UNLOCKED),
                    Context.RECEIVER_NOT_EXPORTED,
                )
            } catch (t: Throwable) {
                recordLog(Log.WARN, "Register ACTION_USER_UNLOCKED failed: ${t.message}", null)
            }
        }
    }

    private fun bindRemotePreferences() {
        try {
            val prefs = module.getRemotePreferences(GestureConfig.REMOTE_PREFS_NAME)
            remotePrefsRef = prefs
            reloadConfigFrom(prefs)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, _ ->
                try {
                    reloadConfigFrom(sp)
                } catch (t: Throwable) {
                    recordLog(Log.WARN, "Config reload failed: ${t.message}", null)
                }
            }
            prefsChangeListener = listener
            prefs.registerOnSharedPreferenceChangeListener(listener)
            configSynced = true
            recordLog(
                Log.INFO,
                "RemotePreferences synced (enabled=${configSnapshot.enabled}, " +
                    "mode=${configSnapshot.filterMode.storageValue}, " +
                    "threshold=${configSnapshot.thresholdDp}dp, " +
                    "blacklist=${configSnapshot.blacklistPackages.size}, " +
                    "whitelist=${configSnapshot.whitelistPackages.size})",
                null,
            )
        } catch (t: Throwable) {
            configSynced = false
            recordLog(Log.ERROR, "Bind RemotePreferences failed: ${t.message}", t)
        }
    }

    private fun reloadConfigFrom(prefs: SharedPreferences) {
        val hasBlacklistKey = prefs.contains(GestureConfig.KEY_BLACKLIST_PACKAGES)
        val next = GestureConfig.fromRaw(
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
        configSnapshot = next
    }

    /**
     * 先在后台线程解析反射类与创建动态代理，仅将依赖 Choreographer.getInstance() 的
     * getInputReceiver 调用切到主线程完成，最小化主线程占用。
     */
    private fun installInputMonitorSafely(mainHandler: Handler) {
        if (inputMonitorRef != null) return
        try {
            val monitorClass = classLoader.loadClass(INPUT_MONITOR_COMPAT_CLASS)
            val listenerClass = classLoader.loadClass(INPUT_EVENT_LISTENER_CLASS)
            val ctor = monitorClass.getConstructor(String::class.java, Int::class.javaPrimitiveType)
            val getReceiverMethod = monitorClass.getMethod(
                "getInputReceiver",
                Looper::class.java,
                Choreographer::class.java,
                listenerClass,
            )

            val monitor = ctor.newInstance(INPUT_MONITOR_NAME, Display.DEFAULT_DISPLAY)
            val listener = Proxy.newProxyInstance(
                listenerClass.classLoader,
                arrayOf(listenerClass),
            ) { _, method, args ->
                if (method.name == "onInputEvent" && !args.isNullOrEmpty()) {
                    try {
                        val motionEvent = args[0] as? MotionEvent
                        if (motionEvent != null) {
                            onGlobalMotionEvent(motionEvent)
                        }
                    } catch (t: Throwable) {
                        recordLog(Log.ERROR, "InputEvent handling failed: ${t.message}", t)
                    }
                }
                null
            }

            mainHandler.post {
                try {
                    val receiver = getReceiverMethod.invoke(
                        monitor,
                        Looper.getMainLooper(),
                        Choreographer.getInstance(),
                        listener,
                    )
                    inputMonitorRef = monitor
                    inputListenerRef = listener
                    inputReceiverRef = receiver
                    recordLog(Log.INFO, "InputMonitorCompat installed on display 0", null)
                } catch (t: Throwable) {
                    recordLog(Log.ERROR, "Attach InputReceiver failed: ${t.message}", t)
                }
            }
        } catch (t: Throwable) {
            recordLog(Log.ERROR, "InputMonitorCompat unavailable: ${t.message}", t)
        }
    }

    private fun onGlobalMotionEvent(event: MotionEvent) {
        val context = appContextRef ?: return
        val config = configSnapshot
        val density = context.resources.displayMetrics.density
        val triggeredAction = recognizer.onMotionEvent(event, density, config) {
            evaluateGestureGate(context, config)
        } ?: return

        if (config.ignoreOnKeyguard && isKeyguardLocked(context)) {
            recordLog(Log.INFO, "Gesture ignored: keyguard locked", null)
            return
        }

        val pointerCount = recognizer.lastTriggeredPointerCount
        when (triggeredAction) {
            GestureAction.PINCH_ENTER_BUBBLE -> handlePinchEnterBubble(context, config, pointerCount)
            GestureAction.SPREAD_EXIT_BUBBLE -> controllerBridge.exitBubbleToFullscreen(pointerCount)
        }
    }

    /**
     * 仅在首次达到 3/4 指（ACTION_POINTER_DOWN）时执行一次判定；
     * 锁屏或命中小窗禁用规则时返回 ignore，直至全部手指抬起/取消，避免打游戏误触与掉帧。
     */
    private fun evaluateGestureGate(context: Context, config: GestureConfig): GestureGateDecision {
        if (config.ignoreOnKeyguard && isKeyguardLocked(context)) {
            return GestureGateDecision(allowPinch = false, allowSpread = false)
        }
        val expandedState = controllerBridge.isStackExpandedSnapshot()
        if (expandedState == true && !config.pinchToEnter) {
            return GestureGateDecision(allowPinch = false, allowSpread = config.spreadToExit)
        }
        val homePkg = homePackageRef ?: resolveHomePackage(context).also { homePackageRef = it }
        val foreground = if (!config.pinchToEnter || expandedState == true) {
            ForegroundLookupResult.Unavailable
        } else {
            val runningTasks = resolveTopRunningTasks(context)
            controllerBridge.resolveForegroundForGate(runningTasks, homePkg)
        }
        return GestureGateEvaluator.evaluate(
            config = config,
            isStackExpanded = expandedState,
            foreground = foreground,
            homePackage = homePkg,
        )
    }

    private fun handlePinchEnterBubble(context: Context, config: GestureConfig, pointerCount: Int) {
        val runningTasks = resolveTopRunningTasks(context)
        if (runningTasks.isEmpty()) {
            recordLog(Log.INFO, "${pointerCount}-finger pinch ignored: running tasks unavailable", null)
            return
        }
        val homePkg = homePackageRef ?: resolveHomePackage(context).also { homePackageRef = it }
        controllerBridge.enterBubbleMode(
            context = context,
            runningTasks = runningTasks,
            homePackage = homePkg,
            config = config,
            pointerCount = pointerCount,
        )
    }

    private fun resolveTopRunningTasks(context: Context): List<ActivityManager.RunningTaskInfo> {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return emptyList()
            @Suppress("DEPRECATION")
            am.getRunningTasks(MAX_RUNNING_TASKS) ?: emptyList()
        } catch (t: Throwable) {
            if (!loggedTaskLookupFailure) {
                loggedTaskLookupFailure = true
                recordLog(Log.WARN, "Top-task lookup failed: ${t.message}", null)
            }
            emptyList()
        }
    }

    private fun refreshHomePackage(context: Context) {
        homePackageRef = resolveHomePackage(context)
    }

    private fun resolveHomePackage(context: Context): String? {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            context.packageManager
                .resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo
                ?.packageName
        } catch (_: Throwable) {
            null
        }
    }

    private fun isKeyguardLocked(context: Context): Boolean {
        return try {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.isKeyguardLocked == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun isUserUnlocked(context: Context): Boolean {
        return try {
            val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
            um?.isUserUnlocked != false
        } catch (_: Throwable) {
            true
        }
    }

    /**
     * 按需状态查询与清空日志广播（零后台唤醒 App 进程，仅返回非敏感诊断快照）。
     */
    private fun registerStatusProbeReceiver(app: Application) {
        if (statusReceiverRef != null) return
        try {
            val mainHandler = Handler(Looper.getMainLooper())
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    when (intent?.action) {
                        GestureConfig.ACTION_STATUS_PING -> {
                            if (!controllerBridge.isControllerReady) {
                                setResult(Activity.RESULT_OK, "ok", buildStatusExtras(QueueHealthSnapshot()))
                                return
                            }
                            val pendingResult = goAsync()
                            val finished = AtomicBoolean(false)
                            val timeoutRunnable = Runnable {
                                if (finished.compareAndSet(false, true)) {
                                    runCatching {
                                        pendingResult.setResult(
                                            Activity.RESULT_OK,
                                            "ok",
                                            buildStatusExtras(controllerBridge.latestQueueHealth),
                                        )
                                        pendingResult.finish()
                                    }
                                }
                            }
                            mainHandler.postDelayed(timeoutRunnable, STATUS_PROBE_TIMEOUT_MS)
                            controllerBridge.probeQueueHealthAsync { health ->
                                mainHandler.removeCallbacks(timeoutRunnable)
                                if (finished.compareAndSet(false, true)) {
                                    runCatching {
                                        pendingResult.setResult(
                                            Activity.RESULT_OK,
                                            "ok",
                                            buildStatusExtras(health),
                                        )
                                        pendingResult.finish()
                                    }
                                }
                            }
                        }

                        GestureConfig.ACTION_CLEAR_LOGS -> {
                            synchronized(logLock) { recentLogs.clear() }
                            setResultCode(Activity.RESULT_OK)
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(GestureConfig.ACTION_STATUS_PING)
                addAction(GestureConfig.ACTION_CLEAR_LOGS)
            }
            app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            statusReceiverRef = receiver
        } catch (t: Throwable) {
            recordLog(Log.WARN, "Status probe receiver failed: ${t.message}", null)
        }
    }

    private fun buildStatusExtras(health: QueueHealthSnapshot): Bundle = Bundle().apply {
        putBoolean(
            GestureConfig.EXTRA_CONTROLLER_READY,
            controllerBridge.isControllerReady,
        )
        putBoolean(
            GestureConfig.EXTRA_MONITOR_READY,
            inputMonitorRef != null && inputReceiverRef != null,
        )
        putBoolean(GestureConfig.EXTRA_CONFIG_SYNCED, configSynced)
        putLong(GestureConfig.EXTRA_INSTALL_MS, hookInstallMs)
        putString(GestureConfig.EXTRA_HOME_PACKAGE, homePackageRef.orEmpty())
        putStringArrayList(GestureConfig.EXTRA_LOGS, snapshotLogs())
        putInt(GestureConfig.EXTRA_PENDING_TRANSITIONS, health.pendingCount)
        putBoolean(GestureConfig.EXTRA_QUEUE_STUCK, health.isStuck)
        putLong(GestureConfig.EXTRA_QUEUE_BUSY_MS, health.busyDurationMs)
    }

    /**
     * 当用户切换默认桌面应用时动态刷新内置排除桌面包名。
     */
    private fun registerHomeChangeReceiver(app: Application) {
        if (homeChangeReceiverRef != null) return
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    refreshHomePackage(app)
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            }
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            homeChangeReceiverRef = receiver
        } catch (_: Throwable) {
        }
    }

    private fun recordLog(level: Int, message: String, error: Throwable?) {
        try {
            if (error != null) {
                module.log(level, GestureConfig.LOG_TAG, message, error)
            } else {
                module.log(level, GestureConfig.LOG_TAG, message)
            }
        } catch (_: Throwable) {
        }
        val tag = when (level) {
            Log.ERROR -> "E"
            Log.WARN -> "W"
            else -> "I"
        }
        val timestamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "$timestamp [$tag] $message"
        synchronized(logLock) {
            if (recentLogs.size >= GestureConfig.MAX_LOG_ENTRIES) {
                recentLogs.removeFirst()
            }
            recentLogs.addLast(line)
        }
    }

    private fun snapshotLogs(): ArrayList<String> = synchronized(logLock) {
        ArrayList(recentLogs)
    }

    private companion object {
        const val DEFERRED_SETUP_DELAY_MS = 12_000L
        const val MAX_RUNNING_TASKS = 5
        const val STATUS_PROBE_TIMEOUT_MS = 600L
        const val INPUT_MONITOR_NAME = "PinchBubble multi-finger monitor"
        const val INPUT_MONITOR_COMPAT_CLASS =
            "com.android.systemui.shared.system.InputMonitorCompat"
        const val INPUT_EVENT_LISTENER_CLASS =
            "com.android.systemui.shared.system.InputChannelCompat\$InputEventListener"
    }
}

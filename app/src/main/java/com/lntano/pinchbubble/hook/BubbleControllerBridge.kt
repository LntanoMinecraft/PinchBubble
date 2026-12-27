package com.lntano.pinchbubble.hook

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.lntano.pinchbubble.model.GestureConfig
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * 封装 WM Shell BubbleController 捕获与反射操作（仅依赖标准库与 libxposed API，零 UI 引用）。
 * 所有 Bubble 状态读写统一派发至 WM Shell 的 mMainExecutor（wmshell.main），避免跨线程竞态与锁内阻塞 IPC。
 */
internal class BubbleControllerBridge(
    private val classLoader: ClassLoader,
    private val hooker: XposedInterface,
    private val logger: (level: Int, message: String, error: Throwable?) -> Unit,
) {
    @Volatile
    private var controllerRef: Any? = null

    // 仅在 wmshell.main 线程读写
    private val enterGate = BubbleEnterGate()
    private val queueHealthTracker = BubbleQueueHealthTracker()
    private val loggedReflectionFailures = ConcurrentHashMap.newKeySet<String>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var pendingHealthCheckRunnable: Runnable? = null

    val isControllerReady: Boolean
        get() = controllerRef != null

    val latestQueueHealth: QueueHealthSnapshot
        get() = queueHealthTracker.latest

    /**
     * 在 onPackageReady 阶段以极低开销挂载单例捕获点（无 DexKit / 无全量扫描）。
     */
    fun installCaptureHooks(): Int {
        var hooksInstalled = 0

        val captureInterceptor = XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            try {
                captureCandidate(result)
                captureCandidate(chain.thisObject)
            } catch (_: Throwable) {
            }
            result
        }

        // 1. 首选捕获点：Dagger Factory 提供 BubbleController 单例
        runCatching {
            val factoryClass = classLoader.loadClass(BUBBLE_FACTORY_CLASS)
            factoryClass.declaredMethods
                .filter { it.name == "provideBubbleController" }
                .forEach { method ->
                    hooker.hook(method).intercept(captureInterceptor)
                    hooksInstalled++
                }
        }.onFailure { t ->
            logger(Log.WARN, "Bubble factory hook unavailable: ${t.message}", null)
        }

        // 2. 兜底捕获点：BubbleController 构造器及少量低频生命周期方法（抗 Dagger 工厂类名变动）
        runCatching {
            val controllerClass = classLoader.loadClass(BUBBLE_CONTROLLER_CLASS)
            controllerClass.declaredConstructors.forEach { ctor ->
                hooker.hook(ctor).intercept(captureInterceptor)
                hooksInstalled++
            }
            for (methodName in FALLBACK_CAPTURE_METHODS) {
                controllerClass.declaredMethods
                    .filter { it.name == methodName }
                    .forEach { method ->
                        hooker.hook(method).intercept(captureInterceptor)
                        hooksInstalled++
                    }
            }
        }.onFailure { t ->
            logger(Log.ERROR, "BubbleController capture hook failed: ${t.message}", t)
        }

        return hooksInstalled
    }

    /**
     * 在 wmshell.main 线程异步探测一次 TaskViewTransitions 队列健康快照，绝不阻塞调用方。
     */
    fun probeQueueHealthAsync(onResult: (QueueHealthSnapshot) -> Unit) {
        val controller = controllerRef
        if (controller == null) {
            onResult(queueHealthTracker.latest)
            return
        }
        val dispatched = runOnBubbleMain(controller) {
            val snapshot = try {
                inspectQueueHealthOnBubbleMain(controller, SystemClock.elapsedRealtime())
            } catch (t: Throwable) {
                logOnce("probe_queue_health", "Queue health probe failed: ${t.message}")
                queueHealthTracker.latest
            }
            onResult(snapshot)
        }
        if (!dispatched) {
            onResult(queueHealthTracker.latest)
        }
    }

    /**
     * 无锁只读三态气泡展开快照：
     * - true：任一视图/数据字段明确读出已展开
     * - false：至少一个字段读取成功且均为未展开
     * - null：控制器未就绪或三个字段全部反射失败（调用方应回退原有退出逻辑，避免锁死退出手势）
     */
    fun isStackExpandedSnapshot(): Boolean? {
        val controller = controllerRef ?: return null
        return try {
            var anyReadable = false

            val stackView = getFieldValue(controller, "mStackView")
            if (stackView != null) {
                val expanded = getBooleanFieldOrNull(stackView, "mIsExpanded")
                if (expanded != null) {
                    anyReadable = true
                    if (expanded) return true
                }
            }

            val layerView = getFieldValue(controller, "mLayerView")
            if (layerView != null) {
                val expanded = getBooleanFieldOrNull(layerView, "mIsExpanded")
                    ?: (invokeNoArgOrNull(layerView, "isExpanded") as? Boolean)
                if (expanded != null) {
                    anyReadable = true
                    if (expanded) return true
                }
            }

            val bubbleData = getFieldValue(controller, "mBubbleData")
            if (bubbleData != null) {
                val expanded = getBooleanFieldOrNull(bubbleData, "mExpanded")
                    ?: (invokeNoArgOrNull(bubbleData, "isExpanded") as? Boolean)
                if (expanded != null) {
                    anyReadable = true
                    if (expanded) return true
                }
            }

            if (anyReadable) false else null
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 供第 3 指落下门控使用：解析全屏可见前台任务包名（topActivity -> baseActivity -> realActivity）。
     */
    fun resolveForegroundForGate(
        runningTasks: List<ActivityManager.RunningTaskInfo>,
        homePackage: String?,
    ): ForegroundLookupResult {
        if (runningTasks.isEmpty()) return ForegroundLookupResult.Unavailable
        return try {
            val candidates = runningTasks.mapIndexed { index, task -> toCandidate(index, task) }
            when (val decision = ForegroundTaskSelector.select(candidates, emptySet())) {
                is ForegroundTaskDecision.Selected -> {
                    val pkg = decision.candidate.packageName
                    when {
                        pkg.isNullOrBlank() -> ForegroundLookupResult.Unavailable
                        pkg == GestureConfig.SYSTEMUI_PACKAGE ||
                            pkg == GestureConfig.MODULE_PACKAGE ||
                            (!homePackage.isNullOrBlank() && pkg == homePackage) ->
                            ForegroundLookupResult.SystemSurface("builtin excluded", pkg)
                        else -> ForegroundLookupResult.Package(pkg)
                    }
                }

                is ForegroundTaskDecision.Ignored -> when (decision.reason) {
                    "home launcher", "recents", "system overlay" ->
                        ForegroundLookupResult.SystemSurface(decision.reason, decision.packageName)
                    else -> ForegroundLookupResult.Unavailable
                }
            }
        } catch (_: Throwable) {
            ForegroundLookupResult.Unavailable
        }
    }

    /**
     * 将当前最顶层全屏前台应用转入气泡模式。
     * 优先走 expandStackAndSelectBubble(RunningTaskInfo, ...) 的 convert-task 路径，
     * 仅在找不到重载或任务缺少 token/baseActivity 时回退到 intent-fallback。
     */
    fun enterBubbleMode(
        context: Context,
        runningTasks: List<ActivityManager.RunningTaskInfo>,
        homePackage: String?,
        config: GestureConfig,
        pointerCount: Int = 4,
    ) {
        val controller = controllerRef
        if (controller == null) {
            logger(Log.WARN, "${pointerCount}-finger pinch ignored: BubbleController not ready", null)
            return
        }

        runOnBubbleMain(controller) {
            var markedPkg: String? = null
            var markedTaskId = -1
            var attemptedMethodSignature: String? = null
            try {
                val nowMs = SystemClock.elapsedRealtime()
                val bubbleData = getFieldValue(controller, "mBubbleData")
                    ?: throw IllegalStateException("mBubbleData is null")

                val state = readRuntimeStateOnBubbleMain(controller, bubbleData, nowMs)
                val selectedLabel = state.selectedBubbleKey ?: "none"

                // 队列或动画忙碌、或气泡栈已展开时直接快速短路，绝不往拥塞队列继续塞入任务
                if (state.pendingTransitionCount > 0) {
                    logger(
                        Log.INFO,
                        "${pointerCount}-finger pinch rejected [busy]: pending=${state.pendingTransitionCount}, selected=$selectedLabel",
                        null,
                    )
                    return@runOnBubbleMain
                }
                if (state.isExpansionAnimating) {
                    logger(
                        Log.INFO,
                        "${pointerCount}-finger pinch rejected [busy]: expansion animating (pending=0, selected=$selectedLabel)",
                        null,
                    )
                    return@runOnBubbleMain
                }
                if (state.hasPreparingTransition) {
                    logger(
                        Log.INFO,
                        "${pointerCount}-finger pinch rejected [busy]: preparing transition (pending=0, selected=$selectedLabel)",
                        null,
                    )
                    return@runOnBubbleMain
                }
                if (state.isStackExpanded) {
                    logger(
                        Log.INFO,
                        "${pointerCount}-finger pinch rejected [expanded]: stack already expanded (pending=0, selected=$selectedLabel)",
                        null,
                    )
                    return@runOnBubbleMain
                }

                // 在 wmshell.main 线程结合活跃气泡集合过滤真正的前台全屏任务
                val candidates = runningTasks.mapIndexed { index, task -> toCandidate(index, task) }
                val decision = ForegroundTaskSelector.select(
                    candidates = candidates,
                    activeBubblePackages = state.activeStackPackages,
                )
                val selectedCandidate = when (decision) {
                    is ForegroundTaskDecision.Ignored -> {
                        val pkgSuffix = decision.packageName?.let { " ($it)" }.orEmpty()
                        logger(
                            Log.INFO,
                            "${pointerCount}-finger pinch ignored: ${decision.reason}$pkgSuffix (pending=${state.pendingTransitionCount}, selected=$selectedLabel)",
                            null,
                        )
                        return@runOnBubbleMain
                    }

                    is ForegroundTaskDecision.Selected -> decision.candidate
                }

                val selectedTask = runningTasks[selectedCandidate.index]
                val packageName = selectedCandidate.packageName ?: return@runOnBubbleMain
                if (config.shouldIgnorePackage(packageName, homePackage)) {
                    logger(
                        Log.INFO,
                        "${pointerCount}-finger pinch ignored (${config.filterMode.storageValue}): $packageName (pending=${state.pendingTransitionCount}, selected=$selectedLabel)",
                        null,
                    )
                    return@runOnBubbleMain
                }

                val appKey = resolveAppBubbleKey(packageName)
                val taskKey = resolveTaskBubbleKey(selectedTask)
                val enrichedState = enrichKeyStateOnBubbleMain(
                    baseState = state,
                    bubbleData = bubbleData,
                    appKey = appKey,
                    taskKey = taskKey,
                    taskId = selectedTask.taskId,
                )

                val verdict = enterGate.evaluatePinch(
                    state = enrichedState,
                    packageName = packageName,
                    taskId = selectedTask.taskId,
                    appKey = appKey,
                    taskKey = taskKey,
                    nowMs = nowMs,
                )
                if (verdict is GateVerdict.Reject) {
                    logger(
                        Log.INFO,
                        "${pointerCount}-finger pinch rejected [${verdict.code}]: ${verdict.reason} ($packageName, pending=${enrichedState.pendingTransitionCount}, selected=$selectedLabel)",
                        null,
                    )
                    return@runOnBubbleMain
                }

                enterGate.markInFlight(packageName, selectedTask.taskId, nowMs)
                markedPkg = packageName
                markedTaskId = selectedTask.taskId

                // 主路径：convert-task（直接复用运行中任务并走真实 WM Shell 转场令牌）
                val convertMethod = BubbleMethodSelector.selectConvertTaskMethod(
                    collectMethods(controller.javaClass, "expandStackAndSelectBubble"),
                )
                val fallbackReason: String
                if (convertMethod != null) {
                    val convertTask = resolveConvertibleTask(controller, selectedTask)
                    if (convertTask != null && convertMethod.parameterTypes[0].isAssignableFrom(convertTask.javaClass)) {
                        val signature = BubbleMethodSelector.formatMethodSignature(convertMethod)
                        attemptedMethodSignature = signature
                        val args = BubbleMethodSelector.buildInvocationArgs(convertMethod, convertTask)
                        convertMethod.invoke(controller, *args)
                        schedulePostActionHealthCheck(controller)
                        logger(
                            Log.INFO,
                            "${pointerCount}-finger pinch -> converted task [convert-task]: $packageName (taskId=${convertTask.taskId}, method=$signature, pending=${enrichedState.pendingTransitionCount}, selected=$selectedLabel)",
                            null,
                        )
                        return@runOnBubbleMain
                    }
                    fallbackReason = "task-not-convertible"
                } else {
                    fallbackReason = "no-overload"
                }

                // 回退路径：intent-fallback（仅在无兼容重载或任务缺失 token/baseActivity 时使用）
                val launchIntent = try {
                    context.packageManager.getLaunchIntentForPackage(packageName)
                } catch (t: Throwable) {
                    logOnce("launch_intent_$packageName", "Resolve launch intent failed for $packageName: ${BubbleMethodSelector.formatThrowable(t)}")
                    null
                }
                if (launchIntent == null) {
                    enterGate.clearInFlight(packageName, selectedTask.taskId)
                    markedPkg = null
                    logger(
                        Log.INFO,
                        "${pointerCount}-finger pinch ignored: no launcher activity ($packageName)",
                        null,
                    )
                    return@runOnBubbleMain
                }
                launchIntent.setPackage(packageName)
                launchIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
                )

                val bubble = invokeGetOrCreateBubble(bubbleData, launchIntent)
                    ?: throw IllegalStateException("getOrCreateBubble returned null")

                attemptedMethodSignature = "expandStackAndSelectAppBubble"
                invokeExpandAppBubble(controller, bubble)
                schedulePostActionHealthCheck(controller)
                logger(
                    Log.INFO,
                    "${pointerCount}-finger pinch -> created bubble [intent-fallback:$fallbackReason]: $packageName (pending=${enrichedState.pendingTransitionCount}, selected=$selectedLabel)",
                    null,
                )
            } catch (t: Throwable) {
                if (markedPkg != null) {
                    enterGate.clearInFlight(markedPkg, markedTaskId)
                }
                val detail = BubbleMethodSelector.formatThrowable(t)
                val methodTag = attemptedMethodSignature?.let { " [$it]" }.orEmpty()
                logger(Log.ERROR, "Enter bubble failed$methodTag: $detail", t)
            }
        }
    }

    /**
     * 将当前处于展开状态的气泡应用退出气泡并恢复为全屏窗口。
     */
    fun exitBubbleToFullscreen(pointerCount: Int = 4) {
        val controller = controllerRef
        if (controller == null) {
            logger(Log.WARN, "${pointerCount}-finger spread ignored: BubbleController not ready", null)
            return
        }

        runOnBubbleMain(controller) {
            try {
                // 部分 Android 16/17 版本移除了 mIsEntered 字段，仅在字段存在时校验
                val isEnteredField = findField(controller.javaClass, "mIsEntered")
                if (isEnteredField != null) {
                    val isEntered = runCatching { isEnteredField.getBoolean(controller) }.getOrDefault(false)
                    if (!isEntered) {
                        logger(Log.INFO, "${pointerCount}-finger spread skipped: controller not entered", null)
                        return@runOnBubbleMain
                    }
                } else {
                    logOnce("missing_mIsEntered", "BubbleController.mIsEntered not found; skipping check")
                }

                val bubbleData = getFieldValue(controller, "mBubbleData") ?: return@runOnBubbleMain
                val state = readRuntimeStateOnBubbleMain(controller, bubbleData, SystemClock.elapsedRealtime())
                val selectedLabel = state.selectedBubbleKey ?: "none"

                val verdict = enterGate.evaluateSpread(state)
                if (verdict is GateVerdict.Reject) {
                    logger(
                        Log.INFO,
                        "${pointerCount}-finger spread rejected [${verdict.code}]: ${verdict.reason} (pending=${state.pendingTransitionCount}, selected=$selectedLabel)",
                        null,
                    )
                    return@runOnBubbleMain
                }

                val selectedBubble = getFieldValue(bubbleData, "mSelectedBubble") ?: run {
                    logger(
                        Log.INFO,
                        "${pointerCount}-finger spread skipped: mSelectedBubble is null (pending=${state.pendingTransitionCount})",
                        null,
                    )
                    return@runOnBubbleMain
                }
                val key = invokeNoArg(selectedBubble, "getKey") as? String ?: return@runOnBubbleMain
                val bubble = invokeSingleArg(bubbleData, "getBubbleInStackWithKey", key) ?: run {
                    logger(
                        Log.WARN,
                        "${pointerCount}-finger spread skipped: selected bubble not in stack ($key, pending=${state.pendingTransitionCount})",
                        null,
                    )
                    return@runOnBubbleMain
                }
                val taskView = invokeNoArg(bubble, "getTaskView")
                if (taskView == null) {
                    logger(
                        Log.WARN,
                        "${pointerCount}-finger spread skipped: taskView unavailable ($key, pending=${state.pendingTransitionCount})",
                        null,
                    )
                    return@runOnBubbleMain
                }

                invokeNoArg(taskView, "moveToFullscreen")
                schedulePostActionHealthCheck(controller)
                logger(
                    Log.INFO,
                    "${pointerCount}-finger spread -> exited bubble to fullscreen ($key, pending=${state.pendingTransitionCount})",
                    null,
                )
            } catch (t: Throwable) {
                logger(Log.ERROR, "Exit bubble failed: ${BubbleMethodSelector.formatThrowable(t)}", t)
            }
        }
    }

    private fun captureCandidate(candidate: Any?) {
        if (candidate == null) return
        if (candidate.javaClass.name != BUBBLE_CONTROLLER_CLASS) return
        if (controllerRef !== candidate) {
            controllerRef = candidate
            logger(Log.INFO, "BubbleController captured", null)
        }
    }

    private fun schedulePostActionHealthCheck(controller: Any) {
        pendingHealthCheckRunnable?.let { mainHandler.removeCallbacks(it) }
        val check = Runnable {
            if (controllerRef !== controller) return@Runnable
            runOnBubbleMain(controller) {
                runCatching {
                    inspectQueueHealthOnBubbleMain(controller, SystemClock.elapsedRealtime())
                }
            }
        }
        pendingHealthCheckRunnable = check
        mainHandler.postDelayed(check, POST_ACTION_HEALTH_CHECK_DELAY_MS)
    }

    private fun inspectQueueHealthOnBubbleMain(controller: Any, nowMs: Long): QueueHealthSnapshot {
        val transitions = resolveTaskViewTransitions(controller) ?: run {
            logOnce("missing_task_view_transitions", "TaskViewTransitions unavailable; queue gate degraded")
            return queueHealthTracker.observe(pendingCount = 0, headObject = null, nowMs = nowMs)
        }

        val pendingField = findField(transitions.javaClass, "mPending")
        if (pendingField != null) {
            val pendingList = runCatching { pendingField.get(transitions) as? List<*> }
                .onFailure { logOnce("read_mPending", "Read TaskViewTransitions.mPending failed: ${it.message}") }
                .getOrNull()
            if (pendingList != null) {
                return queueHealthTracker.observe(
                    pendingCount = pendingList.size,
                    headObject = pendingList.firstOrNull(),
                    nowMs = nowMs,
                )
            }
        }

        val hasPending = runCatching { invokeNoArg(transitions, "hasPending") as? Boolean }
            .onFailure { logOnce("call_hasPending", "Call TaskViewTransitions.hasPending() failed: ${it.message}") }
            .getOrNull()
        if (hasPending != null) {
            return queueHealthTracker.observe(
                pendingCount = if (hasPending) 1 else 0,
                headObject = null,
                nowMs = nowMs,
            )
        }

        logOnce("queue_probe_unavailable", "Neither mPending nor hasPending() accessible on TaskViewTransitions")
        return queueHealthTracker.observe(pendingCount = 0, headObject = null, nowMs = nowMs)
    }

    private fun resolveTaskViewTransitions(controller: Any): Any? {
        val bubbleTransitions = getFieldValue(controller, "mBubbleTransitions")
        if (bubbleTransitions != null) {
            getFieldValue(bubbleTransitions, "mTaskViewTransitions")?.let { return it }
        }
        return getFieldValue(controller, "mTaskViewTransitions")
    }

    private fun readRuntimeStateOnBubbleMain(
        controller: Any,
        bubbleData: Any,
        nowMs: Long,
    ): BubbleRuntimeState {
        val queueHealth = inspectQueueHealthOnBubbleMain(controller, nowMs)
        val stackView = getFieldValue(controller, "mStackView")
        val layerView = getFieldValue(controller, "mLayerView")

        val stackExpanded = (stackView != null && getBooleanField(stackView, "mIsExpanded", false)) ||
            (layerView != null && (invokeNoArgOrNull(layerView, "isExpanded") as? Boolean == true)) ||
            (invokeNoArgOrNull(bubbleData, "isExpanded") as? Boolean == true) ||
            (invokeNoArgOrNull(controller, "isStackExpanded") as? Boolean == true)

        val expansionAnimating = stackView != null && (
            getBooleanField(stackView, "mIsExpansionAnimating", false) ||
                getBooleanField(stackView, "mIsBubbleSwitchAnimating", false)
            )

        val activeKeys = HashSet<String>()
        val activePkgs = HashSet<String>()
        val activeTaskIds = HashSet<Int>()
        val pendingKeys = HashSet<String>()
        val pendingPkgs = HashSet<String>()
        var hasPreparing = false

        val activeList = readBubbleList(bubbleData, "mBubbles", "getBubbles")
        for (bubble in activeList) {
            if (bubble == null) continue
            collectBubbleMetadata(bubble, activeKeys, activePkgs, activeTaskIds)
            if (hasPreparingTransition(bubble)) hasPreparing = true
        }

        val pendingMap = getFieldValue(bubbleData, "mPendingBubbles") as? Map<*, *>
        if (pendingMap != null) {
            for ((k, bubble) in pendingMap) {
                (k as? String)?.let { pendingKeys.add(it) }
                if (bubble != null) {
                    collectBubbleMetadata(bubble, pendingKeys, pendingPkgs, null)
                    if (hasPreparingTransition(bubble)) hasPreparing = true
                }
            }
        }

        val selectedBubble = getFieldValue(bubbleData, "mSelectedBubble")
        val selectedKey = selectedBubble?.let { invokeNoArgOrNull(it, "getKey") as? String }
        if (selectedBubble != null && hasPreparingTransition(selectedBubble)) {
            hasPreparing = true
        }

        return BubbleRuntimeState(
            pendingTransitionCount = queueHealth.pendingCount,
            isStackExpanded = stackExpanded,
            isExpansionAnimating = expansionAnimating,
            hasPreparingTransition = hasPreparing,
            activeStackKeys = activeKeys,
            activeStackPackages = activePkgs,
            activeStackTaskIds = activeTaskIds,
            pendingBubbleKeys = pendingKeys,
            pendingBubblePackages = pendingPkgs,
            selectedBubbleKey = selectedKey,
        )
    }

    private fun enrichKeyStateOnBubbleMain(
        baseState: BubbleRuntimeState,
        bubbleData: Any,
        appKey: String,
        taskKey: String,
        taskId: Int,
    ): BubbleRuntimeState {
        val activeKeys = HashSet(baseState.activeStackKeys)
        val activeTaskIds = HashSet(baseState.activeStackTaskIds)

        // 只检查活跃栈，不调用 hasAnyBubbleWithKey（会误命中溢出区导致无法再次进入气泡）
        if (invokeSingleArgOrNull(bubbleData, "hasBubbleInStackWithKey", appKey) as? Boolean == true) {
            activeKeys.add(appKey)
        }
        if (invokeSingleArgOrNull(bubbleData, "hasBubbleInStackWithKey", taskKey) as? Boolean == true) {
            activeKeys.add(taskKey)
        }
        if (taskId > 0 && invokeIntArgOrNull(bubbleData, "getBubbleInStackWithTaskId", taskId) != null) {
            activeTaskIds.add(taskId)
        }

        return baseState.copy(
            activeStackKeys = activeKeys,
            activeStackTaskIds = activeTaskIds,
        )
    }

    private fun collectBubbleMetadata(
        bubble: Any,
        keys: MutableSet<String>,
        packages: MutableSet<String>,
        taskIds: MutableSet<Int>?,
    ) {
        val key = invokeNoArgOrNull(bubble, "getKey") as? String
        if (!key.isNullOrBlank()) keys.add(key)

        if (isAppBubble(bubble, key)) {
            val pkg = invokeNoArgOrNull(bubble, "getPackageName") as? String
            if (!pkg.isNullOrBlank()) packages.add(pkg)
        }

        if (taskIds != null) {
            val taskId = (invokeNoArgOrNull(bubble, "getTaskId") as? Int) ?: -1
            if (taskId > 0) taskIds.add(taskId)
        }
    }

    private fun isAppBubble(candidate: Any, knownKey: String?): Boolean {
        val viaIsApp = runCatching { invokeNoArg(candidate, "isApp") as? Boolean }
            .onFailure { logOnce("bubble_isApp", "Bubble.isApp() unavailable: ${it.message}") }
            .getOrNull()
        if (viaIsApp != null) return viaIsApp

        val viaIsAppBubble = runCatching { invokeNoArg(candidate, "isAppBubble") as? Boolean }
            .onFailure { logOnce("bubble_isAppBubble", "Bubble.isAppBubble() unavailable: ${it.message}") }
            .getOrNull()
        if (viaIsAppBubble != null) return viaIsAppBubble

        val key = knownKey ?: invokeNoArgOrNull(candidate, "getKey") as? String
        return key?.startsWith(KEY_APP_BUBBLE_PREFIX) == true
    }

    private fun hasPreparingTransition(bubble: Any): Boolean {
        return runCatching { invokeNoArgOrNull(bubble, "getPreparingTransition") != null }
            .getOrDefault(false)
    }

    private fun readBubbleList(bubbleData: Any, fieldName: String, getterName: String): List<*> {
        val fromField = getFieldValue(bubbleData, fieldName) as? List<*>
        if (fromField != null) return fromField
        return (invokeNoArgOrNull(bubbleData, getterName) as? List<*>) ?: emptyList<Any>()
    }

    private fun toCandidate(index: Int, task: ActivityManager.RunningTaskInfo): ForegroundTaskCandidate {
        val pkg = task.topActivity?.packageName
            ?: task.baseActivity?.packageName
            ?: readComponentPackageName(task, "realActivity")
        val windowingMode = invokeNoArgOrNull(task, "getWindowingMode") as? Int
        val activityType = (invokeNoArgOrNull(task, "getActivityType") as? Int)
            ?: getIntFieldOrNull(task, "topActivityType")
        val isVisible = runCatching { task.isVisible }
            .getOrElse { getBooleanField(task, "isVisible", true) }
        val isAppBubble = getBooleanField(task, "isAppBubble", false)
        val displayId = getIntFieldOrNull(task, "displayId") ?: 0
        return ForegroundTaskCandidate(
            index = index,
            taskId = task.taskId,
            packageName = pkg,
            windowingMode = windowingMode,
            activityType = activityType,
            isVisible = isVisible,
            isAppBubble = isAppBubble,
            displayId = displayId,
        )
    }

    private fun resolveConvertibleTask(
        controller: Any,
        fallbackTask: ActivityManager.RunningTaskInfo,
    ): ActivityManager.RunningTaskInfo? {
        // 优先从 WM Shell 的 mTaskOrganizer 读取权威 RunningTaskInfo（含完整的 token/baseActivity）
        val organizer = getFieldValue(controller, "mTaskOrganizer")
        if (organizer != null && fallbackTask.taskId > 0) {
            val fromOrganizer = invokeIntArgOrNull(
                organizer,
                "getRunningTaskInfo",
                fallbackTask.taskId,
            ) as? ActivityManager.RunningTaskInfo
            if (fromOrganizer != null && isConvertibleTask(fromOrganizer)) {
                return fromOrganizer
            }
        }
        return if (isConvertibleTask(fallbackTask)) fallbackTask else null
    }

    private fun isConvertibleTask(task: ActivityManager.RunningTaskInfo): Boolean {
        return task.taskId > 0 &&
            task.baseActivity != null &&
            getFieldValue(task, "token") != null
    }

    private fun resolveAppBubbleKey(packageName: String): String {
        val user = Process.myUserHandle()
        val fallback = "${KEY_APP_BUBBLE_PREFIX}${user.hashCode()}:$packageName"
        return runCatching {
            val bubbleClass = classLoader.loadClass(BUBBLE_CLASS)
            val method = bubbleClass.declaredMethods.firstOrNull { m ->
                m.name == "getAppBubbleKeyForApp" &&
                    m.parameterCount == 2 &&
                    m.parameterTypes[0] == String::class.java &&
                    m.parameterTypes[1].isInstance(user)
            }?.apply { isAccessible = true }
            (method?.invoke(null, packageName, user) as? String) ?: fallback
        }.onFailure {
            logOnce("key_for_app", "Bubble.getAppBubbleKeyForApp unavailable: ${it.message}")
        }.getOrDefault(fallback)
    }

    private fun resolveTaskBubbleKey(task: ActivityManager.RunningTaskInfo): String {
        val fallback = "${KEY_APP_BUBBLE_PREFIX}${task.taskId}"
        return runCatching {
            val bubbleClass = classLoader.loadClass(BUBBLE_CLASS)
            val method = bubbleClass.declaredMethods.firstOrNull { m ->
                m.name == "getAppBubbleKeyForTask" &&
                    m.parameterCount == 1 &&
                    m.parameterTypes[0].isAssignableFrom(task.javaClass)
            }?.apply { isAccessible = true }
            (method?.invoke(null, task) as? String) ?: fallback
        }.onFailure {
            logOnce("key_for_task", "Bubble.getAppBubbleKeyForTask unavailable: ${it.message}")
        }.getOrDefault(fallback)
    }

    private fun runOnBubbleMain(controller: Any, action: Runnable): Boolean {
        return try {
            val mainExecutor = getFieldValue(controller, "mMainExecutor")
                ?: throw IllegalStateException("mMainExecutor is null")
            if (mainExecutor is Executor) {
                mainExecutor.execute(action)
            } else {
                invokeSingleArg(mainExecutor, "execute", action)
            }
            true
        } catch (t: Throwable) {
            logger(Log.ERROR, "Dispatch to wmshell.main failed: ${t.message}", t)
            false
        }
    }

    private fun invokeGetOrCreateBubble(bubbleData: Any, launchIntent: Intent): Any? {
        val user = Process.myUserHandle()
        val method = findMethod(bubbleData.javaClass, "getOrCreateBubble") { m ->
            m.parameterCount == 2 &&
                Intent::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                m.parameterTypes[1].isInstance(user)
        } ?: throw NoSuchMethodException("BubbleData.getOrCreateBubble(Intent, UserHandle) not found")
        return method.invoke(bubbleData, launchIntent, user)
    }

    private fun invokeExpandAppBubble(controller: Any, bubble: Any) {
        val candidates = collectMethods(controller.javaClass, "expandStackAndSelectAppBubble")
            .filter { m ->
                m.parameterCount >= 1 &&
                    m.parameterTypes[0].isAssignableFrom(bubble.javaClass) &&
                    (1 until m.parameterCount).all { idx -> !m.parameterTypes[idx].isPrimitive }
            }
            .sortedBy { if (it.parameterCount == 3) 0 else it.parameterCount }

        val target = candidates.firstOrNull()
            ?: throw NoSuchMethodException("BubbleController.expandStackAndSelectAppBubble(...) not found")

        val args = BubbleMethodSelector.buildInvocationArgs(target, bubble)
        target.invoke(controller, *args)
    }

    private fun invokeNoArg(target: Any, name: String): Any? {
        val method = findMethod(target.javaClass, name) { it.parameterCount == 0 }
            ?: throw NoSuchMethodException("${target.javaClass.name}.$name() not found")
        return method.invoke(target)
    }

    private fun invokeNoArgOrNull(target: Any, name: String): Any? {
        val method = findMethod(target.javaClass, name) { it.parameterCount == 0 } ?: return null
        return runCatching { method.invoke(target) }.getOrNull()
    }

    private fun invokeSingleArg(target: Any, name: String, arg: Any): Any? {
        val method = findMethod(target.javaClass, name) { m ->
            m.parameterCount == 1 && m.parameterTypes[0].isAssignableFrom(arg.javaClass)
        } ?: throw NoSuchMethodException("${target.javaClass.name}.$name(${arg.javaClass.name}) not found")
        return method.invoke(target, arg)
    }

    private fun invokeSingleArgOrNull(target: Any, name: String, arg: Any): Any? {
        val method = findMethod(target.javaClass, name) { m ->
            m.parameterCount == 1 && m.parameterTypes[0].isAssignableFrom(arg.javaClass)
        } ?: return null
        return runCatching { method.invoke(target, arg) }.getOrNull()
    }

    private fun invokeIntArgOrNull(target: Any, name: String, arg: Int): Any? {
        val method = findMethod(target.javaClass, name) { m ->
            m.parameterCount == 1 &&
                (m.parameterTypes[0] == Int::class.javaPrimitiveType || m.parameterTypes[0] == Int::class.javaObjectType)
        } ?: return null
        return runCatching { method.invoke(target, arg) }.getOrNull()
    }

    private fun getFieldValue(target: Any, fieldName: String): Any? {
        val field = findField(target.javaClass, fieldName) ?: return null
        return runCatching { field.get(target) }.getOrNull()
    }

    private fun getIntFieldOrNull(target: Any, fieldName: String): Int? {
        val field = findField(target.javaClass, fieldName) ?: return null
        return runCatching { field.getInt(target) }.getOrNull()
    }

    private fun getBooleanField(target: Any, fieldName: String, defaultValue: Boolean): Boolean {
        return getBooleanFieldOrNull(target, fieldName) ?: defaultValue
    }

    private fun getBooleanFieldOrNull(target: Any, fieldName: String): Boolean? {
        val field = findField(target.javaClass, fieldName) ?: return null
        return runCatching { field.getBoolean(target) }.getOrNull()
    }

    private fun readComponentPackageName(target: Any, fieldName: String): String? {
        val component = getFieldValue(target, fieldName) as? android.content.ComponentName ?: return null
        return component.packageName
    }

    private fun findField(clazz: Class<*>, name: String): Field? {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            try {
                return current.getDeclaredField(name).apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return null
    }

    private fun findMethod(clazz: Class<*>, name: String, predicate: (Method) -> Boolean): Method? {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            current.declaredMethods.firstOrNull { it.name == name && predicate(it) }?.let {
                it.isAccessible = true
                return it
            }
            current = current.superclass
        }
        return null
    }

    private fun collectMethods(clazz: Class<*>, name: String): List<Method> {
        val result = ArrayList<Method>()
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            current.declaredMethods.forEach { method ->
                if (method.name == name) {
                    method.isAccessible = true
                    result.add(method)
                }
            }
            current = current.superclass
        }
        return result
    }

    private fun logOnce(key: String, message: String) {
        if (loggedReflectionFailures.add(key)) {
            logger(Log.WARN, message, null)
        }
    }

    private companion object {
        const val BUBBLE_CLASS = "com.android.wm.shell.bubbles.Bubble"
        const val BUBBLE_CONTROLLER_CLASS = "com.android.wm.shell.bubbles.BubbleController"
        const val BUBBLE_FACTORY_CLASS =
            "com.android.wm.shell.dagger.BubbleModule_ProvideBubbleControllerFactory"
        const val KEY_APP_BUBBLE_PREFIX = "key_app_bubble:"
        const val POST_ACTION_HEALTH_CHECK_DELAY_MS = 1_000L
        val FALLBACK_CAPTURE_METHODS = listOf("onConfigurationChanged", "onThemeChanged", "onUserChanged")
    }
}

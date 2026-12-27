package com.lntano.pinchbubble.hook

import android.app.ActivityManager
import android.app.TaskInfo
import com.lntano.pinchbubble.model.GestureConfig
import java.lang.ref.WeakReference
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * 气泡状态机纯逻辑闸门与辅助选择器（零 UI / R / AndroidX 依赖，可在 JVM 单元测试直接验证）。
 */
internal sealed class ForegroundLookupResult {
    data class Package(val packageName: String) : ForegroundLookupResult()
    data class SystemSurface(val reason: String, val packageName: String? = null) : ForegroundLookupResult()
    data object Unavailable : ForegroundLookupResult()
}

/**
 * 结合黑白名单配置、三态气泡展开状态与前台包名，在首次 3/4 指落屏时输出一次性门控决策。
 * 仅在明确读到 isStackExpanded == false 时拦截退出手势；为 null（反射失败）时回退原有退出逻辑，绝不锁死退出。
 */
internal object GestureGateEvaluator {
    fun evaluate(
        config: GestureConfig,
        isStackExpanded: Boolean?,
        foreground: ForegroundLookupResult,
        homePackage: String?,
    ): GestureGateDecision {
        val allowSpread = config.spreadToExit && (isStackExpanded != false)
        val allowPinch = if (!config.pinchToEnter || isStackExpanded == true) {
            false
        } else {
            when (foreground) {
                is ForegroundLookupResult.SystemSurface -> false
                ForegroundLookupResult.Unavailable -> config.isPinchAllowedForUnknownForeground()
                is ForegroundLookupResult.Package -> !config.shouldIgnorePackage(foreground.packageName, homePackage)
            }
        }
        return GestureGateDecision(
            allowPinch = allowPinch,
            allowSpread = allowSpread,
        )
    }
}

internal object BubbleStateConstants {
    const val WINDOWING_MODE_FULLSCREEN = 1
    const val ACTIVITY_TYPE_HOME = 2
    const val ACTIVITY_TYPE_RECENTS = 3
    const val ACTIVITY_TYPE_ASSISTANT = 4
    const val ACTIVITY_TYPE_DREAM = 5
    const val DEFAULT_IN_FLIGHT_TTL_MS = 3_000L
    const val DEFAULT_QUEUE_STUCK_MS = 10_000L
}

internal data class ForegroundTaskCandidate(
    val index: Int,
    val taskId: Int,
    val packageName: String?,
    val windowingMode: Int?,
    val activityType: Int?,
    val isVisible: Boolean,
    val isAppBubble: Boolean,
    val displayId: Int,
)

internal sealed class ForegroundTaskDecision {
    data class Selected(val candidate: ForegroundTaskCandidate) : ForegroundTaskDecision()
    data class Ignored(val reason: String, val packageName: String? = null) : ForegroundTaskDecision()
}

/**
 * 从 getRunningTasks(N) 候选列表中筛选最顶层全屏可见应用任务。
 * 遇到气泡（MULTI_WINDOW / isAppBubble）或分屏任务时跳过；
 * 遇到最顶层全屏的桌面、最近任务、系统覆盖层或已是活跃气泡的应用时立即停止，绝不穿透选中后台任务。
 */
internal object ForegroundTaskSelector {
    fun select(
        candidates: List<ForegroundTaskCandidate>,
        activeBubblePackages: Set<String>,
        targetDisplayId: Int = 0,
    ): ForegroundTaskDecision {
        for (candidate in candidates) {
            if (candidate.displayId != targetDisplayId) continue
            if (!candidate.isVisible) continue
            if (candidate.isAppBubble) continue
            val mode = candidate.windowingMode
            if (mode != null && mode != BubbleStateConstants.WINDOWING_MODE_FULLSCREEN) continue

            // 已命中主屏最顶层的全屏可见任务，后续无论如何都不再穿透到下层后台任务
            return when (candidate.activityType) {
                BubbleStateConstants.ACTIVITY_TYPE_HOME ->
                    ForegroundTaskDecision.Ignored("home launcher", candidate.packageName)

                BubbleStateConstants.ACTIVITY_TYPE_RECENTS ->
                    ForegroundTaskDecision.Ignored("recents", candidate.packageName)

                BubbleStateConstants.ACTIVITY_TYPE_ASSISTANT,
                BubbleStateConstants.ACTIVITY_TYPE_DREAM,
                -> ForegroundTaskDecision.Ignored("system overlay", candidate.packageName)

                else -> {
                    val pkg = candidate.packageName
                    when {
                        pkg.isNullOrBlank() ->
                            ForegroundTaskDecision.Ignored("empty package")

                        pkg in activeBubblePackages ->
                            ForegroundTaskDecision.Ignored("already active bubble", pkg)

                        else -> ForegroundTaskDecision.Selected(candidate)
                    }
                }
            }
        }
        return ForegroundTaskDecision.Ignored("no visible fullscreen task")
    }
}

internal data class BubbleRuntimeState(
    val pendingTransitionCount: Int = 0,
    val isStackExpanded: Boolean = false,
    val isExpansionAnimating: Boolean = false,
    val hasPreparingTransition: Boolean = false,
    val activeStackKeys: Set<String> = emptySet(),
    val activeStackPackages: Set<String> = emptySet(),
    val activeStackTaskIds: Set<Int> = emptySet(),
    val pendingBubbleKeys: Set<String> = emptySet(),
    val pendingBubblePackages: Set<String> = emptySet(),
    val selectedBubbleKey: String? = null,
)

internal sealed class GateVerdict {
    data object Allow : GateVerdict()
    data class Reject(val code: String, val reason: String) : GateVerdict()
}

/**
 * 气泡进入/退出幂等与忙碌闸门（仅在 wmshell.main 单线程调用）。
 * 注意：故意不拦截溢出区（mOverflowBubbles），避免用户手动关闭到溢出区的应用无法再次捏合进入。
 */
internal class BubbleEnterGate(
    private val inFlightTtlMs: Long = BubbleStateConstants.DEFAULT_IN_FLIGHT_TTL_MS,
) {
    private data class InFlightEntry(
        val packageName: String,
        val taskId: Int,
        val startedAtMs: Long,
    )

    private val inFlightEntries = ArrayList<InFlightEntry>()

    fun evaluatePinch(
        state: BubbleRuntimeState,
        packageName: String,
        taskId: Int,
        appKey: String?,
        taskKey: String?,
        nowMs: Long,
    ): GateVerdict {
        pruneInFlight(state, nowMs)

        if (state.pendingTransitionCount > 0) {
            return GateVerdict.Reject("busy", "pending=${state.pendingTransitionCount}")
        }
        if (state.isExpansionAnimating) {
            return GateVerdict.Reject("busy", "expansion animating")
        }
        if (state.hasPreparingTransition) {
            return GateVerdict.Reject("busy", "preparing transition active")
        }
        if (state.isStackExpanded) {
            return GateVerdict.Reject("expanded", "bubble stack already expanded")
        }

        if (appKey != null && (appKey in state.activeStackKeys || appKey in state.pendingBubbleKeys)) {
            return GateVerdict.Reject("exists", "appKey=$appKey")
        }
        if (taskKey != null && (taskKey in state.activeStackKeys || taskKey in state.pendingBubbleKeys)) {
            return GateVerdict.Reject("exists", "taskKey=$taskKey")
        }
        if (taskId > 0 && taskId in state.activeStackTaskIds) {
            return GateVerdict.Reject("exists", "taskId=$taskId")
        }
        if (packageName in state.activeStackPackages || packageName in state.pendingBubblePackages) {
            return GateVerdict.Reject("exists", "package=$packageName")
        }

        val matchingInFlight = inFlightEntries.firstOrNull { entry ->
            entry.packageName == packageName || (taskId > 0 && entry.taskId == taskId)
        }
        if (matchingInFlight != null) {
            val ageMs = (nowMs - matchingInFlight.startedAtMs).coerceAtLeast(0L)
            return GateVerdict.Reject("in_flight", "package=${matchingInFlight.packageName}, age=${ageMs}ms")
        }

        return GateVerdict.Allow
    }

    fun evaluateSpread(state: BubbleRuntimeState): GateVerdict {
        if (state.pendingTransitionCount > 0) {
            return GateVerdict.Reject("busy", "pending=${state.pendingTransitionCount}")
        }
        if (state.isExpansionAnimating) {
            return GateVerdict.Reject("busy", "expansion animating")
        }
        if (state.hasPreparingTransition) {
            return GateVerdict.Reject("busy", "preparing transition active")
        }
        if (!state.isStackExpanded) {
            return GateVerdict.Reject("not_expanded", "no expanded bubble")
        }
        return GateVerdict.Allow
    }

    fun markInFlight(packageName: String, taskId: Int, nowMs: Long) {
        inFlightEntries.removeAll { it.packageName == packageName || (taskId > 0 && it.taskId == taskId) }
        inFlightEntries.add(InFlightEntry(packageName = packageName, taskId = taskId, startedAtMs = nowMs))
    }

    fun clearInFlight(packageName: String, taskId: Int) {
        inFlightEntries.removeAll { it.packageName == packageName || (taskId > 0 && it.taskId == taskId) }
    }

    fun pruneInFlight(state: BubbleRuntimeState, nowMs: Long) {
        inFlightEntries.removeAll { entry ->
            val expired = nowMs < entry.startedAtMs || (nowMs - entry.startedAtMs) >= inFlightTtlMs
            val enteredActiveStack = entry.packageName in state.activeStackPackages ||
                (entry.taskId > 0 && entry.taskId in state.activeStackTaskIds)
            expired || enteredActiveStack
        }
    }
}

internal data class QueueHealthSnapshot(
    val pendingCount: Int = 0,
    val busyDurationMs: Long = 0L,
    val isStuck: Boolean = false,
)

/**
 * 追踪 WM Shell TaskViewTransitions.mPending 队头停留时长。
 * 通过 WeakReference 持有队头对象引用，避免在队列卡死场景下额外造成内存泄漏。
 */
internal class BubbleQueueHealthTracker(
    private val stuckThresholdMs: Long = BubbleStateConstants.DEFAULT_QUEUE_STUCK_MS,
) {
    private var headRef: WeakReference<Any>? = null
    private var trackingNullHead: Boolean = false
    private var busySinceMs: Long = 0L

    @Volatile
    var latest: QueueHealthSnapshot = QueueHealthSnapshot()
        private set

    fun observe(pendingCount: Int, headObject: Any?, nowMs: Long): QueueHealthSnapshot {
        if (pendingCount <= 0) {
            headRef = null
            trackingNullHead = false
            busySinceMs = 0L
            return QueueHealthSnapshot(pendingCount = 0, busyDurationMs = 0L, isStuck = false).also {
                latest = it
            }
        }

        val elapsedMs = if (headObject != null) {
            val sameHead = !trackingNullHead && headRef?.get() === headObject && busySinceMs > 0L && nowMs >= busySinceMs
            if (sameHead) {
                nowMs - busySinceMs
            } else {
                headRef = WeakReference(headObject)
                trackingNullHead = false
                busySinceMs = nowMs
                0L
            }
        } else {
            // 仅 hasPending() 可用时退化为连续忙碌时长统计
            val continuing = trackingNullHead && busySinceMs > 0L && nowMs >= busySinceMs
            if (continuing) {
                nowMs - busySinceMs
            } else {
                headRef = null
                trackingNullHead = true
                busySinceMs = nowMs
                0L
            }
        }

        return QueueHealthSnapshot(
            pendingCount = pendingCount,
            busyDurationMs = elapsedMs,
            isStuck = elapsedMs >= stuckThresholdMs,
        ).also { latest = it }
    }
}

/**
 * 兼容匹配 Android 16/17 BubbleController.expandStackAndSelectBubble 的 RunningTaskInfo / TaskInfo 重载。
 */
internal object BubbleMethodSelector {
    private const val TARGET_METHOD_NAME = "expandStackAndSelectBubble"

    fun selectConvertTaskMethod(methods: List<Method>): Method? {
        return methods
            .asSequence()
            .filter { method ->
                if (method.name != TARGET_METHOD_NAME) return@filter false
                if (method.parameterCount < 1) return@filter false
                val firstParam = method.parameterTypes[0]
                val isTaskParam = firstParam == ActivityManager.RunningTaskInfo::class.java ||
                    firstParam == TaskInfo::class.java
                if (!isTaskParam) return@filter false
                (1 until method.parameterCount).all { idx -> !method.parameterTypes[idx].isPrimitive }
            }
            .sortedWith(
                compareBy<Method>(
                    { priorityOf(it) },
                    { if (it.parameterTypes[0] == ActivityManager.RunningTaskInfo::class.java) 0 else 1 },
                ),
            )
            .firstOrNull()
            ?.apply { isAccessible = true }
    }

    fun formatMethodSignature(method: Method): String {
        val params = method.parameterTypes.joinToString(", ") { type ->
            type.simpleName.ifBlank { type.name }
        }
        return "${method.name}($params)"
    }

    /**
     * 构造反射调用参数：首参固定为目标对象，其余参数中除 BubbleBarLocation 外的枚举自动选取安全非空常量
     * （避免 Android 17 BubbleLogger.logEntryPoint 对 null EntryPoint 调用 ordinal() 抛 NPE）；
     * BubbleBarLocation 与 DragData 等可选参数保持 null，不改变用户气泡停靠位置。
     */
    fun buildInvocationArgs(method: Method, firstArg: Any): Array<Any?> {
        val args = arrayOfNulls<Any?>(method.parameterCount)
        if (args.isNotEmpty()) {
            args[0] = firstArg
        }
        for (idx in 1 until method.parameterCount) {
            val paramType = method.parameterTypes[idx]
            if (paramType.isEnum && !paramType.simpleName.contains("BubbleBarLocation")) {
                args[idx] = selectSafeEnumConstant(paramType)
            }
        }
        return args
    }

    /**
     * 解包 InvocationTargetException，避免反射异常日志仅打印 "null"。
     */
    fun formatThrowable(error: Throwable): String {
        val root = if (error is InvocationTargetException) {
            error.targetException ?: error
        } else {
            error
        }
        val simpleName = root.javaClass.simpleName.ifBlank { root.javaClass.name }
        val message = root.message
        return if (message.isNullOrBlank()) simpleName else "$simpleName: $message"
    }

    private fun selectSafeEnumConstant(enumType: Class<*>): Any? {
        val constants = enumType.enumConstants ?: return null
        if (constants.isEmpty()) return null
        val byName = constants.mapNotNull { c ->
            (c as? Enum<*>)?.let { it.name.uppercase() to c }
        }
        for (preferred in PREFERRED_ENUM_NAMES) {
            byName.firstOrNull { (name, _) -> name == preferred }?.let { return it.second }
        }
        for (preferred in PREFERRED_ENUM_NAMES) {
            byName.firstOrNull { (name, _) -> name.contains(preferred) }?.let { return it.second }
        }
        return constants.firstOrNull()
    }

    private fun priorityOf(method: Method): Int {
        return when (method.parameterCount) {
            1 -> 0
            2 -> {
                val secondName = method.parameterTypes[1].simpleName
                if (secondName.contains("BubbleBarLocation") ||
                    secondName.contains("DragData") ||
                    secondName.contains("EntryPoint")
                ) {
                    1
                } else {
                    2
                }
            }
            else -> 3 + method.parameterCount
        }
    }

    private val PREFERRED_ENUM_NAMES = listOf(
        "KEYBOARD_SHORTCUT",
        "GESTURE",
        "RECENTS",
        "OVERVIEW",
        "TASK_MENU",
        "APP_MENU",
        "LAUNCHER_ICON_MENU",
        "TASKBAR_ICON_MENU",
        "ALL_APPS_ICON_MENU",
        "UNKNOWN",
        "OTHER",
    )
}

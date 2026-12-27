package com.lntano.pinchbubble.hook

import android.view.InputDevice
import android.view.MotionEvent
import com.lntano.pinchbubble.model.GestureConfig
import kotlin.math.sqrt

enum class GestureAction {
    PINCH_ENTER_BUBBLE,
    SPREAD_EXIT_BUBBLE,
}

enum class TouchPhase {
    DOWN_OR_POINTER_DOWN,
    POINTER_UP,
    MOVE,
    UP_OR_CANCEL,
}

data class PointerPoint(
    val x: Float,
    val y: Float,
)

/**
 * 第 3 指（或合帧直达 4 指）落下时的一次性门控判定结果。
 */
data class GestureGateDecision(
    val allowPinch: Boolean,
    val allowSpread: Boolean,
) {
    val isCompletelyIgnored: Boolean
        get() = !allowPinch && !allowSpread
}

/**
 * 三指 / 四指收拢与张开手势识别状态机。
 * 热路径采用纯基本类型计算，120Hz 高频触摸回调零对象分配、零磁盘与 IPC IO。
 * 当首次达到 3/4 指时仅触发一次 evaluateGate；若被忽略则保持 gestureIgnored 直至全部手指抬起或取消，
 * 期间绝不重复查询前台任务、不触发震动，也绝不调用 pilferPointers()。
 * 当 4 指依次落屏（3 -> 4）且尚未触发时，平滑重锚定至 4 指起点半径并沿用同一次判定。
 */
class FourFingerGestureRecognizer(
    private val timeoutMs: Long = GestureConfig.GESTURE_TIMEOUT_MS,
    private val cooldownMs: Long = GestureConfig.TRIGGER_COOLDOWN_MS,
) {
    private var tracking: Boolean = false
    private var triggered: Boolean = false
    private var startTimeMs: Long = 0L
    private var startRadiusPx: Float = 0f
    private var trackedPointerCount: Int = 0
    private var lastTriggerTimeMs: Long = Long.MIN_VALUE

    // 整段触摸生命周期状态，仅在 ACTION_UP / ACTION_CANCEL 复位
    private var gestureIgnored: Boolean = false
    private var gestureEvaluated: Boolean = false
    private var allowPinchForGesture: Boolean = true
    private var allowSpreadForGesture: Boolean = true

    var lastTriggeredPointerCount: Int = 0
        private set

    fun reset() {
        resetTrackingOnly()
        gestureIgnored = false
        gestureEvaluated = false
        allowPinchForGesture = true
        allowSpreadForGesture = true
    }

    private fun resetTrackingOnly() {
        tracking = false
        triggered = false
        startTimeMs = 0L
        startRadiusPx = 0f
        trackedPointerCount = 0
    }

    /**
     * Android 触摸热路径入口：非 3/4 指事件或已忽略手势直接短路返回，零临时对象分配。
     */
    fun onMotionEvent(
        event: MotionEvent,
        density: Float,
        config: GestureConfig,
        evaluateGate: (() -> GestureGateDecision)? = null,
    ): GestureAction? {
        val action = event.actionMasked
        val pointerCount = event.pointerCount

        return when (action) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                reset()
                null
            }

            // 单指抬起但仍有手指在屏幕上：若整段手势已被忽略则持续忽略直至最后手指抬起
            MotionEvent.ACTION_POINTER_UP -> {
                if (gestureIgnored) return null
                resetTrackingOnly()
                null
            }

            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (gestureIgnored) return null
                if (!triggered &&
                    isSupportedPointerCount(pointerCount) &&
                    event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) &&
                    isGestureConfigured(config)
                ) {
                    if (!ensureGestureEvaluated(evaluateGate)) {
                        return null
                    }
                    startTracking(event.eventTime, averageRadius(event), pointerCount)
                } else if (!triggered) {
                    resetTrackingOnly()
                }
                null
            }

            MotionEvent.ACTION_MOVE -> {
                if (gestureIgnored || !tracking) return null
                if (pointerCount != trackedPointerCount) {
                    resetTrackingOnly()
                    return null
                }
                if (triggered) return null
                evaluateMove(
                    eventTimeMs = event.eventTime,
                    currentRadiusPx = averageRadius(event),
                    density = density,
                    config = config,
                )
            }

            else -> null
        }
    }

    /**
     * 平台无关帧入口，用于 JVM 单元测试覆盖完整状态机。
     */
    fun onTouchFrame(
        phase: TouchPhase,
        isTouchscreen: Boolean,
        eventTimeMs: Long,
        pointers: List<PointerPoint>,
        density: Float,
        config: GestureConfig,
        evaluateGate: (() -> GestureGateDecision)? = null,
    ): GestureAction? {
        val pointerCount = pointers.size

        return when (phase) {
            TouchPhase.UP_OR_CANCEL -> {
                reset()
                null
            }

            TouchPhase.POINTER_UP -> {
                if (gestureIgnored) return null
                resetTrackingOnly()
                null
            }

            TouchPhase.DOWN_OR_POINTER_DOWN -> {
                if (gestureIgnored) return null
                if (!triggered &&
                    isSupportedPointerCount(pointerCount) &&
                    isTouchscreen &&
                    isGestureConfigured(config)
                ) {
                    if (!ensureGestureEvaluated(evaluateGate)) {
                        return null
                    }
                    startTracking(eventTimeMs, averageRadius(pointers), pointerCount)
                } else if (!triggered) {
                    resetTrackingOnly()
                }
                null
            }

            TouchPhase.MOVE -> {
                if (gestureIgnored || !tracking) return null
                if (pointerCount != trackedPointerCount) {
                    resetTrackingOnly()
                    return null
                }
                if (triggered) return null
                evaluateMove(
                    eventTimeMs = eventTimeMs,
                    currentRadiusPx = averageRadius(pointers),
                    density = density,
                    config = config,
                )
            }
        }
    }

    private fun ensureGestureEvaluated(evaluateGate: (() -> GestureGateDecision)?): Boolean {
        if (gestureEvaluated) return !gestureIgnored
        gestureEvaluated = true
        if (evaluateGate == null) {
            allowPinchForGesture = true
            allowSpreadForGesture = true
            return true
        }
        val decision = evaluateGate()
        allowPinchForGesture = decision.allowPinch
        allowSpreadForGesture = decision.allowSpread
        if (decision.isCompletelyIgnored) {
            gestureIgnored = true
            resetTrackingOnly()
            return false
        }
        return true
    }

    fun averageRadius(pointers: List<PointerPoint>): Float {
        val count = pointers.size
        if (count <= 0) return 0f
        var sumX = 0f
        var sumY = 0f
        for (i in 0 until count) {
            sumX += pointers[i].x
            sumY += pointers[i].y
        }
        val centerX = sumX / count
        val centerY = sumY / count
        var distSum = 0.0
        for (i in 0 until count) {
            val dx = (pointers[i].x - centerX).toDouble()
            val dy = (pointers[i].y - centerY).toDouble()
            distSum += sqrt(dx * dx + dy * dy)
        }
        return (distSum / count).toFloat()
    }

    private fun averageRadius(event: MotionEvent): Float {
        val count = event.pointerCount
        if (count <= 0) return 0f
        var sumX = 0f
        var sumY = 0f
        for (i in 0 until count) {
            sumX += event.getX(i)
            sumY += event.getY(i)
        }
        val centerX = sumX / count
        val centerY = sumY / count
        var distSum = 0.0
        for (i in 0 until count) {
            val dx = (event.getX(i) - centerX).toDouble()
            val dy = (event.getY(i) - centerY).toDouble()
            distSum += sqrt(dx * dx + dy * dy)
        }
        return (distSum / count).toFloat()
    }

    private fun isSupportedPointerCount(pointerCount: Int): Boolean =
        pointerCount in MIN_POINTER_COUNT..MAX_POINTER_COUNT

    private fun isGestureConfigured(config: GestureConfig): Boolean =
        config.enabled && (config.pinchToEnter || config.spreadToExit)

    private fun startTracking(eventTimeMs: Long, initialRadiusPx: Float, pointerCount: Int) {
        tracking = true
        triggered = false
        startTimeMs = eventTimeMs
        startRadiusPx = initialRadiusPx
        trackedPointerCount = pointerCount
    }

    private fun evaluateMove(
        eventTimeMs: Long,
        currentRadiusPx: Float,
        density: Float,
        config: GestureConfig,
    ): GestureAction? {
        if (!config.enabled) {
            resetTrackingOnly()
            return null
        }
        if (eventTimeMs - startTimeMs > timeoutMs) {
            resetTrackingOnly()
            return null
        }
        val thresholdDp = config.thresholdDp.coerceIn(
            GestureConfig.MIN_THRESHOLD_DP,
            GestureConfig.MAX_THRESHOLD_DP,
        )
        val thresholdPx = density * thresholdDp.toFloat()
        val deltaPx = currentRadiusPx - startRadiusPx

        val candidate = when {
            deltaPx >= thresholdPx && config.spreadToExit && allowSpreadForGesture ->
                GestureAction.SPREAD_EXIT_BUBBLE

            deltaPx <= -thresholdPx && config.pinchToEnter && allowPinchForGesture ->
                GestureAction.PINCH_ENTER_BUBBLE

            else -> return null
        }

        if (!isCooldownElapsed(eventTimeMs)) {
            return null
        }

        triggered = true
        lastTriggerTimeMs = eventTimeMs
        lastTriggeredPointerCount = trackedPointerCount
        return candidate
    }

    private fun isCooldownElapsed(eventTimeMs: Long): Boolean {
        if (lastTriggerTimeMs == Long.MIN_VALUE) return true
        val elapsed = eventTimeMs - lastTriggerTimeMs
        return elapsed < 0L || elapsed >= cooldownMs
    }

    private companion object {
        const val MIN_POINTER_COUNT = 3
        const val MAX_POINTER_COUNT = 4
    }
}

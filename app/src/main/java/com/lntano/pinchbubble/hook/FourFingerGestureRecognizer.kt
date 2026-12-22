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
    MOVE,
    UP_OR_CANCEL,
}

data class PointerPoint(
    val x: Float,
    val y: Float,
)

/**
 * 三指 / 四指收拢与张开手势识别状态机。
 * 热路径采用纯基本类型计算，120Hz 高频触摸回调零对象分配、零磁盘与 IPC IO。
 * 当 4 指依次落屏（3 -> 4）且尚未触发时，平滑重锚定至 4 指起点半径。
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

    var lastTriggeredPointerCount: Int = 0
        private set

    fun reset() {
        tracking = false
        triggered = false
        startTimeMs = 0L
        startRadiusPx = 0f
        trackedPointerCount = 0
    }

    /**
     * Android 触摸热路径入口：非 3/4 指事件直接短路返回，零临时对象分配。
     */
    fun onMotionEvent(
        event: MotionEvent,
        density: Float,
        config: GestureConfig,
    ): GestureAction? {
        val action = event.actionMasked
        val pointerCount = event.pointerCount

        return when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (!triggered &&
                    isSupportedPointerCount(pointerCount) &&
                    event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) &&
                    isGestureConfigured(config)
                ) {
                    startTracking(event.eventTime, averageRadius(event), pointerCount)
                } else if (!triggered) {
                    reset()
                }
                null
            }

            // 任意手指抬起或取消均直接复位，避免 4 指抬手 4->3 误触发
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                reset()
                null
            }

            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return null
                if (pointerCount != trackedPointerCount) {
                    reset()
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
    ): GestureAction? {
        val pointerCount = pointers.size

        return when (phase) {
            TouchPhase.DOWN_OR_POINTER_DOWN -> {
                if (!triggered &&
                    isSupportedPointerCount(pointerCount) &&
                    isTouchscreen &&
                    isGestureConfigured(config)
                ) {
                    startTracking(eventTimeMs, averageRadius(pointers), pointerCount)
                } else if (!triggered) {
                    reset()
                }
                null
            }

            TouchPhase.UP_OR_CANCEL -> {
                reset()
                null
            }

            TouchPhase.MOVE -> {
                if (!tracking) return null
                if (pointerCount != trackedPointerCount) {
                    reset()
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
            reset()
            return null
        }
        if (eventTimeMs - startTimeMs > timeoutMs) {
            reset()
            return null
        }
        val thresholdDp = config.thresholdDp.coerceIn(
            GestureConfig.MIN_THRESHOLD_DP,
            GestureConfig.MAX_THRESHOLD_DP,
        )
        val thresholdPx = density * thresholdDp.toFloat()
        val deltaPx = currentRadiusPx - startRadiusPx

        val candidate = when {
            deltaPx >= thresholdPx && config.spreadToExit -> GestureAction.SPREAD_EXIT_BUBBLE
            deltaPx <= -thresholdPx && config.pinchToEnter -> GestureAction.PINCH_ENTER_BUBBLE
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

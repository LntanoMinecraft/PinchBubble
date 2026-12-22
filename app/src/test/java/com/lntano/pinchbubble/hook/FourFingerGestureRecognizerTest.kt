package com.lntano.pinchbubble.hook

import com.lntano.pinchbubble.model.GestureConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FourFingerGestureRecognizerTest {

    private fun squarePointers(radius: Float, cx: Float = 500f, cy: Float = 1000f): List<PointerPoint> = listOf(
        PointerPoint(cx - radius, cy),
        PointerPoint(cx + radius, cy),
        PointerPoint(cx, cy - radius),
        PointerPoint(cx, cy + radius),
    )

    private fun trianglePointers(radius: Float, cx: Float = 500f, cy: Float = 1000f): List<PointerPoint> {
        val sin60 = 0.8660254f
        val cos60 = 0.5f
        return listOf(
            PointerPoint(cx, cy - radius),
            PointerPoint(cx - radius * sin60, cy + radius * cos60),
            PointerPoint(cx + radius * sin60, cy + radius * cos60),
        )
    }

    @Test
    fun averageRadius_computesExactCentroidDistance() {
        val recognizer = FourFingerGestureRecognizer()
        val radius = recognizer.averageRadius(squarePointers(120f))
        assertEquals(120f, radius, 0.01f)
    }

    @Test
    fun fourFingerPinch_reachesThreshold_triggersEnterBubbleOnce() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 40)
        val density = 3.0f // 40dp = 120px

        assertNull(
            recognizer.onTouchFrame(
                phase = TouchPhase.DOWN_OR_POINTER_DOWN,
                isTouchscreen = true,
                eventTimeMs = 1_000L,
                pointers = squarePointers(300f),
                density = density,
                config = config,
            ),
        )
        // 未达阈值（仅收缩 100px < 120px）
        assertNull(
            recognizer.onTouchFrame(
                phase = TouchPhase.MOVE,
                isTouchscreen = true,
                eventTimeMs = 1_100L,
                pointers = squarePointers(200f),
                density = density,
                config = config,
            ),
        )
        // 达到阈值（收缩 125px >= 120px）
        assertEquals(
            GestureAction.PINCH_ENTER_BUBBLE,
            recognizer.onTouchFrame(
                phase = TouchPhase.MOVE,
                isTouchscreen = true,
                eventTimeMs = 1_180L,
                pointers = squarePointers(175f),
                density = density,
                config = config,
            ),
        )
        // 同一次手势继续移动不再重复触发
        assertNull(
            recognizer.onTouchFrame(
                phase = TouchPhase.MOVE,
                isTouchscreen = true,
                eventTimeMs = 1_220L,
                pointers = squarePointers(120f),
                density = density,
                config = config,
            ),
        )
    }

    @Test
    fun fourFingerSpread_reachesThreshold_triggersExitBubble() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 40)
        val density = 2.5f // 40dp = 100px

        recognizer.onTouchFrame(
            phase = TouchPhase.DOWN_OR_POINTER_DOWN,
            isTouchscreen = true,
            eventTimeMs = 2_000L,
            pointers = squarePointers(150f),
            density = density,
            config = config,
        )
        val action = recognizer.onTouchFrame(
            phase = TouchPhase.MOVE,
            isTouchscreen = true,
            eventTimeMs = 2_150L,
            pointers = squarePointers(255f),
            density = density,
            config = config,
        )
        assertEquals(GestureAction.SPREAD_EXIT_BUBBLE, action)
    }

    @Test
    fun threeFingerPinch_reachesThreshold_triggersEnterBubbleOnce() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 40)
        val density = 2.5f // 40dp = 100px

        assertNull(
            recognizer.onTouchFrame(
                phase = TouchPhase.DOWN_OR_POINTER_DOWN,
                isTouchscreen = true,
                eventTimeMs = 1_000L,
                pointers = trianglePointers(300f),
                density = density,
                config = config,
            ),
        )
        assertNull(
            recognizer.onTouchFrame(
                phase = TouchPhase.MOVE,
                isTouchscreen = true,
                eventTimeMs = 1_080L,
                pointers = trianglePointers(220f),
                density = density,
                config = config,
            ),
        )
        assertEquals(
            GestureAction.PINCH_ENTER_BUBBLE,
            recognizer.onTouchFrame(
                phase = TouchPhase.MOVE,
                isTouchscreen = true,
                eventTimeMs = 1_150L,
                pointers = trianglePointers(195f),
                density = density,
                config = config,
            ),
        )
        assertEquals(3, recognizer.lastTriggeredPointerCount)
        assertNull(
            recognizer.onTouchFrame(
                phase = TouchPhase.MOVE,
                isTouchscreen = true,
                eventTimeMs = 1_200L,
                pointers = trianglePointers(120f),
                density = density,
                config = config,
            ),
        )
    }

    @Test
    fun threeFingerSpread_reachesThreshold_triggersExitBubble() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 40)
        val density = 2.0f // 40dp = 80px

        recognizer.onTouchFrame(
            phase = TouchPhase.DOWN_OR_POINTER_DOWN,
            isTouchscreen = true,
            eventTimeMs = 2_000L,
            pointers = trianglePointers(150f),
            density = density,
            config = config,
        )
        assertEquals(
            GestureAction.SPREAD_EXIT_BUBBLE,
            recognizer.onTouchFrame(
                phase = TouchPhase.MOVE,
                isTouchscreen = true,
                eventTimeMs = 2_120L,
                pointers = trianglePointers(235f),
                density = density,
                config = config,
            ),
        )
        assertEquals(3, recognizer.lastTriggeredPointerCount)
    }

    @Test
    fun threeFingerToFourFingerRebase_usesFourFingerStartRadius() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 40)
        val density = 2.0f // 40dp = 80px

        // 3 指先落屏（r=300），微动至 r=290 未触发
        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_000L, trianglePointers(300f), density, config)
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_040L, trianglePointers(290f), density, config),
        )
        // 第 4 指落屏（r=250），应重锚定至 4 指起点 250
        assertNull(
            recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_070L, squarePointers(250f), density, config),
        )
        // 相对旧 3 指起点已缩 110px，但相对新 4 指起点仅缩 60px < 80px，不应触发
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_120L, squarePointers(190f), density, config),
        )
        // 相对新 4 指起点缩 85px >= 80px，触发并记录 4 指
        assertEquals(
            GestureAction.PINCH_ENTER_BUBBLE,
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_180L, squarePointers(165f), density, config),
        )
        assertEquals(4, recognizer.lastTriggeredPointerCount)
    }

    @Test
    fun fourFingerToFiveFinger_resetsTracking() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 40)
        val density = 2.0f

        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_000L, squarePointers(300f), density, config)
        val fivePointers = squarePointers(300f) + PointerPoint(500f, 1000f)
        assertNull(
            recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_040L, fivePointers, density, config),
        )
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_100L, squarePointers(100f) + PointerPoint(500f, 1000f), density, config),
        )
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_150L, squarePointers(100f), density, config),
        )
    }

    @Test
    fun twoFingerPinch_neverTriggers() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 20)
        val density = 2.0f

        val twoStart = listOf(PointerPoint(200f, 1000f), PointerPoint(800f, 1000f))
        val twoEnd = listOf(PointerPoint(400f, 1000f), PointerPoint(600f, 1000f))
        assertNull(
            recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_000L, twoStart, density, config),
        )
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_100L, twoEnd, density, config),
        )
    }

    @Test
    fun threeFingerParallelSwipe_doesNotTrigger() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 20)
        val density = 2.0f

        recognizer.onTouchFrame(
            TouchPhase.DOWN_OR_POINTER_DOWN,
            true,
            1_000L,
            trianglePointers(200f, cx = 500f, cy = 1000f),
            density,
            config,
        )
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.MOVE,
                true,
                1_150L,
                trianglePointers(200f, cx = 500f, cy = 1500f),
                density,
                config,
            ),
        )
    }

    @Test
    fun threeFingerAlreadyTriggered_fourthFingerDownDoesNotRetrigger() {
        val recognizer = FourFingerGestureRecognizer(cooldownMs = 600L)
        val config = GestureConfig(enabled = true, thresholdDp = 30)
        val density = 2.0f // 60px

        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_000L, trianglePointers(300f), density, config)
        assertEquals(
            GestureAction.PINCH_ENTER_BUBBLE,
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_100L, trianglePointers(200f), density, config),
        )
        // 未抬手且超过冷却期后第 4 指落屏，不应重置 triggered 并二次触发
        assertNull(
            recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 2_000L, squarePointers(150f), density, config),
        )
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 2_100L, squarePointers(300f), density, config),
        )
    }

    @Test
    fun disabledDirection_suppressesCorrespondingAction() {
        val recognizer = FourFingerGestureRecognizer()
        val pinchOnly = GestureConfig(enabled = true, pinchToEnter = true, spreadToExit = false, thresholdDp = 30)
        val density = 2.0f // 30dp = 60px

        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 100L, squarePointers(200f), density, pinchOnly)
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 200L, squarePointers(280f), density, pinchOnly),
        )
        // 反向收拢仍可触发
        assertEquals(
            GestureAction.PINCH_ENTER_BUBBLE,
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 250L, squarePointers(130f), density, pinchOnly),
        )
    }

    @Test
    fun pointerCountChangeOrTimeout_resetsTracking() {
        val recognizer = FourFingerGestureRecognizer(timeoutMs = 4_000L)
        val config = GestureConfig(enabled = true, thresholdDp = 40)
        val density = 2.0f

        // 超时 4001ms 应重置
        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_000L, squarePointers(300f), density, config)
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 5_001L, squarePointers(100f), density, config),
        )

        // 指数量变为 3 应重置，之后即使再变为 4 也不会沿用旧起点
        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 6_000L, squarePointers(300f), density, config)
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 6_100L, squarePointers(250f).take(3), density, config),
        )
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 6_150L, squarePointers(100f), density, config),
        )
    }

    @Test
    fun nonTouchscreenInput_isIgnored() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 20)
        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, false, 100L, squarePointers(300f), 2.0f, config)
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, false, 200L, squarePointers(100f), 2.0f, config),
        )
    }

    @Test
    fun triggerCooldown_blocksImmediateRepeatGesture() {
        val recognizer = FourFingerGestureRecognizer(cooldownMs = 600L)
        val config = GestureConfig(enabled = true, thresholdDp = 30)
        val density = 2.0f // 60px

        // 第一次触发于 t = 1_100
        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_000L, squarePointers(300f), density, config)
        assertEquals(
            GestureAction.PINCH_ENTER_BUBBLE,
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_100L, squarePointers(200f), density, config),
        )
        recognizer.onTouchFrame(TouchPhase.UP_OR_CANCEL, true, 1_150L, squarePointers(200f), density, config)

        // 冷却期内（t = 1_500，间隔 400ms < 600ms）不触发
        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_400L, squarePointers(200f), density, config)
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_500L, squarePointers(300f), density, config),
        )
        recognizer.onTouchFrame(TouchPhase.UP_OR_CANCEL, true, 1_550L, squarePointers(300f), density, config)

        // 冷却期结束后（t = 1_800，间隔 700ms >= 600ms）正常触发
        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_750L, squarePointers(200f), density, config)
        assertEquals(
            GestureAction.SPREAD_EXIT_BUBBLE,
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_800L, squarePointers(300f), density, config),
        )
    }

    @Test
    fun defaultCooldown_blocksRepeatWithin1500msAndAllowsAfter() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 30)
        val density = 2.0f // 60px

        // 第一次触发于 t = 1_100
        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_000L, squarePointers(300f), density, config)
        assertEquals(
            GestureAction.PINCH_ENTER_BUBBLE,
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 1_100L, squarePointers(200f), density, config),
        )
        recognizer.onTouchFrame(TouchPhase.UP_OR_CANCEL, true, 1_150L, squarePointers(200f), density, config)

        // 1000ms 后（< 默认 1500ms）不应再次触发
        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 2_000L, squarePointers(200f), density, config)
        assertNull(
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 2_100L, squarePointers(300f), density, config),
        )
        recognizer.onTouchFrame(TouchPhase.UP_OR_CANCEL, true, 2_150L, squarePointers(300f), density, config)

        // 1600ms 后（>= 默认 1500ms）应正常触发
        recognizer.onTouchFrame(TouchPhase.DOWN_OR_POINTER_DOWN, true, 2_600L, squarePointers(200f), density, config)
        assertEquals(
            GestureAction.SPREAD_EXIT_BUBBLE,
            recognizer.onTouchFrame(TouchPhase.MOVE, true, 2_700L, squarePointers(300f), density, config),
        )
    }

    @Test
    fun shouldIgnorePackage_excludesSystemUiSelfLauncherAndUserDenylist() {
        val config = GestureConfig(excludedPackages = setOf("com.miHoYo.GenshinImpact"))
        val home = "com.google.android.apps.nexuslauncher"

        assertTrue(config.shouldIgnorePackage(null, home))
        assertTrue(config.shouldIgnorePackage("", home))
        assertTrue(config.shouldIgnorePackage(GestureConfig.SYSTEMUI_PACKAGE, home))
        assertTrue(config.shouldIgnorePackage(GestureConfig.MODULE_PACKAGE, home))
        assertTrue(config.shouldIgnorePackage(home, home))
        assertTrue(config.shouldIgnorePackage("com.miHoYo.GenshinImpact", home))
        assertFalse(config.shouldIgnorePackage("com.google.android.calculator", home))
    }

    @Test
    fun excludedPackagesCodec_roundTripsSortedAndTrimmed() {
        val encoded = GestureConfig.encodeExcludedPackages(setOf("  com.b ", "com.a", "", "com.b"))
        assertEquals("com.a\ncom.b", encoded)
        assertEquals(setOf("com.a", "com.b"), GestureConfig.parseExcludedPackages(encoded))
    }
}

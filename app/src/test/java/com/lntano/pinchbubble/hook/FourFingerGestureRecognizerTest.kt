package com.lntano.pinchbubble.hook

import com.lntano.pinchbubble.model.FilterMode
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
        val config = GestureConfig(blacklistPackages = setOf("com.miHoYo.GenshinImpact"))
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
    fun filterMode_blacklistAndWhitelist_enforcesRulesAndBuiltinExclusions() {
        val home = "com.google.android.apps.nexuslauncher"
        val blacklist = setOf("com.miHoYo.GenshinImpact")
        val whitelist = setOf(
            "com.example.reader",
            home,
            GestureConfig.SYSTEMUI_PACKAGE,
            GestureConfig.MODULE_PACKAGE,
        )

        val blacklistConfig = GestureConfig(
            filterMode = FilterMode.BLACKLIST,
            blacklistPackages = blacklist,
            whitelistPackages = whitelist,
        ).sanitized()
        assertFalse(blacklistConfig.shouldIgnorePackage("com.example.other", home))
        assertTrue(blacklistConfig.shouldIgnorePackage("com.miHoYo.GenshinImpact", home))
        assertTrue(blacklistConfig.shouldIgnorePackage(home, home))
        assertTrue(blacklistConfig.shouldIgnorePackage(GestureConfig.SYSTEMUI_PACKAGE, home))
        assertTrue(blacklistConfig.shouldIgnorePackage(GestureConfig.MODULE_PACKAGE, home))
        assertEquals(blacklist, blacklistConfig.activeFilterPackages)

        // 切换到白名单后，原黑名单集合独立保留且内置排除不可绕过
        val whitelistConfig = blacklistConfig.copy(filterMode = FilterMode.WHITELIST).sanitized()
        assertEquals(blacklist, whitelistConfig.blacklistPackages)
        assertEquals(whitelist, whitelistConfig.activeFilterPackages)
        assertFalse(whitelistConfig.shouldIgnorePackage("com.example.reader", home))
        assertTrue(whitelistConfig.shouldIgnorePackage("com.example.other", home))
        assertTrue(whitelistConfig.shouldIgnorePackage(home, home))
        assertTrue(whitelistConfig.shouldIgnorePackage(GestureConfig.SYSTEMUI_PACKAGE, home))
        assertTrue(whitelistConfig.shouldIgnorePackage(GestureConfig.MODULE_PACKAGE, home))
    }

    @Test
    fun legacyMigration_usesContainsBlacklistKeyNotIsEmpty() {
        // 场景 1：尚未迁移（!hasBlacklistKey），自动从旧 excluded_packages 迁移
        val migrated = GestureConfig.fromRaw(
            enabled = true,
            pinchToEnter = true,
            spreadToExit = true,
            thresholdDp = 40,
            ignoreOnKeyguard = true,
            filterModeRaw = null,
            hasBlacklistKey = false,
            blacklistRaw = null,
            whitelistRaw = null,
            legacyExcludedRaw = "com.game.a\ncom.game.b",
        )
        assertEquals(FilterMode.BLACKLIST, migrated.filterMode)
        assertEquals(setOf("com.game.a", "com.game.b"), migrated.blacklistPackages)
        assertTrue(migrated.whitelistPackages.isEmpty())

        // 场景 2：已迁移（hasBlacklistKey = true），即使黑名单被手动清空也绝不复活旧键
        val cleared = GestureConfig.fromRaw(
            enabled = true,
            pinchToEnter = true,
            spreadToExit = true,
            thresholdDp = 40,
            ignoreOnKeyguard = true,
            filterModeRaw = "BLACKLIST",
            hasBlacklistKey = true,
            blacklistRaw = emptySet(),
            whitelistRaw = setOf("com.example.reader"),
            legacyExcludedRaw = "com.game.a",
        )
        assertTrue(cleared.blacklistPackages.isEmpty())
        assertEquals(setOf("com.example.reader"), cleared.whitelistPackages)

        // 场景 3：全新安装，回退 BLACKLIST + 空集合
        val fresh = GestureConfig.fromRaw(
            enabled = true,
            pinchToEnter = true,
            spreadToExit = true,
            thresholdDp = 40,
            ignoreOnKeyguard = true,
            filterModeRaw = "UNKNOWN_VALUE",
            hasBlacklistKey = false,
            blacklistRaw = null,
            whitelistRaw = null,
            legacyExcludedRaw = null,
        )
        assertEquals(FilterMode.BLACKLIST, fresh.filterMode)
        assertTrue(fresh.blacklistPackages.isEmpty())
        assertTrue(fresh.whitelistPackages.isEmpty())
    }

    @Test
    fun gestureGateDecision_unknownForegroundAndTriStateExpanded() {
        val home = "com.google.android.apps.nexuslauncher"
        val blacklistCfg = GestureConfig(
            filterMode = FilterMode.BLACKLIST,
            blacklistPackages = setOf("com.game.genshin"),
        )
        val whitelistCfg = GestureConfig(
            filterMode = FilterMode.WHITELIST,
            whitelistPackages = setOf("com.example.reader"),
        )

        // 未知前台包名：黑名单放行捏合，白名单忽略捏合
        val unknownBlacklist = GestureGateEvaluator.evaluate(
            config = blacklistCfg,
            isStackExpanded = false,
            foreground = ForegroundLookupResult.Unavailable,
            homePackage = home,
        )
        assertEquals(GestureGateDecision(allowPinch = true, allowSpread = false), unknownBlacklist)

        val unknownWhitelist = GestureGateEvaluator.evaluate(
            config = whitelistCfg,
            isStackExpanded = false,
            foreground = ForegroundLookupResult.Unavailable,
            homePackage = home,
        )
        assertEquals(GestureGateDecision(allowPinch = false, allowSpread = false), unknownWhitelist)
        assertTrue(unknownWhitelist.isCompletelyIgnored)

        // 系统桌面 / 最近任务：无论黑白名单均禁止捏合
        val systemBlacklist = GestureGateEvaluator.evaluate(
            config = blacklistCfg,
            isStackExpanded = false,
            foreground = ForegroundLookupResult.SystemSurface("home launcher", home),
            homePackage = home,
        )
        assertEquals(GestureGateDecision(allowPinch = false, allowSpread = false), systemBlacklist)

        val systemWhitelist = GestureGateEvaluator.evaluate(
            config = whitelistCfg,
            isStackExpanded = false,
            foreground = ForegroundLookupResult.SystemSurface("recents", home),
            homePackage = home,
        )
        assertEquals(GestureGateDecision(allowPinch = false, allowSpread = false), systemWhitelist)

        // 已展开气泡且前台为黑名单游戏：拦截捏合但放行退出
        val expandedGame = GestureGateEvaluator.evaluate(
            config = blacklistCfg,
            isStackExpanded = true,
            foreground = ForegroundLookupResult.Package("com.game.genshin"),
            homePackage = home,
        )
        assertEquals(GestureGateDecision(allowPinch = false, allowSpread = true), expandedGame)

        // 三态展开为 null（三个字段反射失败）：不锁死退出手势，回退原有退出逻辑
        val unknownExpandedGame = GestureGateEvaluator.evaluate(
            config = blacklistCfg,
            isStackExpanded = null,
            foreground = ForegroundLookupResult.Package("com.game.genshin"),
            homePackage = home,
        )
        assertEquals(GestureGateDecision(allowPinch = false, allowSpread = true), unknownExpandedGame)
    }

    @Test
    fun threeFingerDown_evaluatesOnceAndIgnoresEntireGestureUntilFinalUpOrCancel() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 30)
        val density = 2.0f // 60px
        var evaluations = 0
        val denyAll: () -> GestureGateDecision = {
            evaluations++
            GestureGateDecision(allowPinch = false, allowSpread = false)
        }

        // 3 指落下触发一次判定，命中忽略
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_000L, trianglePointers(300f), density, config, denyAll,
            ),
        )
        assertEquals(1, evaluations)

        // 移动、4 指落下、单指抬起（4->3、3->2）、再次 3 指落下均不得重复判定或触发
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.MOVE, true, 1_050L, trianglePointers(150f), density, config, denyAll,
            ),
        )
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_080L, squarePointers(300f), density, config, denyAll,
            ),
        )
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.POINTER_UP, true, 1_110L, trianglePointers(250f), density, config, denyAll,
            ),
        )
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.POINTER_UP, true, 1_140L, trianglePointers(250f).take(2), density, config, denyAll,
            ),
        )
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_170L, trianglePointers(250f), density, config, denyAll,
            ),
        )
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.MOVE, true, 1_220L, trianglePointers(100f), density, config, denyAll,
            ),
        )
        assertEquals(1, evaluations)

        // 最终全部手指抬起（ACTION_UP/CANCEL）后复位，下一段触摸可重新判定
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.UP_OR_CANCEL, true, 1_300L, emptyList(), density, config, denyAll,
            ),
        )
        val allowAll: () -> GestureGateDecision = {
            evaluations++
            GestureGateDecision(allowPinch = true, allowSpread = true)
        }
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_400L, trianglePointers(300f), density, config, allowAll,
            ),
        )
        assertEquals(2, evaluations)
        assertEquals(
            GestureAction.PINCH_ENTER_BUBBLE,
            recognizer.onTouchFrame(
                TouchPhase.MOVE, true, 1_480L, trianglePointers(200f), density, config, allowAll,
            ),
        )
    }

    @Test
    fun threeFingerDown_expandedBubbleOverBlacklistedGame_allowsSpreadAndBlocksPinch() {
        val recognizer = FourFingerGestureRecognizer()
        val config = GestureConfig(enabled = true, thresholdDp = 30)
        val density = 2.0f // 60px
        var evaluations = 0
        val spreadOnly: () -> GestureGateDecision = {
            evaluations++
            GestureGateDecision(allowPinch = false, allowSpread = true)
        }

        // 3 指落下判定一次，仅放行张开退出；紧接 4 指重锚定复用判定结果不重查
        recognizer.onTouchFrame(
            TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_000L, trianglePointers(300f), density, config, spreadOnly,
        )
        recognizer.onTouchFrame(
            TouchPhase.DOWN_OR_POINTER_DOWN, true, 1_040L, squarePointers(300f), density, config, spreadOnly,
        )
        assertEquals(1, evaluations)

        // 收拢被阻止
        assertNull(
            recognizer.onTouchFrame(
                TouchPhase.MOVE, true, 1_100L, squarePointers(150f), density, config, spreadOnly,
            ),
        )
        // 同一次手势反向张开超过起点阈值后仍允许退出气泡
        assertEquals(
            GestureAction.SPREAD_EXIT_BUBBLE,
            recognizer.onTouchFrame(
                TouchPhase.MOVE, true, 1_180L, squarePointers(380f), density, config, spreadOnly,
            ),
        )
        assertEquals(1, evaluations)
    }

    @Test
    fun excludedPackagesCodec_roundTripsSortedAndTrimmed() {
        val encoded = GestureConfig.encodeExcludedPackages(setOf("  com.b ", "com.a", "", "com.b"))
        assertEquals("com.a\ncom.b", encoded)
        assertEquals(setOf("com.a", "com.b"), GestureConfig.parseExcludedPackages(encoded))
    }
}

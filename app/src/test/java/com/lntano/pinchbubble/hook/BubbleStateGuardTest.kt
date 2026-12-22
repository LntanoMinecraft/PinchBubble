package com.lntano.pinchbubble.hook

import android.app.ActivityManager
import android.app.TaskInfo
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationTargetException

class BubbleStateGuardTest {

    // ===== BubbleEnterGate 测试 =====

    @Test
    fun pinch_rejectedWhenPendingTransitionsNonZero() {
        val gate = BubbleEnterGate()
        val busyState = BubbleRuntimeState(pendingTransitionCount = 1)
        val verdict = gate.evaluatePinch(
            state = busyState,
            packageName = "com.example.piliplus",
            taskId = 174,
            appKey = "key_app_bubble:0:com.example.piliplus",
            taskKey = "key_app_bubble:174",
            nowMs = 1_000L,
        )
        assertTrue(verdict is GateVerdict.Reject)
        assertEquals("busy", (verdict as GateVerdict.Reject).code)

        val idleVerdict = gate.evaluatePinch(
            state = BubbleRuntimeState(pendingTransitionCount = 0),
            packageName = "com.example.piliplus",
            taskId = 174,
            appKey = "key_app_bubble:0:com.example.piliplus",
            taskKey = "key_app_bubble:174",
            nowMs = 1_000L,
        )
        assertEquals(GateVerdict.Allow, idleVerdict)
    }

    @Test
    fun pinch_rejectedWhenExpansionAnimatingOrPreparing() {
        val gate = BubbleEnterGate()

        val animating = gate.evaluatePinch(
            state = BubbleRuntimeState(isExpansionAnimating = true),
            packageName = "com.example.app",
            taskId = 10,
            appKey = null,
            taskKey = null,
            nowMs = 1_000L,
        )
        assertEquals("busy", (animating as GateVerdict.Reject).code)

        val preparing = gate.evaluatePinch(
            state = BubbleRuntimeState(hasPreparingTransition = true),
            packageName = "com.example.app",
            taskId = 10,
            appKey = null,
            taskKey = null,
            nowMs = 1_000L,
        )
        assertEquals("busy", (preparing as GateVerdict.Reject).code)
    }

    @Test
    fun pinch_rejectedWhenStackAlreadyExpanded() {
        val gate = BubbleEnterGate()
        val verdict = gate.evaluatePinch(
            state = BubbleRuntimeState(isStackExpanded = true),
            packageName = "com.example.app",
            taskId = 10,
            appKey = null,
            taskKey = null,
            nowMs = 1_000L,
        )
        assertTrue(verdict is GateVerdict.Reject)
        assertEquals("expanded", (verdict as GateVerdict.Reject).code)
    }

    @Test
    fun pinch_rejectedWhenExistsInActiveStackOrPendingByKeyTaskOrPkg() {
        val gate = BubbleEnterGate()
        val pkg = "com.example.piliplus"
        val appKey = "key_app_bubble:0:$pkg"
        val taskKey = "key_app_bubble:174"

        val byAppKey = gate.evaluatePinch(
            state = BubbleRuntimeState(activeStackKeys = setOf(appKey)),
            packageName = pkg,
            taskId = 174,
            appKey = appKey,
            taskKey = taskKey,
            nowMs = 1_000L,
        )
        assertEquals("exists", (byAppKey as GateVerdict.Reject).code)

        val byTaskKey = gate.evaluatePinch(
            state = BubbleRuntimeState(activeStackKeys = setOf(taskKey)),
            packageName = pkg,
            taskId = 174,
            appKey = appKey,
            taskKey = taskKey,
            nowMs = 1_000L,
        )
        assertEquals("exists", (byTaskKey as GateVerdict.Reject).code)

        val byTaskId = gate.evaluatePinch(
            state = BubbleRuntimeState(activeStackTaskIds = setOf(174)),
            packageName = pkg,
            taskId = 174,
            appKey = appKey,
            taskKey = taskKey,
            nowMs = 1_000L,
        )
        assertEquals("exists", (byTaskId as GateVerdict.Reject).code)

        val byActivePkg = gate.evaluatePinch(
            state = BubbleRuntimeState(activeStackPackages = setOf(pkg)),
            packageName = pkg,
            taskId = 999,
            appKey = null,
            taskKey = null,
            nowMs = 1_000L,
        )
        assertEquals("exists", (byActivePkg as GateVerdict.Reject).code)

        val byPendingKey = gate.evaluatePinch(
            state = BubbleRuntimeState(pendingBubbleKeys = setOf(appKey)),
            packageName = pkg,
            taskId = 174,
            appKey = appKey,
            taskKey = taskKey,
            nowMs = 1_000L,
        )
        assertEquals("exists", (byPendingKey as GateVerdict.Reject).code)

        val byPendingPkg = gate.evaluatePinch(
            state = BubbleRuntimeState(pendingBubblePackages = setOf(pkg)),
            packageName = pkg,
            taskId = 174,
            appKey = null,
            taskKey = null,
            nowMs = 1_000L,
        )
        assertEquals("exists", (byPendingPkg as GateVerdict.Reject).code)
    }

    @Test
    fun pinch_inFlightGuardBlocksRepeatWithinTtlAndClearsOnExpiryOrActive() {
        val gate = BubbleEnterGate(inFlightTtlMs = 3_000L)
        val pkg = "com.example.piliplus"

        gate.markInFlight(pkg, taskId = 174, nowMs = 1_000L)

        // 同包名在 TTL 内拦截
        val repeatByPkg = gate.evaluatePinch(
            state = BubbleRuntimeState(),
            packageName = pkg,
            taskId = 999,
            appKey = null,
            taskKey = null,
            nowMs = 2_000L,
        )
        assertEquals("in_flight", (repeatByPkg as GateVerdict.Reject).code)

        // 同 taskId 在 TTL 内拦截
        val repeatByTask = gate.evaluatePinch(
            state = BubbleRuntimeState(),
            packageName = "com.other.alias",
            taskId = 174,
            appKey = null,
            taskKey = null,
            nowMs = 2_500L,
        )
        assertEquals("in_flight", (repeatByTask as GateVerdict.Reject).code)

        // 达到 3000ms TTL 后自动过期放行
        val afterExpiry = gate.evaluatePinch(
            state = BubbleRuntimeState(),
            packageName = pkg,
            taskId = 174,
            appKey = null,
            taskKey = null,
            nowMs = 4_000L,
        )
        assertEquals(GateVerdict.Allow, afterExpiry)

        // 进入活跃栈后 prune 清理 inFlight，随后退出栈即可立即重新进入
        gate.markInFlight(pkg, taskId = 174, nowMs = 5_000L)
        gate.pruneInFlight(
            state = BubbleRuntimeState(activeStackPackages = setOf(pkg)),
            nowMs = 5_200L,
        )
        val afterLeaveStack = gate.evaluatePinch(
            state = BubbleRuntimeState(),
            packageName = pkg,
            taskId = 174,
            appKey = null,
            taskKey = null,
            nowMs = 5_400L,
        )
        assertEquals(GateVerdict.Allow, afterLeaveStack)

        // clearInFlight 用于同步抛异常时立即回滚
        gate.markInFlight(pkg, taskId = 174, nowMs = 6_000L)
        gate.clearInFlight(pkg, taskId = 174)
        val afterClear = gate.evaluatePinch(
            state = BubbleRuntimeState(),
            packageName = pkg,
            taskId = 174,
            appKey = null,
            taskKey = null,
            nowMs = 6_100L,
        )
        assertEquals(GateVerdict.Allow, afterClear)
    }

    @Test
    fun spread_rejectedWhenBusyOrNotExpanded_allowedWhenExpandedAndIdle() {
        val gate = BubbleEnterGate()

        assertEquals(
            "busy",
            (gate.evaluateSpread(BubbleRuntimeState(isStackExpanded = true, pendingTransitionCount = 2)) as GateVerdict.Reject).code,
        )
        assertEquals(
            "busy",
            (gate.evaluateSpread(BubbleRuntimeState(isStackExpanded = true, isExpansionAnimating = true)) as GateVerdict.Reject).code,
        )
        assertEquals(
            "busy",
            (gate.evaluateSpread(BubbleRuntimeState(isStackExpanded = true, hasPreparingTransition = true)) as GateVerdict.Reject).code,
        )
        assertEquals(
            "not_expanded",
            (gate.evaluateSpread(BubbleRuntimeState(isStackExpanded = false)) as GateVerdict.Reject).code,
        )
        assertEquals(
            GateVerdict.Allow,
            gate.evaluateSpread(BubbleRuntimeState(isStackExpanded = true)),
        )
    }

    // ===== ForegroundTaskSelector 测试 =====

    @Test
    fun select_skipsBubbleMultiWindowTasksAndPicksVisibleFullscreenApp() {
        val bubbleTask = ForegroundTaskCandidate(
            index = 0,
            taskId = 174,
            packageName = "com.example.piliplus",
            windowingMode = 6, // WINDOWING_MODE_MULTI_WINDOW
            activityType = 1,
            isVisible = true,
            isAppBubble = true,
            displayId = 0,
        )
        val settingsTask = ForegroundTaskCandidate(
            index = 1,
            taskId = 180,
            packageName = "com.android.settings",
            windowingMode = 1, // WINDOWING_MODE_FULLSCREEN
            activityType = 1,
            isVisible = true,
            isAppBubble = false,
            displayId = 0,
        )
        val decision = ForegroundTaskSelector.select(
            candidates = listOf(bubbleTask, settingsTask),
            activeBubblePackages = setOf("com.example.piliplus"),
        )
        assertTrue(decision is ForegroundTaskDecision.Selected)
        val selected = (decision as ForegroundTaskDecision.Selected).candidate
        assertEquals(1, selected.index)
        assertEquals("com.android.settings", selected.packageName)
    }

    @Test
    fun select_stopsAtVisibleHomeLauncherAndNeverFallsThroughToBackgroundTask() {
        val bubbleTask = ForegroundTaskCandidate(
            index = 0,
            taskId = 174,
            packageName = "com.example.piliplus",
            windowingMode = 6,
            activityType = 1,
            isVisible = true,
            isAppBubble = true,
            displayId = 0,
        )
        val homeTask = ForegroundTaskCandidate(
            index = 1,
            taskId = 1,
            packageName = "com.google.android.apps.nexuslauncher",
            windowingMode = 1,
            activityType = 2, // ACTIVITY_TYPE_HOME
            isVisible = true,
            isAppBubble = false,
            displayId = 0,
        )
        val backgroundApp = ForegroundTaskCandidate(
            index = 2,
            taskId = 199,
            packageName = "com.example.app",
            windowingMode = 1,
            activityType = 1,
            isVisible = true,
            isAppBubble = false,
            displayId = 0,
        )
        val homeDecision = ForegroundTaskSelector.select(
            candidates = listOf(bubbleTask, homeTask, backgroundApp),
            activeBubblePackages = emptySet(),
        )
        assertTrue(homeDecision is ForegroundTaskDecision.Ignored)

        val recentsTask = homeTask.copy(activityType = 3) // ACTIVITY_TYPE_RECENTS
        val recentsDecision = ForegroundTaskSelector.select(
            candidates = listOf(bubbleTask, recentsTask, backgroundApp),
            activeBubblePackages = emptySet(),
        )
        assertTrue(recentsDecision is ForegroundTaskDecision.Ignored)
    }

    @Test
    fun select_stopsWhenTopFullscreenAppAlreadyActiveBubble() {
        val activeBubbleFullscreen = ForegroundTaskCandidate(
            index = 0,
            taskId = 174,
            packageName = "com.example.piliplus",
            windowingMode = 1,
            activityType = 1,
            isVisible = true,
            isAppBubble = false,
            displayId = 0,
        )
        val behindApp = ForegroundTaskCandidate(
            index = 1,
            taskId = 180,
            packageName = "com.android.settings",
            windowingMode = 1,
            activityType = 1,
            isVisible = true,
            isAppBubble = false,
            displayId = 0,
        )
        val decision = ForegroundTaskSelector.select(
            candidates = listOf(activeBubbleFullscreen, behindApp),
            activeBubblePackages = setOf("com.example.piliplus"),
        )
        assertTrue(decision is ForegroundTaskDecision.Ignored)
        val ignored = decision as ForegroundTaskDecision.Ignored
        assertEquals("already active bubble", ignored.reason)
        assertEquals("com.example.piliplus", ignored.packageName)
    }

    @Test
    fun select_skipsInvisibleSecondaryDisplayAndSplitScreenTasks() {
        val invisible = ForegroundTaskCandidate(
            index = 0,
            taskId = 10,
            packageName = "com.a",
            windowingMode = 1,
            activityType = 1,
            isVisible = false,
            isAppBubble = false,
            displayId = 0,
        )
        val secondaryDisplay = ForegroundTaskCandidate(
            index = 1,
            taskId = 11,
            packageName = "com.b",
            windowingMode = 1,
            activityType = 1,
            isVisible = true,
            isAppBubble = false,
            displayId = 2,
        )
        val splitScreen = ForegroundTaskCandidate(
            index = 2,
            taskId = 12,
            packageName = "com.c",
            windowingMode = 6,
            activityType = 1,
            isVisible = true,
            isAppBubble = false,
            displayId = 0,
        )
        val decision = ForegroundTaskSelector.select(
            candidates = listOf(invisible, secondaryDisplay, splitScreen),
            activeBubblePackages = emptySet(),
        )
        assertTrue(decision is ForegroundTaskDecision.Ignored)
    }

    @Test
    fun select_toleratesUnknownWindowingModeReflectionFallback() {
        val fallbackApp = ForegroundTaskCandidate(
            index = 0,
            taskId = 42,
            packageName = "com.example.reader",
            windowingMode = null,
            activityType = null,
            isVisible = true,
            isAppBubble = false,
            displayId = 0,
        )
        val decision = ForegroundTaskSelector.select(
            candidates = listOf(fallbackApp),
            activeBubblePackages = emptySet(),
        )
        assertTrue(decision is ForegroundTaskDecision.Selected)
        assertEquals("com.example.reader", (decision as ForegroundTaskDecision.Selected).candidate.packageName)
    }

    // ===== BubbleQueueHealthTracker 测试 =====

    @Test
    fun observe_sameHeadHeldFor10Seconds_marksStuckAndResetsWhenIdle() {
        val tracker = BubbleQueueHealthTracker(stuckThresholdMs = 10_000L)
        val head1 = Any()

        val s0 = tracker.observe(pendingCount = 2, headObject = head1, nowMs = 1_000L)
        assertFalse(s0.isStuck)
        assertEquals(0L, s0.busyDurationMs)
        assertEquals(2, s0.pendingCount)

        val s1 = tracker.observe(pendingCount = 2, headObject = head1, nowMs = 10_999L)
        assertFalse(s1.isStuck)
        assertEquals(9_999L, s1.busyDurationMs)

        val s2 = tracker.observe(pendingCount = 2, headObject = head1, nowMs = 11_000L)
        assertTrue(s2.isStuck)
        assertEquals(10_000L, s2.busyDurationMs)
        assertEquals(2, s2.pendingCount)

        val s3 = tracker.observe(pendingCount = 0, headObject = null, nowMs = 12_000L)
        assertFalse(s3.isStuck)
        assertEquals(0L, s3.busyDurationMs)
        assertEquals(0, s3.pendingCount)
    }

    @Test
    fun observe_differentHeadReplacesTimer_noFalsePositive() {
        val tracker = BubbleQueueHealthTracker(stuckThresholdMs = 10_000L)
        val head1 = Any()
        val head2 = Any()

        tracker.observe(pendingCount = 1, headObject = head1, nowMs = 1_000L)
        val swapped = tracker.observe(pendingCount = 1, headObject = head2, nowMs = 15_000L)
        assertFalse(swapped.isStuck)
        assertEquals(0L, swapped.busyDurationMs)
    }

    @Test
    fun observe_nullHeadBooleanFallback_tracksContinuousBusyDuration() {
        val tracker = BubbleQueueHealthTracker(stuckThresholdMs = 10_000L)

        val start = tracker.observe(pendingCount = 1, headObject = null, nowMs = 1_000L)
        assertFalse(start.isStuck)
        assertEquals(0L, start.busyDurationMs)

        val later = tracker.observe(pendingCount = 1, headObject = null, nowMs = 11_500L)
        assertTrue(later.isStuck)
        assertEquals(10_500L, later.busyDurationMs)
    }

    // ===== BubbleMethodSelector 测试 =====

    class FakeDragData
    class FakeBubbleBarLocation

    @Suppress("unused", "UNUSED_PARAMETER")
    class FakeControllerSingleAndDrag {
        fun expandStackAndSelectBubble(taskInfo: ActivityManager.RunningTaskInfo) = Unit
        fun expandStackAndSelectBubble(taskInfo: ActivityManager.RunningTaskInfo, dragData: FakeDragData?) = Unit
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    class FakeControllerLocation {
        fun expandStackAndSelectBubble(taskInfo: ActivityManager.RunningTaskInfo, location: FakeBubbleBarLocation?) = Unit
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    class FakeControllerDragOnly {
        fun expandStackAndSelectBubble(taskInfo: ActivityManager.RunningTaskInfo, dragData: FakeDragData?) = Unit
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    class FakeControllerTaskInfoLocation {
        fun expandStackAndSelectBubble(taskInfo: TaskInfo, location: FakeBubbleBarLocation?) = Unit
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    class FakeControllerUnsupported {
        fun expandStackAndSelectBubble(taskInfo: ActivityManager.RunningTaskInfo, flags: Int) = Unit
        fun expandStackAndSelectBubble(intent: Intent, user: Any?) = Unit
        fun expandStackAndSelectBubble(bubble: Any) = Unit
    }

    @Test
    fun selectConvertTaskMethod_prefersSingleArgAndMatchesSupportedOverloads() {
        val singleSelected = BubbleMethodSelector.selectConvertTaskMethod(
            FakeControllerSingleAndDrag::class.java.declaredMethods.toList(),
        )
        assertNotNull(singleSelected)
        assertEquals(1, singleSelected!!.parameterCount)
        assertEquals(
            "expandStackAndSelectBubble(RunningTaskInfo)",
            BubbleMethodSelector.formatMethodSignature(singleSelected),
        )

        val locationSelected = BubbleMethodSelector.selectConvertTaskMethod(
            FakeControllerLocation::class.java.declaredMethods.toList(),
        )
        assertNotNull(locationSelected)
        assertEquals(
            "expandStackAndSelectBubble(RunningTaskInfo, FakeBubbleBarLocation)",
            BubbleMethodSelector.formatMethodSignature(locationSelected!!),
        )

        val dragSelected = BubbleMethodSelector.selectConvertTaskMethod(
            FakeControllerDragOnly::class.java.declaredMethods.toList(),
        )
        assertNotNull(dragSelected)
        assertEquals(
            "expandStackAndSelectBubble(RunningTaskInfo, FakeDragData)",
            BubbleMethodSelector.formatMethodSignature(dragSelected!!),
        )

        val taskInfoSelected = BubbleMethodSelector.selectConvertTaskMethod(
            FakeControllerTaskInfoLocation::class.java.declaredMethods.toList(),
        )
        assertNotNull(taskInfoSelected)
        assertEquals(
            "expandStackAndSelectBubble(TaskInfo, FakeBubbleBarLocation)",
            BubbleMethodSelector.formatMethodSignature(taskInfoSelected!!),
        )

        val unsupportedSelected = BubbleMethodSelector.selectConvertTaskMethod(
            FakeControllerUnsupported::class.java.declaredMethods.toList(),
        )
        assertNull(unsupportedSelected)
    }

    enum class FakeEntryPoint {
        TASKBAR_ICON_MENU,
        LAUNCHER_ICON_MENU,
        KEYBOARD_SHORTCUT,
    }

    enum class FakeUnknownEnum {
        ALPHA,
        BETA,
    }

    enum class FakeBubbleBarLocationEnum {
        LEFT,
        RIGHT,
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    class FakeControllerWithEnums {
        fun expandStackAndSelectBubble(
            taskInfo: ActivityManager.RunningTaskInfo,
            entryPoint: FakeEntryPoint?,
            dragData: FakeDragData?,
        ) = Unit

        fun expandStackAndSelectBubble(
            taskInfo: ActivityManager.RunningTaskInfo,
            location: FakeBubbleBarLocationEnum?,
            unknown: FakeUnknownEnum?,
        ) = Unit
    }

    @Test
    fun buildInvocationArgs_fillsNonLocationEnumAndKeepsLocationAndDragNull() {
        val methods = FakeControllerWithEnums::class.java.declaredMethods.toList()
        val entryPointMethod = methods.first { m ->
            m.parameterTypes.getOrNull(1) == FakeEntryPoint::class.java
        }
        val locationAndUnknownMethod = methods.first { m ->
            m.parameterTypes.getOrNull(1) == FakeBubbleBarLocationEnum::class.java
        }

        val fakeFirstArg = Any()
        val entryArgs = BubbleMethodSelector.buildInvocationArgs(entryPointMethod, fakeFirstArg)
        assertEquals(3, entryArgs.size)
        assertTrue(entryArgs[0] === fakeFirstArg)
        assertEquals(FakeEntryPoint.KEYBOARD_SHORTCUT, entryArgs[1])
        assertNull(entryArgs[2])

        val locArgs = BubbleMethodSelector.buildInvocationArgs(locationAndUnknownMethod, fakeFirstArg)
        assertEquals(3, locArgs.size)
        assertTrue(locArgs[0] === fakeFirstArg)
        assertNull(locArgs[1])
        assertEquals(FakeUnknownEnum.ALPHA, locArgs[2])
    }

    @Test
    fun formatThrowable_unwrapsInvocationTargetException() {
        val rootCause = NullPointerException("Attempt to invoke Enum.ordinal()")
        val wrapped = InvocationTargetException(rootCause)
        val formatted = BubbleMethodSelector.formatThrowable(wrapped)
        assertTrue(formatted.contains("NullPointerException"))
        assertTrue(formatted.contains("Attempt to invoke Enum.ordinal()"))
        assertFalse(formatted == "null")

        val noMessage = NullPointerException()
        val formattedNoMsg = BubbleMethodSelector.formatThrowable(noMessage)
        assertEquals("NullPointerException", formattedNoMsg)
    }
}

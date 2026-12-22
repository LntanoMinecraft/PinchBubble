package com.lntano.pinchbubble.hook

import android.content.Context
import android.content.Intent
import android.os.Process
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.Executor

/**
 * 封装 WM Shell BubbleController 捕获与反射操作（仅依赖标准库与 libxposed API，零 UI 引用）。
 * 所有 Bubble 状态读写统一派发至 WM Shell 的 mMainExecutor（wmshell.main），避免跨线程竞态。
 */
internal class BubbleControllerBridge(
    private val classLoader: ClassLoader,
    private val hooker: XposedInterface,
    private val logger: (level: Int, message: String, error: Throwable?) -> Unit,
) {
    @Volatile
    private var controllerRef: Any? = null

    val isControllerReady: Boolean
        get() = controllerRef != null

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
            logger(android.util.Log.WARN, "Bubble factory hook unavailable: ${t.message}", null)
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
            logger(android.util.Log.ERROR, "BubbleController capture hook failed: ${t.message}", t)
        }

        return hooksInstalled
    }

    /**
     * 将指定前台应用转入 Android 16/17 WM Shell 应用气泡模式。
     */
    fun enterBubbleMode(context: Context, packageName: String, pointerCount: Int = 4) {
        val controller = controllerRef
        if (controller == null) {
            logger(android.util.Log.WARN, "${pointerCount}-finger pinch ignored: BubbleController not ready", null)
            return
        }

        val launchIntent = try {
            context.packageManager.getLaunchIntentForPackage(packageName)
        } catch (t: Throwable) {
            logger(android.util.Log.WARN, "Resolve launch intent failed for $packageName: ${t.message}", null)
            null
        }
        if (launchIntent == null) {
            logger(android.util.Log.INFO, "${pointerCount}-finger pinch ignored: no launcher activity ($packageName)", null)
            return
        }
        launchIntent.setPackage(packageName)
        launchIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
        )

        runOnBubbleMain(controller) {
            try {
                val bubbleData = getFieldValue(controller, "mBubbleData")
                    ?: throw IllegalStateException("mBubbleData is null")

                // 在 wmshell.main 线程内安全检查是否已是活跃气泡，避免跨线程读 mBubbles 竞态
                val activeBubbles = getFieldValue(bubbleData, "mBubbles") as? List<*>
                if (activeBubbles?.any { isAppBubbleForPackage(it, packageName) } == true) {
                    logger(android.util.Log.INFO, "${pointerCount}-finger pinch skipped: already active bubble ($packageName)", null)
                    return@runOnBubbleMain
                }

                val bubble = invokeGetOrCreateBubble(bubbleData, launchIntent)
                    ?: throw IllegalStateException("getOrCreateBubble returned null")

                invokeExpandAppBubble(controller, bubble)
                logger(android.util.Log.INFO, "${pointerCount}-finger pinch -> entered bubble: $packageName", null)
            } catch (t: Throwable) {
                logger(android.util.Log.ERROR, "Enter bubble failed ($packageName): ${t.message}", t)
            }
        }
    }

    /**
     * 将当前处于展开状态的气泡应用退出气泡并恢复为全屏窗口。
     */
    fun exitBubbleToFullscreen(pointerCount: Int = 4) {
        val controller = controllerRef
        if (controller == null) {
            logger(android.util.Log.WARN, "${pointerCount}-finger spread ignored: BubbleController not ready", null)
            return
        }

        runOnBubbleMain(controller) {
            try {
                val isEntered = getBooleanField(controller, "mIsEntered", defaultValue = false)
                if (!isEntered) {
                    logger(android.util.Log.INFO, "${pointerCount}-finger spread skipped: controller not entered", null)
                    return@runOnBubbleMain
                }

                val bubbleData = getFieldValue(controller, "mBubbleData") ?: return@runOnBubbleMain
                if (!isBubbleExpanded(controller, bubbleData)) {
                    logger(android.util.Log.INFO, "${pointerCount}-finger spread skipped: no expanded bubble", null)
                    return@runOnBubbleMain
                }

                val selectedBubble = getFieldValue(bubbleData, "mSelectedBubble") ?: return@runOnBubbleMain
                val key = invokeNoArg(selectedBubble, "getKey") as? String ?: return@runOnBubbleMain
                val bubble = invokeSingleArg(bubbleData, "getBubbleInStackWithKey", key) ?: return@runOnBubbleMain
                val taskView = invokeNoArg(bubble, "getTaskView")
                if (taskView == null) {
                    logger(android.util.Log.WARN, "${pointerCount}-finger spread skipped: taskView unavailable ($key)", null)
                    return@runOnBubbleMain
                }

                invokeNoArg(taskView, "moveToFullscreen")
                logger(android.util.Log.INFO, "${pointerCount}-finger spread -> exited bubble to fullscreen ($key)", null)
            } catch (t: Throwable) {
                logger(android.util.Log.ERROR, "Exit bubble failed: ${t.message}", t)
            }
        }
    }

    private fun captureCandidate(candidate: Any?) {
        if (candidate == null) return
        if (candidate.javaClass.name != BUBBLE_CONTROLLER_CLASS) return
        if (controllerRef !== candidate) {
            controllerRef = candidate
            logger(android.util.Log.INFO, "BubbleController captured", null)
        }
    }

    private fun isBubbleExpanded(controller: Any, bubbleData: Any): Boolean {
        val stackView = getFieldValue(controller, "mStackView")
        if (stackView != null) {
            return getBooleanField(stackView, "mIsExpanded", defaultValue = false)
        }
        // BubbleBar 形态或 mStackView 为空时回退检查 BubbleData.isExpanded()
        return runCatching {
            invokeNoArg(bubbleData, "isExpanded") as? Boolean ?: false
        }.getOrDefault(false)
    }

    private fun isAppBubbleForPackage(candidate: Any?, packageName: String): Boolean {
        if (candidate == null) return false
        return runCatching {
            val isApp = invokeNoArg(candidate, "isApp") as? Boolean ?: false
            if (!isApp) return@runCatching false
            val bubblePkg = invokeNoArg(candidate, "getPackageName") as? String
            bubblePkg == packageName
        }.getOrDefault(false)
    }

    private fun runOnBubbleMain(controller: Any, action: Runnable) {
        try {
            val mainExecutor = getFieldValue(controller, "mMainExecutor")
                ?: throw IllegalStateException("mMainExecutor is null")
            if (mainExecutor is Executor) {
                mainExecutor.execute(action)
            } else {
                invokeSingleArg(mainExecutor, "execute", action)
            }
        } catch (t: Throwable) {
            logger(android.util.Log.ERROR, "Dispatch to wmshell.main failed: ${t.message}", t)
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

        val args = arrayOfNulls<Any?>(target.parameterCount)
        args[0] = bubble
        target.invoke(controller, *args)
    }

    private fun invokeNoArg(target: Any, name: String): Any? {
        val method = findMethod(target.javaClass, name) { it.parameterCount == 0 }
            ?: throw NoSuchMethodException("${target.javaClass.name}.$name() not found")
        return method.invoke(target)
    }

    private fun invokeSingleArg(target: Any, name: String, arg: Any): Any? {
        val method = findMethod(target.javaClass, name) { m ->
            m.parameterCount == 1 && m.parameterTypes[0].isAssignableFrom(arg.javaClass)
        } ?: throw NoSuchMethodException("${target.javaClass.name}.$name(${arg.javaClass.name}) not found")
        return method.invoke(target, arg)
    }

    private fun getFieldValue(target: Any, fieldName: String): Any? {
        val field = findField(target.javaClass, fieldName) ?: return null
        return field.get(target)
    }

    private fun getBooleanField(target: Any, fieldName: String, defaultValue: Boolean): Boolean {
        val field = findField(target.javaClass, fieldName) ?: return defaultValue
        return runCatching { field.getBoolean(target) }.getOrDefault(defaultValue)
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

    private companion object {
        const val BUBBLE_CONTROLLER_CLASS = "com.android.wm.shell.bubbles.BubbleController"
        const val BUBBLE_FACTORY_CLASS =
            "com.android.wm.shell.dagger.BubbleModule_ProvideBubbleControllerFactory"
        val FALLBACK_CAPTURE_METHODS = listOf("onConfigurationChanged", "onThemeChanged", "onUserChanged")
    }
}

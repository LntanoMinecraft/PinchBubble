package com.lntano.pinchbubble.hook

import android.app.Application
import android.os.SystemClock
import android.util.Log
import com.lntano.pinchbubble.model.GestureConfig
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * Modern libxposed API 102 模块入口。
 * 严守规范：无参构造器禁止任何初始化；作用域严格限定为 com.android.systemui 主进程。
 */
class PinchBubbleModule : XposedModule() {

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (!param.isFirstPackage || param.packageName != GestureConfig.SYSTEMUI_PACKAGE) {
            detach()
            return
        }

        val processName = runCatching { Application.getProcessName() }.getOrNull()
        if (processName != null && processName != GestureConfig.SYSTEMUI_PACKAGE) {
            detach()
            return
        }

        val startElapsedMs = SystemClock.elapsedRealtime()
        try {
            val hook = SystemUiBubbleHook(
                module = this,
                classLoader = param.classLoader,
            )
            activeHook = hook
            hook.install(startElapsedMs)
        } catch (t: Throwable) {
            runCatching {
                log(Log.ERROR, GestureConfig.LOG_TAG, "Module install failed: ${t.message}", t)
            }
        }
    }

    private companion object {
        @Volatile
        private var activeHook: SystemUiBubbleHook? = null
    }
}

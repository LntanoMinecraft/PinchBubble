package com.lntano.pinchbubble.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface RestartResult {
    data object Success : RestartResult
    data object Timeout : RestartResult
    data class RootUnavailable(val detail: String) : RestartResult
    data class Failed(val detail: String) : RestartResult
}

/**
 * 可选 Root（su）一键重启系统界面（com.android.systemui）。
 * 严禁在应用启动时自动调用；仅在用户手动点击并二次确认后触发一次。
 */
object SystemUiRestarter {
    private const val RESTART_COMMAND =
        "if pidof com.android.systemui >/dev/null 2>&1; then " +
            "killall com.android.systemui 2>/dev/null || kill \$(pidof com.android.systemui); " +
            "else pkill -f '^com\\.android\\.systemui\$' 2>/dev/null || exit 2; fi"

    private val ROOT_DENIED_EXIT_CODES = setOf(13, 126, 127)

    suspend fun restartSystemUi(timeoutSeconds: Long = 15L): RestartResult =
        withContext(Dispatchers.IO) {
            var process: Process? = null
            try {
                process = ProcessBuilder("su", "-c", RESTART_COMMAND)
                    .redirectErrorStream(true)
                    .start()
                process.outputStream.close()

                val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    return@withContext classifyShellOutcome(
                        exitCode = -1,
                        output = "",
                        timedOut = true,
                        ioError = null,
                    )
                }

                val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
                classifyShellOutcome(
                    exitCode = process.exitValue(),
                    output = output,
                    timedOut = false,
                    ioError = null,
                )
            } catch (e: IOException) {
                classifyShellOutcome(
                    exitCode = -1,
                    output = "",
                    timedOut = false,
                    ioError = e,
                )
            } catch (t: Throwable) {
                RestartResult.Failed(t.message ?: t.javaClass.simpleName)
            } finally {
                process?.destroy()
            }
        }

    internal fun classifyShellOutcome(
        exitCode: Int,
        output: String,
        timedOut: Boolean,
        ioError: Throwable?,
    ): RestartResult {
        if (timedOut) return RestartResult.Timeout
        if (ioError != null) {
            return RestartResult.RootUnavailable(ioError.message ?: ioError.javaClass.simpleName)
        }
        if (exitCode == 0) return RestartResult.Success

        val normalized = output.lowercase()
        val rootDenied = exitCode in ROOT_DENIED_EXIT_CODES ||
            normalized.contains("permission denied") ||
            normalized.contains("not allowed") ||
            normalized.contains("denied")
        if (rootDenied) {
            return RestartResult.RootUnavailable(output.ifBlank { "exitCode=$exitCode" })
        }

        return RestartResult.Failed(output.ifBlank { "exitCode=$exitCode" })
    }
}

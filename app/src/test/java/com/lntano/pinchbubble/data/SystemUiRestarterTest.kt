package com.lntano.pinchbubble.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SystemUiRestarterTest {

    @Test
    fun classifyShellOutcome_zeroExit_returnsSuccess() {
        val result = SystemUiRestarter.classifyShellOutcome(
            exitCode = 0,
            output = "",
            timedOut = false,
            ioError = null,
        )
        assertEquals(RestartResult.Success, result)
    }

    @Test
    fun classifyShellOutcome_timedOut_returnsTimeout() {
        val result = SystemUiRestarter.classifyShellOutcome(
            exitCode = -1,
            output = "",
            timedOut = true,
            ioError = null,
        )
        assertEquals(RestartResult.Timeout, result)
    }

    @Test
    fun classifyShellOutcome_ioError_returnsRootUnavailable() {
        val result = SystemUiRestarter.classifyShellOutcome(
            exitCode = -1,
            output = "",
            timedOut = false,
            ioError = IOException("Cannot run program \"su\""),
        )
        assertTrue(result is RestartResult.RootUnavailable)
    }

    @Test
    fun classifyShellOutcome_permissionDeniedOrSuExitCodes_returnsRootUnavailable() {
        val denied = SystemUiRestarter.classifyShellOutcome(
            exitCode = 1,
            output = "su: Permission denied",
            timedOut = false,
            ioError = null,
        )
        assertTrue(denied is RestartResult.RootUnavailable)

        val notAllowed = SystemUiRestarter.classifyShellOutcome(
            exitCode = 1,
            output = "request not allowed",
            timedOut = false,
            ioError = null,
        )
        assertTrue(notAllowed is RestartResult.RootUnavailable)

        for (code in listOf(13, 126, 127)) {
            val codeResult = SystemUiRestarter.classifyShellOutcome(
                exitCode = code,
                output = "",
                timedOut = false,
                ioError = null,
            )
            assertTrue("exitCode=$code should be RootUnavailable", codeResult is RestartResult.RootUnavailable)
        }
    }

    @Test
    fun classifyShellOutcome_otherNonZeroExit_returnsFailed() {
        val result = SystemUiRestarter.classifyShellOutcome(
            exitCode = 2,
            output = "process not found",
            timedOut = false,
            ioError = null,
        )
        assertTrue(result is RestartResult.Failed)
        assertEquals("process not found", (result as RestartResult.Failed).detail)
    }
}

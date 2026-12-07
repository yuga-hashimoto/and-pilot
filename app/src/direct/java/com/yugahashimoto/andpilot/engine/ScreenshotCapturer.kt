package com.yugahashimoto.andpilot.engine

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import com.yugahashimoto.andpilot.accessibility.AndPilotAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Direct distribution flavor screenshot capturer.
 * Isolates AccessibilityService.takeScreenshot() (API 30+) exclusively to the direct source set.
 */
object ScreenshotCapturer {
    private const val SCREENSHOT_TIMEOUT_MS = 5_000L

    suspend fun capture(service: AndPilotAccessibilityService?): Bitmap? {
        if (service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null
        }
        return withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        service.takeScreenshot(
                            Display.DEFAULT_DISPLAY,
                            service.mainExecutor,
                            object : AccessibilityService.TakeScreenshotCallback {
                                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                    val hardwareBuffer = screenshot.hardwareBuffer
                                    val colorSpace = screenshot.colorSpace
                                    val bitmap = try {
                                        val hwBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                                        try {
                                            hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                                        } finally {
                                            hwBitmap?.recycle()
                                        }
                                    } catch (_: Throwable) {
                                        null
                                    } finally {
                                        runCatching { hardwareBuffer.close() }
                                    }
                                    if (cont.isActive) cont.resume(bitmap)
                                }

                                override fun onFailure(errorCode: Int) {
                                    if (cont.isActive) cont.resume(null)
                                }
                            },
                        )
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }
    }
}

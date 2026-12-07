package com.yugahashimoto.andpilot.engine

import android.graphics.Bitmap
import com.yugahashimoto.andpilot.accessibility.AndPilotAccessibilityService

/**
 * Google Play distribution flavor screenshot capturer stub.
 * Intentionally contains zero references to AccessibilityService.takeScreenshot().
 */
object ScreenshotCapturer {
    suspend fun capture(service: AndPilotAccessibilityService?): Bitmap? = null
}

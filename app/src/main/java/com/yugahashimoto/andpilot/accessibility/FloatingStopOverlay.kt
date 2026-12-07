package com.yugahashimoto.andpilot.accessibility

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Displays a compact floating pill using TYPE_ACCESSIBILITY_OVERLAY so it requires
 * no SYSTEM_ALERT_WINDOW permission and allows the user to stop automation at any moment.
 */
class FloatingStopOverlay(
    private val context: Context,
    private val onEmergencyStop: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager: WindowManager? =
        context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    private var containerView: View? = null
    private var statusTextView: TextView? = null

    fun show(statusText: String = "AndPilot running...") {
        mainHandler.post {
            if (containerView != null) {
                statusTextView?.text = statusText
                return@post
            }
            val wm = windowManager ?: return@post

            val density = context.resources.displayMetrics.density
            val hPad = (12 * density).toInt()
            val vPad = (8 * density).toInt()
            val radius = 24f * density

            val background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(Color.argb(232, 24, 24, 27))
                setStroke((1 * density).toInt(), Color.argb(120, 255, 255, 255))
            }

            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(hPad, vPad, hPad, vPad)
                this.background = background
            }

            val status = TextView(context).apply {
                text = statusText
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
                setPadding(0, 0, (10 * density).toInt(), 0)
            }

            val stopButtonBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(Color.rgb(220, 38, 38))
            }

            val stopButton = Button(context).apply {
                text = "STOP"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                isAllCaps = true
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
                this.background = stopButtonBg
                setOnClickListener {
                    onEmergencyStop()
                    hide()
                }
            }

            root.addView(status)
            root.addView(stopButton)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (48 * density).toInt()
            }

            runCatching {
                wm.addView(root, params)
                containerView = root
                statusTextView = status
            }
        }
    }

    fun updateStatus(statusText: String) {
        mainHandler.post {
            if (containerView == null) {
                show(statusText)
            } else {
                statusTextView?.text = statusText
            }
        }
    }

    fun hide() {
        mainHandler.post {
            val view = containerView ?: return@post
            runCatching {
                windowManager?.removeView(view)
            }
            containerView = null
            statusTextView = null
        }
    }
}

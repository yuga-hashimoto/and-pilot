package com.yugahashimoto.andpilot.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.yugahashimoto.andpilot.domain.workflow.ScrollDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

class AndPilotAccessibilityService : AccessibilityService(), DeviceController {

    private var overlay: FloatingStopOverlay? = null
    private val cachedNodes = mutableMapOf<Int, AccessibilityNodeInfo>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _instance.value = this
        overlay = FloatingStopOverlay(this) {
            requestEmergencyStop()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen snapshots are collected on demand during approved workflow execution.
    }

    override fun onInterrupt() {
        requestEmergencyStop()
    }

    override fun onDestroy() {
        clearCachedNodes()
        overlay?.hide()
        overlay = null
        if (instanceRef.get() === this) {
            instanceRef = WeakReference(null)
        }
        if (_instance.value === this) {
            _instance.value = null
        }
        super.onDestroy()
    }

    fun showExecutionOverlay(statusText: String) {
        overlay?.show(statusText)
    }

    fun updateExecutionOverlay(statusText: String) {
        overlay?.updateStatus(statusText)
    }

    fun hideExecutionOverlay() {
        overlay?.hide()
    }

    override fun isAccessibilityEnabled(): Boolean = instanceRef.get() != null

    override suspend fun getCurrentScreen(): ScreenSnapshot = withContext(Dispatchers.Main) {
        clearCachedNodes()
        val displayMetrics = resources.displayMetrics
        val screenWidth = displayMetrics.widthPixels.takeIf { it > 0 } ?: 1080
        val screenHeight = displayMetrics.heightPixels.takeIf { it > 0 } ?: 2400
        val root = rootInActiveWindow
        val packageName = root?.packageName?.toString()
        val isSecureWindow = detectSecureWindow()

        if (root == null) {
            return@withContext ScreenSnapshot(
                packageName = packageName,
                isSecureWindow = isSecureWindow,
                nodes = emptyList(),
                screenWidthPx = screenWidth,
                screenHeightPx = screenHeight,
            )
        }

        val snapshots = mutableListOf<UiNodeSnapshot>()
        var hasMoreAbove = false
        var hasMoreBelow = false

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var nextIndex = 1

        while (queue.isNotEmpty() && snapshots.size < MAX_SNAPSHOT_NODES) {
            val node = queue.removeFirst()
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child)
            }

            if (!node.isVisibleToUser) {
                continue
            }

            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) {
                continue
            }

            val isInteresting = node.isClickable ||
                node.isEditable ||
                node.isScrollable ||
                !node.text.isNullOrBlank() ||
                !node.contentDescription.isNullOrBlank()

            if (!isInteresting) {
                continue
            }

            if (node.isScrollable) {
                if (node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD }) {
                    hasMoreAbove = true
                }
                if (node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }) {
                    hasMoreBelow = true
                }
            }

            if (rect.top < 0) hasMoreAbove = true
            if (rect.bottom > screenHeight) hasMoreBelow = true

            val nodeIndex = nextIndex++
            cachedNodes[nodeIndex] = node
            snapshots += UiNodeSnapshot(
                index = nodeIndex,
                text = node.text?.toString(),
                contentDescription = node.contentDescription?.toString(),
                viewId = node.viewIdResourceName,
                className = node.className?.toString(),
                clickable = node.isClickable,
                editable = node.isEditable,
                scrollable = node.isScrollable,
                isPassword = node.isPassword,
                boundsCenterX = rect.centerX(),
                boundsCenterY = rect.centerY(),
            )
        }

        ScreenSnapshot(
            packageName = packageName,
            isSecureWindow = isSecureWindow,
            nodes = snapshots,
            hasMoreAbove = hasMoreAbove,
            hasMoreBelow = hasMoreBelow,
            screenWidthPx = screenWidth,
            screenHeightPx = screenHeight,
        )
    }

    override suspend fun openApp(packageName: String): Boolean = withContext(Dispatchers.Main) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: return@withContext false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {
            startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    override suspend fun openUrl(url: String): Boolean = withContext(Dispatchers.Main) {
        if (!UrlSchemeValidator.isAllowedWebUrl(url)) return@withContext false
        val uri = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return@withContext false
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return@withContext false
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            startActivity(intent)
            true
        }.getOrDefault(false)
    }

    override suspend fun tap(x: Int, y: Int): Boolean = withContext(Dispatchers.Main) {
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGestureSuspend(gesture)
    }

    override suspend fun inputText(nodeIndex: Int, text: String): Boolean = withContext(Dispatchers.Main) {
        val target = cachedNodes[nodeIndex] ?: return@withContext false
        if (target.isPassword) {
            return@withContext false
        }
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    override suspend fun scroll(direction: ScrollDirection): Boolean = withContext(Dispatchers.Main) {
        val dm = resources.displayMetrics
        val centerX = dm.widthPixels / 2f
        val centerY = dm.heightPixels / 2f
        val verticalDelta = dm.heightPixels * 0.30f
        val horizontalDelta = dm.widthPixels * 0.35f

        val (startX, startY, endX, endY) = when (direction) {
            ScrollDirection.DOWN -> Quad(centerX, centerY + verticalDelta, centerX, centerY - verticalDelta)
            ScrollDirection.UP -> Quad(centerX, centerY - verticalDelta, centerX, centerY + verticalDelta)
            ScrollDirection.LEFT -> Quad(centerX + horizontalDelta, centerY, centerX - horizontalDelta, centerY)
            ScrollDirection.RIGHT -> Quad(centerX - horizontalDelta, centerY, centerX + horizontalDelta, centerY)
        }

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 320L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGestureSuspend(gesture)
    }

    override suspend fun pressBack(): Boolean = withContext(Dispatchers.Main) {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    override suspend fun pressHome(): Boolean = withContext(Dispatchers.Main) {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private suspend fun dispatchGestureSuspend(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null,
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }

    private fun detectSecureWindow(): Boolean {
        val activeWindows = runCatching { windows }.getOrNull().orEmpty()
        return activeWindows.any { window ->
            window.isActive && window.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                window.root == null
        }
    }

    private fun clearCachedNodes() {
        cachedNodes.clear()
    }

    private data class Quad(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
    )

    companion object {
        private const val MAX_SNAPSHOT_NODES = 150

        @Volatile
        private var instanceRef: WeakReference<AndPilotAccessibilityService?> = WeakReference(null)

        private val _instance = MutableStateFlow<AndPilotAccessibilityService?>(null)
        val instance: StateFlow<AndPilotAccessibilityService?> = _instance.asStateFlow()

        private val emergencyStopFlag = AtomicBoolean(false)

        val emergencyStopRequested: Boolean
            get() = emergencyStopFlag.get()

        fun currentInstance(): AndPilotAccessibilityService? = instanceRef.get()

        fun requestEmergencyStop() {
            emergencyStopFlag.set(true)
        }

        fun clearEmergencyStop() {
            emergencyStopFlag.set(false)
        }
    }
}

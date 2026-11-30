package com.example.airgesture.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.airgesture.model.FingerType
import com.example.airgesture.model.GestureAction
import com.example.airgesture.model.TrackingEngineStatus
import com.example.airgesture.model.VolumeIndicatorState
import com.example.airgesture.service.TrackingStateBus

/**
 * Real Android AccessibilityService executing system-wide touch gestures, navigation actions,
 * recent apps interaction, and rendering a non-touchable TYPE_ACCESSIBILITY_OVERLAY pointer.
 */
class GestureAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var overlayView: PointerOverlayView? = null
    private var overlayAttached = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isConnected = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        TrackingStateBus.onAccessibilityConnectionChanged(true)
        Log.i(TAG, "GestureAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Window state updates are queried on demand when dispatching node actions.
    }

    override fun onInterrupt() {
        Log.w(TAG, "GestureAccessibilityService interrupted")
    }

    override fun onDestroy() {
        detachOverlay()
        isConnected = false
        instance = null
        TrackingStateBus.onAccessibilityConnectionChanged(false)
        super.onDestroy()
    }

    fun updateOverlay(
        xNorm: Float,
        yNorm: Float,
        visible: Boolean,
        finger: FingerType,
        status: TrackingEngineStatus,
        confidence: Float,
        actionLabel: String,
        clearPending: Boolean
    ) {
        mainHandler.post {
            if (status == TrackingEngineStatus.STOPPED) {
                detachOverlay()
                return@post
            }
            ensureOverlayAttached()
            overlayView?.updateTracking(
                xNorm = xNorm,
                yNorm = yNorm,
                visible = visible,
                finger = finger,
                engineStatus = status,
                conf = confidence,
                actionLabel = actionLabel,
                clearPending = clearPending
            )
        }
    }

    fun updateVolumeOverlay(volumeState: VolumeIndicatorState) {
        mainHandler.post {
            if (overlayAttached) {
                overlayView?.updateVolume(volumeState)
            }
        }
    }

    /**
     * Executes a GestureAction at normalized pointer coordinates [xNorm, yNorm].
     * Returns a pair of (succeeded, humanReadableFeedback).
     */
    fun executeAction(
        action: GestureAction,
        xNorm: Float,
        yNorm: Float,
        onResult: (Boolean, String) -> Unit
    ) {
        mainHandler.post {
            val (screenW, screenH) = getScreenDimensions()
            val px = (xNorm.coerceIn(0.02f, 0.98f) * screenW)
            val py = (yNorm.coerceIn(0.02f, 0.98f) * screenH)

            when (action) {
                GestureAction.TAP -> dispatchTap(px, py, onResult)
                GestureAction.DOUBLE_TAP -> dispatchDoubleTap(px, py, onResult)
                GestureAction.LONG_PRESS -> dispatchLongPress(px, py, onResult)
                GestureAction.SCROLL_UP -> dispatchScroll(vertical = true, forward = false, px, py, screenW, screenH, onResult)
                GestureAction.SCROLL_DOWN -> dispatchScroll(vertical = true, forward = true, px, py, screenW, screenH, onResult)
                GestureAction.SWIPE_LEFT -> dispatchSwipe(px, py, (px - screenW * 0.42f).coerceAtLeast(24f), py, onResult, "Swipe Left")
                GestureAction.SWIPE_RIGHT -> dispatchSwipe(px, py, (px + screenW * 0.42f).coerceAtMost(screenW - 24f), py, onResult, "Swipe Right")
                GestureAction.BACK -> {
                    val ok = performGlobalAction(GLOBAL_ACTION_BACK)
                    onResult(ok, if (ok) "Back navigation" else "Back navigation failed")
                }
                GestureAction.HOME -> {
                    val ok = performGlobalAction(GLOBAL_ACTION_HOME)
                    onResult(ok, if (ok) "Home navigation" else "Home navigation failed")
                }
                GestureAction.OPEN_RECENT_APPS -> {
                    val ok = performGlobalAction(GLOBAL_ACTION_RECENTS)
                    onResult(ok, if (ok) "Opened Recent Apps" else "Recent Apps unsupported by system")
                }
                GestureAction.SELECT_RECENT_APP -> {
                    // Taps the current pointer (or center preview card) to select an app in Recents.
                    val targetX = if (xNorm in 0.1f..0.9f) px else screenW * 0.5f
                    val targetY = if (yNorm in 0.15f..0.85f) py else screenH * 0.48f
                    dispatchTap(targetX, targetY, onResult, label = "Selected Recent App")
                }
                GestureAction.CLEAR_RECENT_APPS -> clearRecentApps(onResult)
                else -> onResult(false, "Action handled outside accessibility")
            }
        }
    }

    private fun dispatchTap(x: Float, y: Float, onResult: (Boolean, String) -> Unit, label: String = "Tap") {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 45L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onResult(true, "$label at (${x.toInt()}, ${y.toInt()})")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                onResult(false, "$label cancelled by system")
            }
        }, mainHandler)
        if (!dispatched) onResult(false, "$label dispatch rejected")
    }

    private fun dispatchDoubleTap(x: Float, y: Float, onResult: (Boolean, String) -> Unit) {
        val p1 = Path().apply { moveTo(x, y) }
        val p2 = Path().apply { moveTo(x, y) }
        val s1 = GestureDescription.StrokeDescription(p1, 0L, 40L)
        val s2 = GestureDescription.StrokeDescription(p2, 110L, 40L)
        val gesture = GestureDescription.Builder().addStroke(s1).addStroke(s2).build()
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onResult(true, "Double Tap at (${x.toInt()}, ${y.toInt()})")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                onResult(false, "Double Tap cancelled")
            }
        }, mainHandler)
        if (!dispatched) onResult(false, "Double Tap rejected")
    }

    private fun dispatchLongPress(x: Float, y: Float, onResult: (Boolean, String) -> Unit) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 680L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onResult(true, "Long Press at (${x.toInt()}, ${y.toInt()})")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                onResult(false, "Long Press cancelled")
            }
        }, mainHandler)
        if (!dispatched) onResult(false, "Long Press rejected")
    }

    private fun dispatchScroll(
        vertical: Boolean,
        forward: Boolean,
        px: Float,
        py: Float,
        screenW: Float,
        screenH: Float,
        onResult: (Boolean, String) -> Unit
    ) {
        // Perform natural drag gesture at current region so RecyclerViews, WebViews, and Compose lists all scroll smoothly.
        val cx = px.coerceIn(screenW * 0.2f, screenW * 0.8f)
        val cy = py.coerceIn(screenH * 0.25f, screenH * 0.75f)
        val startX = cx
        val startY = if (vertical) {
            if (forward) (cy + screenH * 0.18f).coerceAtMost(screenH * 0.85f) else (cy - screenH * 0.18f).coerceAtLeast(screenH * 0.15f)
        } else cx
        val endX = cx
        val endY = if (vertical) {
            if (forward) (cy - screenH * 0.22f).coerceAtLeast(screenH * 0.12f) else (cy + screenH * 0.22f).coerceAtMost(screenH * 0.88f)
        } else cy

        val label = if (forward) "Scroll Down" else "Scroll Up"
        dispatchSwipe(startX, startY, endX, endY, onResult, label)
    }

    private fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        onResult: (Boolean, String) -> Unit,
        label: String
    ) {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onResult(true, label)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                onResult(false, "$label cancelled")
            }
        }, mainHandler)
        if (!dispatched) onResult(false, "$label rejected")
    }

    private fun clearRecentApps(onResult: (Boolean, String) -> Unit) {
        // Search active/interactive windows for system Recents "Clear all" button without unauthorized manipulation.
        val roots = mutableListOf<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { roots.add(it) }
        windows?.forEach { win -> win.root?.let { roots.add(it) } }

        for (root in roots) {
            val clearNode = findClearAllNode(root)
            if (clearNode != null) {
                val clicked = clearNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (clicked) {
                    onResult(true, "Cleared Recent Apps via system button")
                    return
                }
            }
        }
        onResult(false, "Clear Recent Apps button not visible or restricted by OEM SystemUI")
    }

    private fun findClearAllNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val text = node.text?.toString()?.lowercase() ?: ""
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        val viewId = node.viewIdResourceName?.lowercase() ?: ""

        val matchesLabel = text.contains("clear all") ||
            text.contains("close all") ||
            desc.contains("clear all") ||
            desc.contains("close all") ||
            viewId.contains("clear_all") ||
            viewId.contains("dismiss_all") ||
            viewId.contains("recents_clear")

        if (matchesLabel && node.isClickable && node.isEnabled) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findClearAllNode(child)
            if (found != null) return found
        }
        return null
    }

    private fun ensureOverlayAttached() {
        if (overlayAttached) return
        val wm = windowManager ?: return
        val view = PointerOverlayView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        try {
            wm.addView(view, params)
            overlayView = view
            overlayAttached = true
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to attach accessibility pointer overlay", t)
        }
    }

    private fun detachOverlay() {
        if (!overlayAttached) return
        try {
            overlayView?.let { windowManager?.removeViewImmediate(it) }
        } catch (t: Throwable) {
            Log.w(TAG, "Overlay detach error", t)
        } finally {
            overlayView = null
            overlayAttached = false
        }
    }

    private fun getScreenDimensions(): Pair<Float, Float> {
        val wm = windowManager ?: return 1080f to 2400f
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().toFloat().coerceAtLeast(320f) to bounds.height().toFloat().coerceAtLeast(480f)
        } else {
            @Suppress("DEPRECATION")
            val dm = DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
            dm.widthPixels.toFloat().coerceAtLeast(320f) to dm.heightPixels.toFloat().coerceAtLeast(480f)
        }
    }

    companion object {
        private const val TAG = "GestureAccessibilitySvc"
        @Volatile
        var isConnected: Boolean = false
            private set
        @Volatile
        var instance: GestureAccessibilityService? = null
            private set
    }
}

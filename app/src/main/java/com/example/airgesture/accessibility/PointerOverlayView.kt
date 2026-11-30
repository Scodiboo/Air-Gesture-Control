package com.example.airgesture.accessibility

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.example.airgesture.model.FingerType
import com.example.airgesture.model.TrackingEngineStatus
import com.example.airgesture.model.VolumeIndicatorState
import kotlin.math.roundToInt

/**
 * Lightweight, non-touchable Accessibility overlay rendering the virtual pointer reticle,
 * small tracking status readout (finger, status, coords, confidence), and volume bar.
 */
class PointerOverlayView(context: Context) : View(context) {

    private var pointerXNorm = 0.5f
    private var pointerYNorm = 0.5f
    private var pointerVisible = false
    private var activeFinger = FingerType.INDEX
    private var status = TrackingEngineStatus.STOPPED
    private var confidence = 0f
    private var lastActionLabel = ""
    private var volumeState = VolumeIndicatorState()
    private var pendingClearConfirm = false

    private val density = resources.displayMetrics.density

    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Color.parseColor("#2DD4BF")
    }

    private val innerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#CCFBF1")
    }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f * density
        color = Color.argb(150, 10, 14, 18)
    }

    private val hudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(210, 15, 20, 25)
    }

    private val hudBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(180, 45, 212, 191)
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * density
        isSubpixelText = true
    }

    private val accentBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#2DD4BF")
    }

    private val hudRect = RectF()
    private val volRect = RectF()

    fun updateTracking(
        xNorm: Float,
        yNorm: Float,
        visible: Boolean,
        finger: FingerType,
        engineStatus: TrackingEngineStatus,
        conf: Float,
        actionLabel: String,
        clearPending: Boolean
    ) {
        pointerXNorm = xNorm.coerceIn(0f, 1f)
        pointerYNorm = yNorm.coerceIn(0f, 1f)
        pointerVisible = visible
        activeFinger = finger
        status = engineStatus
        confidence = conf
        lastActionLabel = actionLabel
        pendingClearConfirm = clearPending
        postInvalidateOnAnimation()
    }

    fun updateVolume(state: VolumeIndicatorState) {
        volumeState = state
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (status == TrackingEngineStatus.STOPPED) return

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 1. Virtual pointer reticle
        if (pointerVisible && status == TrackingEngineStatus.TRACKING) {
            val px = pointerXNorm * w
            val py = pointerYNorm * h
            val radius = 13f * density
            canvas.drawCircle(px, py, radius, shadowPaint)
            canvas.drawCircle(px, py, radius, outerRingPaint)
            canvas.drawCircle(px, py, 3.5f * density, innerDotPaint)
        }

        // 2. Minimal compact tracking indicator pill at top-center
        val confPct = (confidence * 100f).roundToInt().coerceIn(0, 100)
        val xPct = (pointerXNorm * 100f).roundToInt()
        val yPct = (pointerYNorm * 100f).roundToInt()
        val hudLine = when {
            pendingClearConfirm -> "Repeat gesture to confirm Clear Recents"
            status == TrackingEngineStatus.PAUSED -> "PAUSED | Show Open Palm to resume"
            status == TrackingEngineStatus.CAMERA_INTERRUPTED -> "CAMERA IN USE | Waiting to resume"
            else -> "${activeFinger.label} | ${status.label} | ($xPct,$yPct) | $confPct%"
        }
        val textW = textPaint.measureText(hudLine)
        val padH = 10f * density
        val padV = 6f * density
        val pillW = textW + padH * 2f
        val pillH = textPaint.textSize + padV * 2f
        val left = ((w - pillW) * 0.5f).coerceAtLeast(8f * density)
        val top = 36f * density
        hudRect.set(left, top, left + pillW, top + pillH)
        canvas.drawRoundRect(hudRect, 8f * density, 8f * density, hudBgPaint)
        canvas.drawRoundRect(hudRect, 8f * density, 8f * density, hudBorderPaint)
        canvas.drawText(hudLine, left + padH, top + padV + textPaint.textSize * 0.85f, textPaint)

        // 3. Minimal volume indicator (shown for 1.8s after change)
        val now = System.currentTimeMillis()
        if (volumeState.visible && (now - volumeState.timestampMs) < 1800L) {
            val volW = 190f * density
            val volH = 38f * density
            val volLeft = (w - volW) * 0.5f
            val volTop = hudRect.bottom + 8f * density
            volRect.set(volLeft, volTop, volLeft + volW, volTop + volH)
            canvas.drawRoundRect(volRect, 8f * density, 8f * density, hudBgPaint)
            canvas.drawRoundRect(volRect, 8f * density, 8f * density, hudBorderPaint)

            val label = if (volumeState.isMuted) {
                "${volumeState.streamLabel}: Muted"
            } else {
                "${volumeState.streamLabel}: ${volumeState.currentLevel}/${volumeState.maxLevel}"
            }
            canvas.drawText(label, volLeft + 10f * density, volTop + 16f * density, textPaint)

            val barLeft = volLeft + 10f * density
            val barRight = volLeft + volW - 10f * density
            val barTop = volTop + 24f * density
            val barBottom = volTop + 30f * density
            val fraction = (volumeState.currentLevel.toFloat() / volumeState.maxLevel.coerceAtLeast(1)).coerceIn(0f, 1f)
            hudRect.set(barLeft, barTop, barLeft + (barRight - barLeft) * fraction, barBottom)
            canvas.drawRoundRect(hudRect, 3f * density, 3f * density, accentBarPaint)
        }
    }
}

package com.example.airgesture.ui

import android.view.ViewGroup
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.airgesture.model.ControllerSettings
import com.example.airgesture.model.TrackingEngineStatus
import com.example.airgesture.model.TrackingUiState
import com.example.airgesture.service.TrackingStateBus

private val HAND_CONNECTIONS = listOf(
    0 to 1, 1 to 2, 2 to 3, 3 to 4,
    0 to 5, 5 to 6, 6 to 7, 7 to 8,
    5 to 9, 9 to 10, 10 to 11, 11 to 12,
    9 to 13, 13 to 14, 14 to 15, 15 to 16,
    13 to 17, 17 to 18, 18 to 19, 19 to 20,
    0 to 17
)

@Composable
fun CameraPreviewSection(
    trackingState: TrackingUiState,
    settings: ControllerSettings,
    cameraGranted: Boolean,
    modifier: Modifier = Modifier
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val borderColor = MaterialTheme.colorScheme.outline

    DisposableEffect(Unit) {
        onDispose {
            TrackingStateBus.attachPreviewSurface(null)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(4f / 3f)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .testTag("camera_preview_container"),
        contentAlignment = Alignment.Center
    ) {
        if (cameraGranted && trackingState.isServiceRunning) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        scaleType = PreviewView.ScaleType.FIT_CENTER
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        TrackingStateBus.attachPreviewSurface(surfaceProvider)
                    }
                },
                update = { previewView ->
                    TrackingStateBus.attachPreviewSurface(previewView.surfaceProvider)
                }
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp)
            ) {
                Text(
                    text = if (!cameraGranted) {
                        "Camera permission required for live preview"
                    } else {
                        "Press Start Tracking to activate camera feed"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFD0D7DE)
                )
            }
        }

        // Overlay calibrated active tracking ROI + 21 hand landmarks + locked fingertip
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Calibrated screen-edge mapping boundary
            val roiLeft = settings.edgeLeft * w
            val roiTop = settings.edgeTop * h
            val roiW = (settings.edgeRight - settings.edgeLeft).coerceAtLeast(0.1f) * w
            val roiH = (settings.edgeBottom - settings.edgeTop).coerceAtLeast(0.1f) * h
            drawRect(
                color = Color(0x66FFFFFF),
                topLeft = Offset(roiLeft, roiTop),
                size = Size(roiW, roiH),
                style = Stroke(width = 1.5.dp.toPx())
            )

            val lm = trackingState.overlayLandmarks
            if (lm.size >= 21 && trackingState.engineStatus == TrackingEngineStatus.TRACKING) {
                for ((a, b) in HAND_CONNECTIONS) {
                    val pa = lm[a]
                    val pb = lm[b]
                    drawLine(
                        color = activeColor.copy(alpha = 0.75f),
                        start = Offset(pa.x * w, pa.y * h),
                        end = Offset(pb.x * w, pb.y * h),
                        strokeWidth = 2.dp.toPx()
                    )
                }
                val selectedIdx = trackingState.activeFinger.landmarkIndex
                lm.forEachIndexed { idx, point ->
                    val isSelectedTip = idx == selectedIdx
                    drawCircle(
                        color = if (isSelectedTip) Color(0xFFF59E0B) else activeColor,
                        radius = if (isSelectedTip) 6.dp.toPx() else 3.dp.toPx(),
                        center = Offset(point.x * w, point.y * h)
                    )
                }
            }
        }

        // Compact status badge inside preview top-left
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .background(Color(0xB30E1116), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(
                text = "${trackingState.engineStatus.label} | ${trackingState.fps.toInt()} FPS | ${trackingState.inferenceLatencyMs}ms",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White
            )
        }
    }
}

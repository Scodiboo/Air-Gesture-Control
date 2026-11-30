package com.example.airgesture.tracking

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.example.airgesture.model.ControllerSettings
import com.example.airgesture.model.LandmarkPoint
import com.example.airgesture.model.ResolvedPerformanceConfig
import com.example.airgesture.model.TrackedHand
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import kotlin.math.hypot

data class HandDetectionPacket(
    val hands: List<TrackedHand>,
    val inferenceLatencyMs: Long,
    val timestampMs: Long
)

/**
 * On-device MediaPipe Hand Landmarker wrapper using LIVE_STREAM mode.
 * Processes up to 2 hands (21 landmarks each) asynchronously without blocking UI or CameraX threads.
 */
class HandLandmarkerEngine(
    private val context: Context,
    private val onResult: (HandDetectionPacket) -> Unit,
    private val onError: (String) -> Unit
) {
    private val lock = Any()
    private var handLandmarker: HandLandmarker? = null

    private var activeUseGpu: Boolean? = null
    private var activeMinDet: Float = -1f
    private var activeMinPres: Float = -1f
    private var activeMinTrack: Float = -1f
    private var isFrontCamera: Boolean = true

    // Reusable objects to minimize per-frame heap allocations on midrange devices.
    private var reusableBitmap: Bitmap? = null
    private var rotatedBitmap: Bitmap? = null
    private val transformMatrix = Matrix()
    private var lastSubmittedFrameTimeMs = 0L

    fun configure(settings: ControllerSettings, perfConfig: ResolvedPerformanceConfig) {
        synchronized(lock) {
            isFrontCamera = settings.useFrontCamera
            val needsRebuild = handLandmarker == null ||
                activeUseGpu != perfConfig.useGpuDelegate ||
                activeMinDet != settings.minDetectionConfidence ||
                activeMinPres != settings.minPresenceConfidence ||
                activeMinTrack != settings.minTrackingConfidence

            if (!needsRebuild) return

            handLandmarker?.close()
            handLandmarker = null

            val created = createLandmarker(
                useGpu = perfConfig.useGpuDelegate,
                minDet = settings.minDetectionConfidence,
                minPres = settings.minPresenceConfidence,
                minTrack = settings.minTrackingConfidence
            ) ?: if (perfConfig.useGpuDelegate) {
                Log.w(TAG, "GPU delegate unavailable, falling back to CPU delegate")
                createLandmarker(
                    useGpu = false,
                    minDet = settings.minDetectionConfidence,
                    minPres = settings.minPresenceConfidence,
                    minTrack = settings.minTrackingConfidence
                )
            } else {
                null
            }

            handLandmarker = created
            activeUseGpu = perfConfig.useGpuDelegate
            activeMinDet = settings.minDetectionConfidence
            activeMinPres = settings.minPresenceConfidence
            activeMinTrack = settings.minTrackingConfidence
        }
    }

    fun processImageProxy(imageProxy: ImageProxy, minFrameIntervalMs: Long) {
        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - lastSubmittedFrameTimeMs < minFrameIntervalMs) {
            imageProxy.close()
            return
        }

        val landmarker = synchronized(lock) { handLandmarker }
        if (landmarker == null) {
            imageProxy.close()
            return
        }

        try {
            val width = imageProxy.width
            val height = imageProxy.height
            val rotationDegrees = imageProxy.imageInfo.rotationDegrees

            val srcBitmap = ensureSourceBitmap(width, height)
            // ImageAnalysis uses OUTPUT_IMAGE_FORMAT_RGBA_8888 so Plane[0] copies cleanly with zero YUV allocations.
            val planeBuffer = imageProxy.planes[0].buffer
            planeBuffer.rewind()
            srcBitmap.copyPixelsFromBuffer(planeBuffer)

            val preparedBitmap = applyRotationAndMirror(srcBitmap, rotationDegrees, isFrontCamera)
            val mpImage = BitmapImageBuilder(preparedBitmap).build()
            lastSubmittedFrameTimeMs = nowMs
            landmarker.detectAsync(mpImage, nowMs)
        } catch (t: Throwable) {
            Log.e(TAG, "Frame analysis error", t)
            onError("Hand detector frame error: ${t.message ?: "unknown"}")
        } finally {
            imageProxy.close()
        }
    }

    fun close() {
        synchronized(lock) {
            try {
                handLandmarker?.close()
            } catch (t: Throwable) {
                Log.w(TAG, "Error closing HandLandmarker", t)
            }
            handLandmarker = null
            reusableBitmap?.recycle()
            reusableBitmap = null
            rotatedBitmap?.recycle()
            rotatedBitmap = null
        }
    }

    private fun createLandmarker(
        useGpu: Boolean,
        minDet: Float,
        minPres: Float,
        minTrack: Float
    ): HandLandmarker? {
        return try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET_PATH)
                .setDelegate(if (useGpu) Delegate.GPU else Delegate.CPU)
                .build()

            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setNumHands(2)
                .setMinHandDetectionConfidence(minDet.coerceIn(0.2f, 0.95f))
                .setMinHandPresenceConfidence(minPres.coerceIn(0.2f, 0.95f))
                .setMinTrackingConfidence(minTrack.coerceIn(0.2f, 0.95f))
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setResultListener { result, input ->
                    val inferenceMs = (SystemClock.uptimeMillis() - result.timestampMs()).coerceAtLeast(0L)
                    onResult(
                        HandDetectionPacket(
                            hands = extractHands(result),
                            inferenceLatencyMs = inferenceMs,
                            timestampMs = result.timestampMs()
                        )
                    )
                }
                .setErrorListener { error ->
                    Log.e(TAG, "MediaPipe error: ${error.message}")
                    onError(error.message ?: "MediaPipe hand tracking error")
                }
                .build()

            HandLandmarker.createFromOptions(context, options)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize HandLandmarker (gpu=$useGpu)", t)
            if (!useGpu) {
                onError("Unable to initialize hand tracking model: ${t.message ?: "unknown"}")
            }
            null
        }
    }

    private fun extractHands(result: HandLandmarkerResult): List<TrackedHand> {
        val landmarksList = result.landmarks()
        if (landmarksList.isEmpty()) return emptyList()
        val handednessList = result.handedness()

        val tracked = ArrayList<TrackedHand>(landmarksList.size)
        for (i in landmarksList.indices) {
            val rawLm = landmarksList[i]
            if (rawLm.size < 21) continue
            val points = ArrayList<LandmarkPoint>(21)
            for (j in 0 until 21) {
                val p = rawLm[j]
                points.add(LandmarkPoint(p.x(), p.y(), p.z()))
            }
            val wrist = points[0]
            val middleMcp = points[9]
            val palmSize = hypot(middleMcp.x - wrist.x, middleMcp.y - wrist.y)

            val category = handednessList.getOrNull(i)?.firstOrNull()
            val label = category?.categoryName() ?: "Unknown"
            val score = category?.score() ?: 0.7f
            tracked.add(
                TrackedHand(
                    handLabel = label,
                    score = score,
                    landmarks = points,
                    palmSize = palmSize
                )
            )
        }
        return tracked
    }

    private fun ensureSourceBitmap(width: Int, height: Int): Bitmap {
        val existing = reusableBitmap
        if (existing != null && existing.width == width && existing.height == height && !existing.isRecycled) {
            return existing
        }
        existing?.recycle()
        val created = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        reusableBitmap = created
        return created
    }

    private fun applyRotationAndMirror(src: Bitmap, rotationDegrees: Int, mirrorHorizontal: Boolean): Bitmap {
        if (rotationDegrees == 0 && !mirrorHorizontal) return src
        transformMatrix.reset()
        transformMatrix.postTranslate(-src.width / 2f, -src.height / 2f)
        if (rotationDegrees != 0) {
            transformMatrix.postRotate(rotationDegrees.toFloat())
        }
        if (mirrorHorizontal) {
            transformMatrix.postScale(-1f, 1f)
        }
        val swapDims = rotationDegrees == 90 || rotationDegrees == 270
        val outW = if (swapDims) src.height else src.width
        val outH = if (swapDims) src.width else src.height
        transformMatrix.postTranslate(outW / 2f, outH / 2f)

        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, transformMatrix, false)
        if (out !== src) {
            rotatedBitmap?.let { if (!it.isRecycled && it !== src) it.recycle() }
            rotatedBitmap = out
        }
        return out
    }

    companion object {
        private const val TAG = "HandLandmarkerEngine"
        private const val MODEL_ASSET_PATH = "hand_landmarker.task"
    }
}

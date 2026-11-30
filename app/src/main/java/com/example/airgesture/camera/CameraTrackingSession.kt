package com.example.airgesture.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.airgesture.model.ResolvedPerformanceConfig
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Lifecycle-aware CameraX controller supporting background LifecycleService execution,
 * optional live PreviewView attachment, and automatic recovery when another app uses the camera.
 */
class CameraTrackingSession(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val onFrame: (ImageProxy) -> Unit,
    private val onCameraActive: () -> Unit,
    private val onCameraInterrupted: (String) -> Unit,
    private val onCameraError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var analysisUseCase: ImageAnalysis? = null
    private var boundCamera: Camera? = null
    private var surfaceProvider: Preview.SurfaceProvider? = null

    private var useFrontCamera: Boolean = true
    private var currentConfig: ResolvedPerformanceConfig? = null
    private var isStarted: Boolean = false
    private var interruptedByExternalApp: Boolean = false
    private var targetCameraId: String? = null
    private var availabilityRegistered: Boolean = false

    private val availabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            if (isStarted && interruptedByExternalApp && (targetCameraId == null || targetCameraId == cameraId)) {
                Log.i(TAG, "Camera $cameraId became available again; scheduling rebind")
                mainHandler.postDelayed({
                    if (isStarted && interruptedByExternalApp) {
                        interruptedByExternalApp = false
                        bindCameraInternal()
                    }
                }, 350L)
            }
        }

        override fun onCameraUnavailable(cameraId: String) {
            // Handled cleanly via CameraState error listener if another app pre-empts our camera.
        }
    }

    fun start(frontCamera: Boolean, perfConfig: ResolvedPerformanceConfig) {
        mainHandler.post {
            val configChanged = useFrontCamera != frontCamera ||
                currentConfig?.targetWidth != perfConfig.targetWidth ||
                currentConfig?.targetHeight != perfConfig.targetHeight

            useFrontCamera = frontCamera
            currentConfig = perfConfig
            targetCameraId = findCameraId(frontCamera)
            isStarted = true
            interruptedByExternalApp = false
            registerAvailabilityCallback()

            if (cameraProvider != null && (boundCamera == null || configChanged)) {
                bindCameraInternal()
            } else if (cameraProvider == null) {
                val future = ProcessCameraProvider.getInstance(context)
                future.addListener({
                    try {
                        cameraProvider = future.get()
                        if (isStarted) {
                            bindCameraInternal()
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "Failed to get ProcessCameraProvider", t)
                        onCameraError("Camera initialization failed: ${t.message ?: "unknown"}")
                    }
                }, ContextCompat.getMainExecutor(context))
            }
        }
    }

    fun setSurfaceProvider(provider: Preview.SurfaceProvider?) {
        mainHandler.post {
            surfaceProvider = provider
            previewUseCase?.setSurfaceProvider(provider)
            // If tracking is active and Preview use case wasn't bound yet or was cleared, ensure it's attached cleanly.
            if (isStarted && !interruptedByExternalApp && cameraProvider != null && previewUseCase == null) {
                bindCameraInternal()
            }
        }
    }

    fun stop() {
        mainHandler.post {
            isStarted = false
            interruptedByExternalApp = false
            unregisterAvailabilityCallback()
            unbindAllInternal()
        }
    }

    fun shutdown() {
        stop()
        analysisExecutor.shutdownNow()
    }

    private fun bindCameraInternal() {
        val provider = cameraProvider ?: return
        val perf = currentConfig ?: return
        if (!isStarted) return

        try {
            provider.unbindAll()

            val selector = if (useFrontCamera && provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else if (!useFrontCamera && provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                CameraSelector.DEFAULT_BACK_CAMERA
            } else if (provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                CameraSelector.DEFAULT_BACK_CAMERA
            } else {
                onCameraError("No camera available on this device.")
                return
            }

            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(perf.targetWidth, perf.targetHeight),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build()
                .also { it.setSurfaceProvider(surfaceProvider) }

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
                .also { useCase ->
                    useCase.setAnalyzer(analysisExecutor) { imageProxy ->
                        onFrame(imageProxy)
                    }
                }

            val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            previewUseCase = preview
            analysisUseCase = analysis
            boundCamera = camera

            camera.cameraInfo.cameraState.observe(lifecycleOwner) { state ->
                handleCameraState(state)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Camera bind failed", t)
            interruptedByExternalApp = true
            onCameraInterrupted("Camera busy or unavailable (${t.message ?: "in use"}). Will auto-resume.")
        }
    }

    private fun handleCameraState(state: CameraState) {
        val error = state.error
        if (error != null) {
            Log.w(TAG, "CameraState error code=${error.code}, type=${error.type}")
            when (error.code) {
                CameraState.ERROR_CAMERA_IN_USE,
                CameraState.ERROR_MAX_CAMERAS_IN_USE,
                CameraState.ERROR_OTHER_RECOVERABLE_ERROR -> {
                    if (isStarted && !interruptedByExternalApp) {
                        interruptedByExternalApp = true
                        unbindAllInternal()
                        onCameraInterrupted("Another app is using the camera. Service stays active and will auto-resume.")
                    }
                }
                CameraState.ERROR_CAMERA_DISABLED,
                CameraState.ERROR_CAMERA_FATAL_ERROR -> {
                    onCameraError("Camera error (${error.code}). Check camera privacy toggle or permissions.")
                }
                else -> {
                    if (isStarted) {
                        interruptedByExternalApp = true
                        onCameraInterrupted("Camera stream interrupted. Waiting to recover.")
                    }
                }
            }
        } else if (state.type == CameraState.Type.OPEN && isStarted) {
            interruptedByExternalApp = false
            onCameraActive()
        }
    }

    private fun unbindAllInternal() {
        try {
            analysisUseCase?.clearAnalyzer()
            cameraProvider?.unbindAll()
        } catch (t: Throwable) {
            Log.w(TAG, "Error unbinding camera", t)
        } finally {
            previewUseCase = null
            analysisUseCase = null
            boundCamera = null
        }
    }

    private fun registerAvailabilityCallback() {
        if (availabilityRegistered) return
        try {
            cameraManager.registerAvailabilityCallback(availabilityCallback, mainHandler)
            availabilityRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to register availability callback", t)
        }
    }

    private fun unregisterAvailabilityCallback() {
        if (!availabilityRegistered) return
        try {
            cameraManager.unregisterAvailabilityCallback(availabilityCallback)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to unregister availability callback", t)
        } finally {
            availabilityRegistered = false
        }
    }

    private fun findCameraId(front: Boolean): String? {
        val desiredFacing = if (front) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.LENS_FACING) == desiredFacing
            }
        }.getOrNull()
    }

    companion object {
        private const val TAG = "CameraTrackingSession"
    }
}

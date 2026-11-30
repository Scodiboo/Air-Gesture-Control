package com.example.airgesture.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.example.MainActivity
import com.example.R
import com.example.airgesture.accessibility.GestureAccessibilityService
import com.example.airgesture.camera.CameraTrackingSession
import com.example.airgesture.gesture.GestureRecognizer
import com.example.airgesture.model.GestureAction
import com.example.airgesture.model.TrackingEngineStatus
import com.example.airgesture.model.TrackingUiState
import com.example.airgesture.tracking.FingerTracker
import com.example.airgesture.tracking.HandDetectionPacket
import com.example.airgesture.tracking.HandLandmarkerEngine
import com.example.airgesture.tracking.PointerStabilizer
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Persistent foreground service with foregroundServiceType="camera" so hands-free gesture control
 * remains active while using other apps, and gracefully pauses/recovers if another app opens the camera.
 */
class HandTrackingForegroundService : LifecycleService() {

    private lateinit var cameraSession: CameraTrackingSession
    private lateinit var handEngine: HandLandmarkerEngine
    private val fingerTracker = FingerTracker()
    private val pointerStabilizer = PointerStabilizer()
    private val gestureRecognizer = GestureRecognizer()

    private var currentStatus = TrackingEngineStatus.STOPPED
    private var fpsWindowStartMs = 0L
    private var fpsFrameCount = 0
    private var measuredFps = 0f
    private var lastPointerX = 0.5f
    private var lastPointerY = 0.5f
    private var lastGestureLabel = "None"
    private var lastActionLabel = "None"
    private var lastNotificationUpdateMs = 0L

    override fun onCreate() {
        super.onCreate()
        TrackingStateBus.init(applicationContext)
        createNotificationChannel()

        handEngine = HandLandmarkerEngine(
            context = applicationContext,
            onResult = ::handleDetectionResult,
            onError = ::handleEngineError
        )

        cameraSession = CameraTrackingSession(
            context = applicationContext,
            lifecycleOwner = this,
            onFrame = { imageProxy ->
                val settings = TrackingStateBus.settingsRepository.current()
                val perf = TrackingStateBus.settingsRepository.resolvePerformanceConfig(settings.performanceProfile)
                handEngine.configure(settings, perf)
                handEngine.processImageProxy(imageProxy, perf.minFrameIntervalMs)
            },
            onCameraActive = {
                if (currentStatus == TrackingEngineStatus.STARTING || currentStatus == TrackingEngineStatus.CAMERA_INTERRUPTED) {
                    currentStatus = if (gestureRecognizer.isPaused()) {
                        TrackingEngineStatus.PAUSED
                    } else {
                        TrackingEngineStatus.TRACKING
                    }
                    publishState(statusMessage = "Camera tracking active", errorMessage = null)
                    updateNotification(force = true)
                }
            },
            onCameraInterrupted = { message ->
                currentStatus = TrackingEngineStatus.CAMERA_INTERRUPTED
                fingerTracker.reset()
                pointerStabilizer.reset()
                gestureRecognizer.onHandLost()
                publishState(statusMessage = message, errorMessage = null)
                updateNotification(force = true)
            },
            onCameraError = { err ->
                currentStatus = TrackingEngineStatus.ERROR
                publishState(statusMessage = null, errorMessage = err)
                updateNotification(force = true)
            }
        )

        TrackingStateBus.registerServiceCallbacks(
            onSurfaceChanged = { provider -> cameraSession.setSurfaceProvider(provider) },
            onPauseChanged = { paused ->
                gestureRecognizer.setPaused(paused)
                if (currentStatus == TrackingEngineStatus.TRACKING || currentStatus == TrackingEngineStatus.PAUSED) {
                    currentStatus = if (paused) TrackingEngineStatus.PAUSED else TrackingEngineStatus.TRACKING
                    publishState(
                        statusMessage = if (paused) "Tracking paused" else "Tracking resumed",
                        errorMessage = null
                    )
                    updateNotification(force = true)
                }
            }
        )

        lifecycleScope.launch {
            TrackingStateBus.settingsRepository.settings.collectLatest { settings ->
                if (currentStatus != TrackingEngineStatus.STOPPED) {
                    val perf = TrackingStateBus.settingsRepository.resolvePerformanceConfig(settings.performanceProfile)
                    handEngine.configure(settings, perf)
                    cameraSession.start(settings.useFrontCamera, perf)
                }
            }
        }

        lifecycleScope.launch {
            TrackingStateBus.volumeController.indicator.collectLatest { volState ->
                GestureAccessibilityService.instance?.updateVolumeOverlay(volState)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                stopTrackingAndService()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                gestureRecognizer.setPaused(true)
                if (currentStatus == TrackingEngineStatus.TRACKING) {
                    currentStatus = TrackingEngineStatus.PAUSED
                    publishState(statusMessage = "Tracking paused", errorMessage = null)
                    updateNotification(force = true)
                }
                return START_STICKY
            }
            ACTION_RESUME -> {
                gestureRecognizer.setPaused(false)
                if (currentStatus == TrackingEngineStatus.PAUSED) {
                    currentStatus = TrackingEngineStatus.TRACKING
                    publishState(statusMessage = "Tracking resumed", errorMessage = null)
                    updateNotification(force = true)
                }
                return START_STICKY
            }
            else -> {
                startTrackingForeground()
                return START_STICKY
            }
        }
    }

    private fun startTrackingForeground() {
        currentStatus = TrackingEngineStatus.STARTING
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val settings = TrackingStateBus.settingsRepository.current()
        val perf = TrackingStateBus.settingsRepository.resolvePerformanceConfig(settings.performanceProfile)
        handEngine.configure(settings, perf)
        cameraSession.start(settings.useFrontCamera, perf)
        publishState(statusMessage = "Starting camera & hand tracker...", errorMessage = null)
    }

    private fun stopTrackingAndService() {
        currentStatus = TrackingEngineStatus.STOPPED
        cameraSession.stop()
        handEngine.close()
        fingerTracker.reset()
        pointerStabilizer.reset()
        gestureRecognizer.reset()
        GestureAccessibilityService.instance?.updateOverlay(
            xNorm = lastPointerX,
            yNorm = lastPointerY,
            visible = false,
            finger = TrackingStateBus.settingsRepository.current().selectedFinger,
            status = TrackingEngineStatus.STOPPED,
            confidence = 0f,
            actionLabel = "",
            clearPending = false
        )
        TrackingStateBus.updateUiState(
            TrackingUiState(engineStatus = TrackingEngineStatus.STOPPED, isServiceRunning = false)
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun handleDetectionResult(packet: HandDetectionPacket) {
        if (currentStatus == TrackingEngineStatus.STOPPED ||
            currentStatus == TrackingEngineStatus.CAMERA_INTERRUPTED
        ) {
            return
        }

        val nowMs = SystemClock.uptimeMillis()
        updateFps(nowMs)

        val settings = TrackingStateBus.settingsRepository.current()
        val selection = fingerTracker.selectHandAndFinger(packet.hands, nowMs, settings)

        if (selection.trackingLostReset) {
            pointerStabilizer.reset()
        }

        val hand = selection.hand
        val tip = selection.fingertip
        val gestureOut = gestureRecognizer.process(hand, nowMs, settings)

        currentStatus = if (gestureOut.isTrackingPaused) {
            TrackingEngineStatus.PAUSED
        } else {
            TrackingEngineStatus.TRACKING
        }

        val pointerVisible = hand != null && tip != null && !gestureOut.isTrackingPaused && !gestureOut.volumeModeActive
        if (tip != null && !gestureOut.isTrackingPaused && !gestureOut.volumeModeActive) {
            val (px, py) = pointerStabilizer.update(
                rawCamX = tip.x,
                rawCamY = tip.y,
                timestampNs = nowMs * 1_000_000L,
                settings = settings
            )
            lastPointerX = px
            lastPointerY = py
        }

        if (gestureOut.volumeModeActive && gestureOut.continuousVolumeDeltaY != 0f) {
            TrackingStateBus.volumeController.applyContinuousDelta(
                deltaY = gestureOut.continuousVolumeDeltaY,
                sensitivity = settings.volumeSensitivity,
                streamType = settings.volumeStream
            )
            lastActionLabel = "Continuous Volume (${settings.volumeStream.label})"
        } else if (!gestureOut.volumeModeActive) {
            TrackingStateBus.volumeController.resetContinuousAccumulator()
        }

        gestureOut.detectedPose?.let { lastGestureLabel = it.label }
        val triggeredAction = gestureOut.triggeredAction
        if (triggeredAction != null) {
            dispatchAction(triggeredAction, lastPointerX, lastPointerY)
        } else if (gestureOut.pendingClearConfirm && gestureOut.triggeredGesture != null) {
            lastActionLabel = "Confirm Clear Recents (repeat gesture)"
        }

        val perf = TrackingStateBus.settingsRepository.resolvePerformanceConfig(settings.performanceProfile)
        val landmarksForUi = if (perf.minimalOverlay) emptyList() else (hand?.landmarks ?: emptyList())
        val confidence = hand?.score ?: 0f

        val uiState = TrackingUiState(
            engineStatus = currentStatus,
            isServiceRunning = true,
            handDetected = hand != null,
            detectedHandCount = packet.hands.size,
            activeHandLabel = hand?.handLabel ?: "--",
            activeFinger = selection.activeFinger,
            pointerX = lastPointerX,
            pointerY = lastPointerY,
            pointerVisible = pointerVisible,
            confidence = confidence,
            fps = measuredFps,
            inferenceLatencyMs = packet.inferenceLatencyMs,
            lastGesture = lastGestureLabel,
            lastAction = lastActionLabel,
            volumeModeActive = gestureOut.volumeModeActive,
            pendingClearConfirm = gestureOut.pendingClearConfirm,
            overlayLandmarks = landmarksForUi,
            statusMessage = when {
                gestureOut.pendingClearConfirm -> "Repeat gesture within 5s to confirm clearing Recent Apps"
                gestureOut.volumeModeActive -> "Volume Mode: move hand up/down to adjust"
                currentStatus == TrackingEngineStatus.PAUSED -> "Paused by Fist gesture. Show Open Palm to resume."
                hand == null -> "No hand detected in frame"
                else -> null
            },
            errorMessage = null,
            activeProfile = perf.profile
        )

        TrackingStateBus.updateUiState(uiState)

        GestureAccessibilityService.instance?.updateOverlay(
            xNorm = lastPointerX,
            yNorm = lastPointerY,
            visible = pointerVisible,
            finger = selection.activeFinger,
            status = currentStatus,
            confidence = confidence,
            actionLabel = lastActionLabel,
            clearPending = gestureOut.pendingClearConfirm
        )

        if (nowMs - lastNotificationUpdateMs > 2500L) {
            updateNotification(force = false)
        }
    }

    private fun dispatchAction(action: GestureAction, xNorm: Float, yNorm: Float) {
        val settings = TrackingStateBus.settingsRepository.current()
        when (action) {
            GestureAction.ACTIVATE_TRACKING -> {
                currentStatus = TrackingEngineStatus.TRACKING
                lastActionLabel = "Tracking Activated"
                updateNotification(force = true)
            }
            GestureAction.PAUSE_TRACKING -> {
                currentStatus = TrackingEngineStatus.PAUSED
                lastActionLabel = "Tracking Paused"
                updateNotification(force = true)
            }
            GestureAction.VOLUME_UP -> {
                TrackingStateBus.volumeController.stepUp(settings.volumeStream)
                lastActionLabel = "Volume Up (${settings.volumeStream.label})"
            }
            GestureAction.VOLUME_DOWN -> {
                TrackingStateBus.volumeController.stepDown(settings.volumeStream)
                lastActionLabel = "Volume Down (${settings.volumeStream.label})"
            }
            GestureAction.VOLUME_MUTE_TOGGLE -> {
                TrackingStateBus.volumeController.toggleMute(settings.volumeStream)
                lastActionLabel = "Mute / Unmute (${settings.volumeStream.label})"
            }
            GestureAction.ENTER_VOLUME_MODE -> {
                lastActionLabel = "Volume Mode Active"
            }
            GestureAction.NONE, GestureAction.MOVE_POINTER -> Unit
            else -> {
                val accService = GestureAccessibilityService.instance
                if (accService == null) {
                    lastActionLabel = "Enable Accessibility Service for ${action.label}"
                } else {
                    accService.executeAction(action, xNorm, yNorm) { _, feedback ->
                        lastActionLabel = feedback
                    }
                }
            }
        }
    }

    private fun handleEngineError(message: String) {
        Log.e(TAG, message)
        publishState(statusMessage = null, errorMessage = message)
    }

    private fun publishState(statusMessage: String?, errorMessage: String?) {
        val current = TrackingStateBus.uiState.value
        val settings = TrackingStateBus.settingsRepository.current()
        val perf = TrackingStateBus.settingsRepository.resolvePerformanceConfig(settings.performanceProfile)
        TrackingStateBus.updateUiState(
            current.copy(
                engineStatus = currentStatus,
                isServiceRunning = currentStatus != TrackingEngineStatus.STOPPED,
                activeFinger = settings.selectedFinger,
                statusMessage = statusMessage,
                errorMessage = errorMessage,
                activeProfile = perf.profile
            )
        )
    }

    private fun updateFps(nowMs: Long) {
        if (fpsWindowStartMs == 0L) fpsWindowStartMs = nowMs
        fpsFrameCount++
        val elapsed = nowMs - fpsWindowStartMs
        if (elapsed >= 1000L) {
            measuredFps = (fpsFrameCount * 1000f) / elapsed.toFloat()
            fpsWindowStartMs = nowMs
            fpsFrameCount = 0
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(force: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastNotificationUpdateMs < 2500L) return
        lastNotificationUpdateMs = now
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, HandTrackingForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val isPaused = currentStatus == TrackingEngineStatus.PAUSED
        val toggleIntent = PendingIntent.getService(
            this,
            12,
            Intent(this, HandTrackingForegroundService::class.java)
                .setAction(if (isPaused) ACTION_RESUME else ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val settings = TrackingStateBus.settingsRepository.current()
        val perf = TrackingStateBus.settingsRepository.resolvePerformanceConfig(settings.performanceProfile)

        val title = when (currentStatus) {
            TrackingEngineStatus.PAUSED -> getString(R.string.notif_title_paused)
            TrackingEngineStatus.CAMERA_INTERRUPTED -> getString(R.string.notif_title_interrupted)
            else -> getString(R.string.notif_title_active)
        }
        val body = when (currentStatus) {
            TrackingEngineStatus.PAUSED -> getString(R.string.notif_text_paused)
            TrackingEngineStatus.CAMERA_INTERRUPTED -> getString(R.string.notif_text_interrupted)
            else -> getString(R.string.notif_text_active, settings.selectedFinger.label, perf.profile.label)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent)
            .addAction(
                0,
                if (isPaused) getString(R.string.notif_action_resume) else getString(R.string.notif_action_pause),
                toggleIntent
            )
            .addAction(0, getString(R.string.notif_action_stop), stopIntent)
            .build()
    }

    override fun onDestroy() {
        TrackingStateBus.unregisterServiceCallbacks()
        cameraSession.shutdown()
        handEngine.close()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "HandTrackingService"
        private const val CHANNEL_ID = "hand_tracking_persistent_channel"
        private const val NOTIFICATION_ID = 4401

        const val ACTION_START = "com.example.airgesture.action.START"
        const val ACTION_STOP = "com.example.airgesture.action.STOP"
        const val ACTION_PAUSE = "com.example.airgesture.action.PAUSE"
        const val ACTION_RESUME = "com.example.airgesture.action.RESUME"
    }
}

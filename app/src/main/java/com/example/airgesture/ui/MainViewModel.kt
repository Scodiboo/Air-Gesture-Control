package com.example.airgesture.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.airgesture.model.ControllerSettings
import com.example.airgesture.model.FingerSelectionMode
import com.example.airgesture.model.FingerType
import com.example.airgesture.model.GestureAction
import com.example.airgesture.model.HandGestureType
import com.example.airgesture.model.HandPreference
import com.example.airgesture.model.PerformanceProfile
import com.example.airgesture.model.ResolvedPerformanceConfig
import com.example.airgesture.model.TrackingUiState
import com.example.airgesture.model.VolumeIndicatorState
import com.example.airgesture.model.VolumeStreamType
import com.example.airgesture.service.TrackingStateBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn

data class PermissionStatusState(
    val cameraGranted: Boolean = false,
    val notificationGranted: Boolean = true,
    val accessibilityEnabled: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    init {
        TrackingStateBus.init(application)
    }

    private val settingsRepo = TrackingStateBus.settingsRepository
    private val volumeController = TrackingStateBus.volumeController

    val settings: StateFlow<ControllerSettings> = settingsRepo.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, settingsRepo.current())

    val trackingState: StateFlow<TrackingUiState> = TrackingStateBus.uiState
        .stateIn(viewModelScope, SharingStarted.Eagerly, TrackingUiState())

    val volumeState: StateFlow<VolumeIndicatorState> = volumeController.indicator
        .stateIn(viewModelScope, SharingStarted.Eagerly, volumeController.snapshot(settingsRepo.current().volumeStream))

    private val _permissions = MutableStateFlow(readPermissions())
    val permissions: StateFlow<PermissionStatusState> = _permissions.asStateFlow()

    fun refreshPermissions() {
        TrackingStateBus.refreshAccessibilityStatus(getApplication())
        _permissions.value = readPermissions()
    }

    fun startTracking() {
        refreshPermissions()
        if (_permissions.value.cameraGranted) {
            TrackingStateBus.startTrackingService(getApplication())
        }
    }

    fun stopTracking() {
        TrackingStateBus.stopTrackingService(getApplication())
    }

    fun togglePause(paused: Boolean) {
        TrackingStateBus.setTrackingPaused(paused)
    }

    fun resolvePerfConfig(profile: PerformanceProfile): ResolvedPerformanceConfig {
        return settingsRepo.resolvePerformanceConfig(profile)
    }

    fun setFingerSelectionMode(mode: FingerSelectionMode) {
        settingsRepo.update { it.copy(fingerSelectionMode = mode) }
    }

    fun setSelectedFinger(finger: FingerType) {
        settingsRepo.update {
            it.copy(
                fingerSelectionMode = FingerSelectionMode.MANUAL,
                selectedFinger = finger
            )
        }
    }

    fun setHandPreference(pref: HandPreference) {
        settingsRepo.update { it.copy(handPreference = pref) }
    }

    fun setFrontCamera(useFront: Boolean) {
        settingsRepo.update { it.copy(useFrontCamera = useFront) }
    }

    fun setFingerLock(enabled: Boolean) {
        settingsRepo.update { it.copy(fingerLockEnabled = enabled) }
    }

    fun setPerformanceProfile(profile: PerformanceProfile) {
        settingsRepo.update { it.copy(performanceProfile = profile) }
    }

    fun updateCalibration(
        edgeLeft: Float? = null,
        edgeRight: Float? = null,
        edgeTop: Float? = null,
        edgeBottom: Float? = null,
        pointerSpeed: Float? = null,
        trackingSensitivity: Float? = null,
        smoothingFactor: Float? = null,
        deadZoneRadius: Float? = null,
        minDetectionConfidence: Float? = null,
        minPresenceConfidence: Float? = null,
        minTrackingConfidence: Float? = null,
        maxTrackingDistanceScore: Float? = null
    ) {
        settingsRepo.update { s ->
            val nextLeft = (edgeLeft ?: s.edgeLeft).coerceIn(0f, 0.42f)
            val nextRight = (edgeRight ?: s.edgeRight).coerceIn(nextLeft + 0.15f, 1f)
            val nextTop = (edgeTop ?: s.edgeTop).coerceIn(0f, 0.42f)
            val nextBottom = (edgeBottom ?: s.edgeBottom).coerceIn(nextTop + 0.15f, 1f)
            s.copy(
                edgeLeft = nextLeft,
                edgeRight = nextRight,
                edgeTop = nextTop,
                edgeBottom = nextBottom,
                pointerSpeed = pointerSpeed ?: s.pointerSpeed,
                trackingSensitivity = trackingSensitivity ?: s.trackingSensitivity,
                smoothingFactor = smoothingFactor ?: s.smoothingFactor,
                deadZoneRadius = deadZoneRadius ?: s.deadZoneRadius,
                minDetectionConfidence = minDetectionConfidence ?: s.minDetectionConfidence,
                minPresenceConfidence = minPresenceConfidence ?: s.minPresenceConfidence,
                minTrackingConfidence = minTrackingConfidence ?: s.minTrackingConfidence,
                maxTrackingDistanceScore = maxTrackingDistanceScore ?: s.maxTrackingDistanceScore
            )
        }
    }

    fun resetCalibration() {
        settingsRepo.update { s ->
            val d = ControllerSettings()
            s.copy(
                edgeLeft = d.edgeLeft,
                edgeRight = d.edgeRight,
                edgeTop = d.edgeTop,
                edgeBottom = d.edgeBottom,
                pointerSpeed = d.pointerSpeed,
                trackingSensitivity = d.trackingSensitivity,
                smoothingFactor = d.smoothingFactor,
                deadZoneRadius = d.deadZoneRadius,
                minDetectionConfidence = d.minDetectionConfidence,
                minPresenceConfidence = d.minPresenceConfidence,
                minTrackingConfidence = d.minTrackingConfidence,
                maxTrackingDistanceScore = d.maxTrackingDistanceScore
            )
        }
    }

    fun updateGestureMapping(gesture: HandGestureType, action: GestureAction) {
        settingsRepo.update { s ->
            val updated = s.gestureMappings.toMutableMap().apply { put(gesture, action) }
            s.copy(gestureMappings = updated)
        }
    }

    fun updateGestureTiming(
        cooldownMs: Long? = null,
        debounceFrames: Int? = null,
        minHoldMs: Long? = null,
        maxHoldMs: Long? = null,
        confirmClearRecents: Boolean? = null
    ) {
        settingsRepo.update { s ->
            s.copy(
                gestureCooldownMs = cooldownMs ?: s.gestureCooldownMs,
                debounceFrames = debounceFrames ?: s.debounceFrames,
                minGestureHoldMs = minHoldMs ?: s.minGestureHoldMs,
                maxGestureHoldMs = maxHoldMs ?: s.maxGestureHoldMs,
                confirmClearRecentApps = confirmClearRecents ?: s.confirmClearRecentApps
            )
        }
    }

    fun updateVolumeSettings(
        streamType: VolumeStreamType? = null,
        sensitivity: Float? = null,
        continuousEnabled: Boolean? = null
    ) {
        settingsRepo.update { s ->
            s.copy(
                volumeStream = streamType ?: s.volumeStream,
                volumeSensitivity = sensitivity ?: s.volumeSensitivity,
                continuousVolumeEnabled = continuousEnabled ?: s.continuousVolumeEnabled
            )
        }
    }

    fun testVolumeStep(up: Boolean) {
        val stream = settings.value.volumeStream
        if (up) volumeController.stepUp(stream, showSystemUi = true)
        else volumeController.stepDown(stream, showSystemUi = true)
    }

    fun testVolumeMute() {
        volumeController.toggleMute(settings.value.volumeStream)
    }

    fun resetAllSettings() {
        settingsRepo.resetDefaults()
    }

    private fun readPermissions(): PermissionStatusState {
        val ctx = getApplication<Application>()
        val camOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val accOk = TrackingStateBus.accessibilityConnected.value
        return PermissionStatusState(
            cameraGranted = camOk,
            notificationGranted = notifOk,
            accessibilityEnabled = accOk
        )
    }
}

package com.example.airgesture.service

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.camera.core.Preview
import com.example.airgesture.accessibility.AccessibilityStatusHelper
import com.example.airgesture.audio.SystemVolumeController
import com.example.airgesture.model.TrackingEngineStatus
import com.example.airgesture.model.TrackingUiState
import com.example.airgesture.settings.GestureSettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Application-wide coordinator connecting the foreground tracking service, accessibility service,
 * settings repository, volume controller, and Compose UI without leaking Activity or Service references.
 */
object TrackingStateBus {

    lateinit var settingsRepository: GestureSettingsRepository
        private set

    lateinit var volumeController: SystemVolumeController
        private set

    @Volatile
    private var initialized = false

    private val _uiState = MutableStateFlow(TrackingUiState())
    val uiState: StateFlow<TrackingUiState> = _uiState.asStateFlow()

    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected.asStateFlow()

    @Volatile
    private var previewSurfaceProvider: Preview.SurfaceProvider? = null

    @Volatile
    private var serviceSurfaceListener: ((Preview.SurfaceProvider?) -> Unit)? = null

    @Volatile
    private var servicePauseToggleListener: ((Boolean) -> Unit)? = null

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appContext = context.applicationContext
            settingsRepository = GestureSettingsRepository(appContext)
            volumeController = SystemVolumeController(appContext)
            _accessibilityConnected.value = AccessibilityStatusHelper.isServiceEnabled(appContext)
            initialized = true
        }
    }

    fun updateUiState(state: TrackingUiState) {
        _uiState.value = state
    }

    fun onAccessibilityConnectionChanged(connected: Boolean) {
        _accessibilityConnected.value = connected
    }

    fun refreshAccessibilityStatus(context: Context) {
        _accessibilityConnected.value = AccessibilityStatusHelper.isServiceEnabled(context)
    }

    fun attachPreviewSurface(provider: Preview.SurfaceProvider?) {
        previewSurfaceProvider = provider
        serviceSurfaceListener?.invoke(provider)
    }

    fun registerServiceCallbacks(
        onSurfaceChanged: (Preview.SurfaceProvider?) -> Unit,
        onPauseChanged: (Boolean) -> Unit
    ) {
        serviceSurfaceListener = onSurfaceChanged
        servicePauseToggleListener = onPauseChanged
        onSurfaceChanged(previewSurfaceProvider)
    }

    fun unregisterServiceCallbacks() {
        serviceSurfaceListener = null
        servicePauseToggleListener = null
    }

    fun startTrackingService(context: Context) {
        init(context)
        val intent = Intent(context, HandTrackingForegroundService::class.java).apply {
            action = HandTrackingForegroundService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun stopTrackingService(context: Context) {
        val intent = Intent(context, HandTrackingForegroundService::class.java).apply {
            action = HandTrackingForegroundService.ACTION_STOP
        }
        context.startService(intent)
        _uiState.value = TrackingUiState(engineStatus = TrackingEngineStatus.STOPPED, isServiceRunning = false)
    }

    fun setTrackingPaused(paused: Boolean) {
        servicePauseToggleListener?.invoke(paused)
    }
}

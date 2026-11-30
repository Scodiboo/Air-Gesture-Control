package com.example.airgesture.settings

import android.app.ActivityManager
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.airgesture.model.ControllerSettings
import com.example.airgesture.model.FingerSelectionMode
import com.example.airgesture.model.FingerType
import com.example.airgesture.model.GestureAction
import com.example.airgesture.model.HandGestureType
import com.example.airgesture.model.HandPreference
import com.example.airgesture.model.PerformanceProfile
import com.example.airgesture.model.ResolvedPerformanceConfig
import com.example.airgesture.model.VolumeStreamType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val Context.gestureDataStore: DataStore<Preferences> by preferencesDataStore(name = "air_gesture_settings")

class GestureSettingsRepository(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _settings = MutableStateFlow(ControllerSettings())
    val settings: StateFlow<ControllerSettings> = _settings.asStateFlow()

    init {
        scope.launch {
            val prefs = context.gestureDataStore.data.first()
            _settings.value = decodeSettings(prefs)
        }
    }

    fun current(): ControllerSettings = _settings.value

    fun update(transform: (ControllerSettings) -> ControllerSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        scope.launch {
            context.gestureDataStore.edit { prefs ->
                encodeSettings(prefs, next)
            }
        }
    }

    fun resetDefaults() {
        val defaults = ControllerSettings()
        _settings.value = defaults
        scope.launch {
            context.gestureDataStore.edit { prefs ->
                prefs.clear()
                encodeSettings(prefs, defaults)
            }
        }
    }

    fun resolvePerformanceConfig(profile: PerformanceProfile = _settings.value.performanceProfile): ResolvedPerformanceConfig {
        val effective = if (profile == PerformanceProfile.AUTO) {
            detectSafeDefaultProfile()
        } else {
            profile
        }
        return when (effective) {
            PerformanceProfile.LOW_POWER -> ResolvedPerformanceConfig(
                profile = PerformanceProfile.LOW_POWER,
                targetWidth = 320,
                targetHeight = 240,
                minFrameIntervalMs = 83L,
                useGpuDelegate = false,
                minimalOverlay = true
            )
            PerformanceProfile.BALANCED -> ResolvedPerformanceConfig(
                profile = PerformanceProfile.BALANCED,
                targetWidth = 480,
                targetHeight = 360,
                minFrameIntervalMs = 42L,
                useGpuDelegate = true,
                minimalOverlay = false
            )
            PerformanceProfile.HIGH_PERFORMANCE -> ResolvedPerformanceConfig(
                profile = PerformanceProfile.HIGH_PERFORMANCE,
                targetWidth = 640,
                targetHeight = 480,
                minFrameIntervalMs = 28L,
                useGpuDelegate = true,
                minimalOverlay = false
            )
            PerformanceProfile.AUTO -> ResolvedPerformanceConfig(
                profile = PerformanceProfile.BALANCED,
                targetWidth = 480,
                targetHeight = 360,
                minFrameIntervalMs = 42L,
                useGpuDelegate = true,
                minimalOverlay = false
            )
        }
    }

    private fun detectSafeDefaultProfile(): PerformanceProfile {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memInfo)
        val totalRamGb = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
        val cores = Runtime.getRuntime().availableProcessors()
        return when {
            memInfo.lowMemory || totalRamGb < 3.5 || cores <= 4 -> PerformanceProfile.LOW_POWER
            totalRamGb >= 7.5 && cores >= 8 -> PerformanceProfile.HIGH_PERFORMANCE
            else -> PerformanceProfile.BALANCED
        }
    }

    private fun decodeSettings(prefs: Preferences): ControllerSettings {
        val defaults = ControllerSettings()
        val mappings = defaults.gestureMappings.toMutableMap()
        HandGestureType.entries.forEach { gesture ->
            val raw = prefs[stringPreferencesKey("map_${gesture.name}")]
            if (raw != null) {
                runCatching { GestureAction.valueOf(raw) }.getOrNull()?.let { action ->
                    mappings[gesture] = action
                }
            }
        }
        return ControllerSettings(
            fingerSelectionMode = enumOrDefault(prefs[KEY_FINGER_MODE], defaults.fingerSelectionMode),
            selectedFinger = enumOrDefault(prefs[KEY_SELECTED_FINGER], defaults.selectedFinger),
            handPreference = enumOrDefault(prefs[KEY_HAND_PREF], defaults.handPreference),
            useFrontCamera = prefs[KEY_FRONT_CAMERA] ?: defaults.useFrontCamera,
            fingerLockEnabled = prefs[KEY_FINGER_LOCK] ?: defaults.fingerLockEnabled,
            minDetectionConfidence = prefs[KEY_MIN_DETECTION] ?: defaults.minDetectionConfidence,
            minPresenceConfidence = prefs[KEY_MIN_PRESENCE] ?: defaults.minPresenceConfidence,
            minTrackingConfidence = prefs[KEY_MIN_TRACKING] ?: defaults.minTrackingConfidence,
            trackingSensitivity = prefs[KEY_SENSITIVITY] ?: defaults.trackingSensitivity,
            smoothingFactor = prefs[KEY_SMOOTHING] ?: defaults.smoothingFactor,
            pointerSpeed = prefs[KEY_POINTER_SPEED] ?: defaults.pointerSpeed,
            deadZoneRadius = prefs[KEY_DEAD_ZONE] ?: defaults.deadZoneRadius,
            maxTrackingDistanceScore = prefs[KEY_MAX_DIST] ?: defaults.maxTrackingDistanceScore,
            edgeLeft = prefs[KEY_EDGE_LEFT] ?: defaults.edgeLeft,
            edgeRight = prefs[KEY_EDGE_RIGHT] ?: defaults.edgeRight,
            edgeTop = prefs[KEY_EDGE_TOP] ?: defaults.edgeTop,
            edgeBottom = prefs[KEY_EDGE_BOTTOM] ?: defaults.edgeBottom,
            calibrationMode = false,
            performanceProfile = enumOrDefault(prefs[KEY_PERF_PROFILE], defaults.performanceProfile),
            volumeStream = enumOrDefault(prefs[KEY_VOL_STREAM], defaults.volumeStream),
            volumeSensitivity = prefs[KEY_VOL_SENSITIVITY] ?: defaults.volumeSensitivity,
            continuousVolumeEnabled = prefs[KEY_CONT_VOLUME] ?: defaults.continuousVolumeEnabled,
            gestureCooldownMs = prefs[KEY_COOLDOWN] ?: defaults.gestureCooldownMs,
            debounceFrames = prefs[KEY_DEBOUNCE] ?: defaults.debounceFrames,
            minGestureHoldMs = prefs[KEY_MIN_HOLD] ?: defaults.minGestureHoldMs,
            maxGestureHoldMs = prefs[KEY_MAX_HOLD] ?: defaults.maxGestureHoldMs,
            confirmClearRecentApps = prefs[KEY_CONFIRM_CLEAR] ?: defaults.confirmClearRecentApps,
            gestureMappings = mappings
        )
    }

    private fun encodeSettings(prefs: androidx.datastore.preferences.core.MutablePreferences, s: ControllerSettings) {
        prefs[KEY_FINGER_MODE] = s.fingerSelectionMode.name
        prefs[KEY_SELECTED_FINGER] = s.selectedFinger.name
        prefs[KEY_HAND_PREF] = s.handPreference.name
        prefs[KEY_FRONT_CAMERA] = s.useFrontCamera
        prefs[KEY_FINGER_LOCK] = s.fingerLockEnabled
        prefs[KEY_MIN_DETECTION] = s.minDetectionConfidence
        prefs[KEY_MIN_PRESENCE] = s.minPresenceConfidence
        prefs[KEY_MIN_TRACKING] = s.minTrackingConfidence
        prefs[KEY_SENSITIVITY] = s.trackingSensitivity
        prefs[KEY_SMOOTHING] = s.smoothingFactor
        prefs[KEY_POINTER_SPEED] = s.pointerSpeed
        prefs[KEY_DEAD_ZONE] = s.deadZoneRadius
        prefs[KEY_MAX_DIST] = s.maxTrackingDistanceScore
        prefs[KEY_EDGE_LEFT] = s.edgeLeft
        prefs[KEY_EDGE_RIGHT] = s.edgeRight
        prefs[KEY_EDGE_TOP] = s.edgeTop
        prefs[KEY_EDGE_BOTTOM] = s.edgeBottom
        prefs[KEY_PERF_PROFILE] = s.performanceProfile.name
        prefs[KEY_VOL_STREAM] = s.volumeStream.name
        prefs[KEY_VOL_SENSITIVITY] = s.volumeSensitivity
        prefs[KEY_CONT_VOLUME] = s.continuousVolumeEnabled
        prefs[KEY_COOLDOWN] = s.gestureCooldownMs
        prefs[KEY_DEBOUNCE] = s.debounceFrames
        prefs[KEY_MIN_HOLD] = s.minGestureHoldMs
        prefs[KEY_MAX_HOLD] = s.maxGestureHoldMs
        prefs[KEY_CONFIRM_CLEAR] = s.confirmClearRecentApps
        s.gestureMappings.forEach { (gesture, action) ->
            prefs[stringPreferencesKey("map_${gesture.name}")] = action.name
        }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, fallback: T): T {
        if (raw == null) return fallback
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
    }

    companion object {
        private val KEY_FINGER_MODE = stringPreferencesKey("finger_mode")
        private val KEY_SELECTED_FINGER = stringPreferencesKey("selected_finger")
        private val KEY_HAND_PREF = stringPreferencesKey("hand_pref")
        private val KEY_FRONT_CAMERA = booleanPreferencesKey("front_camera")
        private val KEY_FINGER_LOCK = booleanPreferencesKey("finger_lock")
        private val KEY_MIN_DETECTION = floatPreferencesKey("min_detection")
        private val KEY_MIN_PRESENCE = floatPreferencesKey("min_presence")
        private val KEY_MIN_TRACKING = floatPreferencesKey("min_tracking")
        private val KEY_SENSITIVITY = floatPreferencesKey("tracking_sensitivity")
        private val KEY_SMOOTHING = floatPreferencesKey("smoothing_factor")
        private val KEY_POINTER_SPEED = floatPreferencesKey("pointer_speed")
        private val KEY_DEAD_ZONE = floatPreferencesKey("dead_zone")
        private val KEY_MAX_DIST = floatPreferencesKey("max_dist")
        private val KEY_EDGE_LEFT = floatPreferencesKey("edge_left")
        private val KEY_EDGE_RIGHT = floatPreferencesKey("edge_right")
        private val KEY_EDGE_TOP = floatPreferencesKey("edge_top")
        private val KEY_EDGE_BOTTOM = floatPreferencesKey("edge_bottom")
        private val KEY_PERF_PROFILE = stringPreferencesKey("perf_profile")
        private val KEY_VOL_STREAM = stringPreferencesKey("vol_stream")
        private val KEY_VOL_SENSITIVITY = floatPreferencesKey("vol_sensitivity")
        private val KEY_CONT_VOLUME = booleanPreferencesKey("cont_volume")
        private val KEY_COOLDOWN = longPreferencesKey("cooldown_ms")
        private val KEY_DEBOUNCE = intPreferencesKey("debounce_frames")
        private val KEY_MIN_HOLD = longPreferencesKey("min_hold_ms")
        private val KEY_MAX_HOLD = longPreferencesKey("max_hold_ms")
        private val KEY_CONFIRM_CLEAR = booleanPreferencesKey("confirm_clear_recent")
    }
}

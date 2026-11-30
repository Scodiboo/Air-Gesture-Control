package com.example.airgesture.model

enum class FingerType(val landmarkIndex: Int, val label: String) {
    THUMB(4, "Thumb"),
    INDEX(8, "Index"),
    MIDDLE(12, "Middle"),
    RING(16, "Ring"),
    PINKY(20, "Pinky")
}

enum class FingerSelectionMode(val label: String) {
    AUTO("Auto"),
    MANUAL("Manual")
}

enum class HandPreference(val label: String) {
    ANY("Any Hand"),
    LEFT("Left Hand"),
    RIGHT("Right Hand")
}

enum class HandGestureType(val label: String, val description: String) {
    OPEN_PALM("Open Palm", "All 5 fingers extended"),
    INDEX_POINTING("Index Pointing", "Only index finger extended"),
    PINCH("Thumb-Index Pinch", "Quick pinch and release"),
    DOUBLE_PINCH("Double Pinch", "Two quick pinches"),
    HOLD_PINCH("Hold Pinch", "Pinch held steadily"),
    TWO_FINGER_SWIPE_UP("Two-Finger Swipe Up", "Index + middle moving up"),
    TWO_FINGER_SWIPE_DOWN("Two-Finger Swipe Down", "Index + middle moving down"),
    SWIPE_LEFT("Swipe Left", "Hand/fingers swiping left"),
    SWIPE_RIGHT("Swipe Right", "Hand/fingers swiping right"),
    FIST("Closed Fist", "All fingers curled"),
    VICTORY("Victory Sign", "Index + middle spread in V"),
    THUMB_UP("Thumb Up", "Thumb pointing up, others curled"),
    THUMB_DOWN("Thumb Down", "Thumb pointing down, others curled")
}

enum class GestureAction(val label: String) {
    ACTIVATE_TRACKING("Activate Tracking"),
    PAUSE_TRACKING("Pause Tracking"),
    MOVE_POINTER("Move Pointer"),
    TAP("Single Tap"),
    DOUBLE_TAP("Double Tap"),
    LONG_PRESS("Long Press"),
    SCROLL_UP("Scroll Up"),
    SCROLL_DOWN("Scroll Down"),
    SWIPE_LEFT("Swipe Left"),
    SWIPE_RIGHT("Swipe Right"),
    BACK("Back Navigation"),
    HOME("Home Navigation"),
    OPEN_RECENT_APPS("Open Recent Apps"),
    SELECT_RECENT_APP("Select Recent App"),
    CLEAR_RECENT_APPS("Clear Recent Apps"),
    VOLUME_UP("Increase Volume"),
    VOLUME_DOWN("Decrease Volume"),
    VOLUME_MUTE_TOGGLE("Mute / Unmute"),
    ENTER_VOLUME_MODE("Continuous Volume Mode"),
    NONE("Disabled")
}

enum class PerformanceProfile(val label: String) {
    AUTO("Auto"),
    LOW_POWER("Low Power"),
    BALANCED("Balanced"),
    HIGH_PERFORMANCE("High Performance")
}

data class ResolvedPerformanceConfig(
    val profile: PerformanceProfile,
    val targetWidth: Int,
    val targetHeight: Int,
    val minFrameIntervalMs: Long,
    val useGpuDelegate: Boolean,
    val minimalOverlay: Boolean
)

enum class VolumeStreamType(val label: String) {
    MEDIA("Media"),
    RINGTONE("Ringtone")
}

enum class TrackingEngineStatus(val label: String) {
    STOPPED("Stopped"),
    STARTING("Starting"),
    TRACKING("Tracking"),
    PAUSED("Paused"),
    CAMERA_INTERRUPTED("Camera In Use Elsewhere"),
    ERROR("Error")
}

data class LandmarkPoint(
    val x: Float,
    val y: Float,
    val z: Float
)

data class TrackedHand(
    val handLabel: String,
    val score: Float,
    val landmarks: List<LandmarkPoint>,
    val palmSize: Float
)

data class VolumeIndicatorState(
    val visible: Boolean = false,
    val currentLevel: Int = 0,
    val maxLevel: Int = 15,
    val isMuted: Boolean = false,
    val streamLabel: String = "Media",
    val note: String? = null,
    val timestampMs: Long = 0L
)

data class TrackingUiState(
    val engineStatus: TrackingEngineStatus = TrackingEngineStatus.STOPPED,
    val isServiceRunning: Boolean = false,
    val handDetected: Boolean = false,
    val detectedHandCount: Int = 0,
    val activeHandLabel: String = "--",
    val activeFinger: FingerType = FingerType.INDEX,
    val pointerX: Float = 0.5f,
    val pointerY: Float = 0.5f,
    val pointerVisible: Boolean = false,
    val confidence: Float = 0f,
    val fps: Float = 0f,
    val inferenceLatencyMs: Long = 0L,
    val lastGesture: String = "None",
    val lastAction: String = "None",
    val volumeModeActive: Boolean = false,
    val pendingClearConfirm: Boolean = false,
    val overlayLandmarks: List<LandmarkPoint> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val activeProfile: PerformanceProfile = PerformanceProfile.BALANCED
)

data class ControllerSettings(
    val fingerSelectionMode: FingerSelectionMode = FingerSelectionMode.AUTO,
    val selectedFinger: FingerType = FingerType.INDEX,
    val handPreference: HandPreference = HandPreference.ANY,
    val useFrontCamera: Boolean = true,
    val fingerLockEnabled: Boolean = true,
    val minDetectionConfidence: Float = 0.60f,
    val minPresenceConfidence: Float = 0.60f,
    val minTrackingConfidence: Float = 0.60f,
    val trackingSensitivity: Float = 1.15f,
    val smoothingFactor: Float = 0.35f,
    val pointerSpeed: Float = 1.25f,
    val deadZoneRadius: Float = 0.006f,
    val maxTrackingDistanceScore: Float = 0.06f,
    val edgeLeft: Float = 0.12f,
    val edgeRight: Float = 0.88f,
    val edgeTop: Float = 0.14f,
    val edgeBottom: Float = 0.86f,
    val calibrationMode: Boolean = false,
    val performanceProfile: PerformanceProfile = PerformanceProfile.AUTO,
    val volumeStream: VolumeStreamType = VolumeStreamType.MEDIA,
    val volumeSensitivity: Float = 1.0f,
    val continuousVolumeEnabled: Boolean = true,
    val gestureCooldownMs: Long = 450L,
    val debounceFrames: Int = 3,
    val minGestureHoldMs: Long = 120L,
    val maxGestureHoldMs: Long = 2200L,
    val confirmClearRecentApps: Boolean = true,
    val gestureMappings: Map<HandGestureType, GestureAction> = defaultGestureMappings()
) {
    companion object {
        fun defaultGestureMappings(): Map<HandGestureType, GestureAction> = mapOf(
            HandGestureType.OPEN_PALM to GestureAction.ACTIVATE_TRACKING,
            HandGestureType.INDEX_POINTING to GestureAction.MOVE_POINTER,
            HandGestureType.PINCH to GestureAction.TAP,
            HandGestureType.DOUBLE_PINCH to GestureAction.DOUBLE_TAP,
            HandGestureType.HOLD_PINCH to GestureAction.LONG_PRESS,
            HandGestureType.TWO_FINGER_SWIPE_UP to GestureAction.SCROLL_UP,
            HandGestureType.TWO_FINGER_SWIPE_DOWN to GestureAction.SCROLL_DOWN,
            HandGestureType.SWIPE_LEFT to GestureAction.SWIPE_LEFT,
            HandGestureType.SWIPE_RIGHT to GestureAction.SWIPE_RIGHT,
            HandGestureType.FIST to GestureAction.PAUSE_TRACKING,
            HandGestureType.VICTORY to GestureAction.OPEN_RECENT_APPS,
            HandGestureType.THUMB_UP to GestureAction.VOLUME_UP,
            HandGestureType.THUMB_DOWN to GestureAction.VOLUME_DOWN
        )
    }
}

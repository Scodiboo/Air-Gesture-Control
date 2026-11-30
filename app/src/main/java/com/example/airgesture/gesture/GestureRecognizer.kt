package com.example.airgesture.gesture

import com.example.airgesture.model.ControllerSettings
import com.example.airgesture.model.FingerType
import com.example.airgesture.model.GestureAction
import com.example.airgesture.model.HandGestureType
import com.example.airgesture.model.LandmarkPoint
import com.example.airgesture.model.TrackedHand
import com.example.airgesture.tracking.FingerTracker
import kotlin.math.abs
import kotlin.math.hypot

data class GestureRecognitionOutput(
    val detectedPose: HandGestureType?,
    val triggeredGesture: HandGestureType?,
    val triggeredAction: GestureAction?,
    val isTrackingPaused: Boolean,
    val volumeModeActive: Boolean,
    val continuousVolumeDeltaY: Float,
    val pendingClearConfirm: Boolean
)

/**
 * Geometric + temporal hand gesture classifier with debouncing, min/max hold durations,
 * cooldowns, pinch vs double-pinch vs hold-pinch disambiguation, and continuous volume drag.
 */
class GestureRecognizer {

    private var paused = false
    private var volumeModeActive = false
    private var pendingClearConfirm = false
    private var pendingClearTimestampMs = 0L

    // Static pose debounce tracking
    private var candidatePose: HandGestureType? = null
    private var candidateFrameCount = 0
    private var candidateStartMs = 0L
    private var staticPoseFiredForHold = false

    // Pinch state machine (disambiguates PINCH vs DOUBLE_PINCH vs HOLD_PINCH)
    private var pinchActive = false
    private var pinchStartMs = 0L
    private var holdPinchFired = false
    private var waitingSecondPinch = false
    private var firstPinchReleaseMs = 0L
    private var lastPinchAnchorY = 0f

    // Swipe trajectory tracking
    private var swipeOriginX = 0f
    private var swipeOriginY = 0f
    private var swipeOriginMs = 0L
    private var swipeOriginInitialized = false

    // Global cooldown per gesture
    private var lastActionTimeMs = 0L
    private var lastActionType: GestureAction? = null

    fun isPaused(): Boolean = paused

    fun setPaused(value: Boolean) {
        paused = value
        if (paused) {
            volumeModeActive = false
            pinchActive = false
            waitingSecondPinch = false
            swipeOriginInitialized = false
        }
    }

    fun reset() {
        candidatePose = null
        candidateFrameCount = 0
        candidateStartMs = 0L
        staticPoseFiredForHold = false
        pinchActive = false
        holdPinchFired = false
        waitingSecondPinch = false
        swipeOriginInitialized = false
        volumeModeActive = false
        pendingClearConfirm = false
    }

    fun onHandLost() {
        candidatePose = null
        candidateFrameCount = 0
        staticPoseFiredForHold = false
        pinchActive = false
        holdPinchFired = false
        swipeOriginInitialized = false
        volumeModeActive = false
    }

    fun process(
        hand: TrackedHand?,
        nowMs: Long,
        settings: ControllerSettings
    ): GestureRecognitionOutput {
        if (pendingClearConfirm && (nowMs - pendingClearTimestampMs > CLEAR_CONFIRM_TIMEOUT_MS)) {
            pendingClearConfirm = false
        }

        if (hand == null || hand.landmarks.size < 21) {
            onHandLost()
            return GestureRecognitionOutput(
                detectedPose = null,
                triggeredGesture = null,
                triggeredAction = null,
                isTrackingPaused = paused,
                volumeModeActive = false,
                continuousVolumeDeltaY = 0f,
                pendingClearConfirm = pendingClearConfirm
            )
        }

        val lm = hand.landmarks
        val palm = hand.palmSize.coerceAtLeast(0.03f)

        // Expire pending single-pinch tap if double-pinch window elapsed without second pinch.
        if (waitingSecondPinch && !pinchActive && (nowMs - firstPinchReleaseMs) > DOUBLE_PINCH_WINDOW_MS) {
            waitingSecondPinch = false
            val action = resolveMappedAction(HandGestureType.PINCH, settings)
            if (canTrigger(action, nowMs, settings)) {
                return emitAction(HandGestureType.PINCH, HandGestureType.PINCH, action, nowMs, settings)
            }
        }

        // Classify finger states up front so closed fist never false-triggers a pinch.
        val thumbExt = FingerTracker.isFingerExtended(lm, FingerType.THUMB)
        val indexExt = FingerTracker.isFingerExtended(lm, FingerType.INDEX)
        val middleExt = FingerTracker.isFingerExtended(lm, FingerType.MIDDLE)
        val ringExt = FingerTracker.isFingerExtended(lm, FingerType.RING)
        val pinkyExt = FingerTracker.isFingerExtended(lm, FingerType.PINKY)

        // 1. Check thumb-index pinch geometry (scale-invariant relative to palmSize)
        val thumbTip = lm[4]
        val indexTip = lm[8]
        val indexTipDist = hypot(indexTip.x - lm[0].x, indexTip.y - lm[0].y)
        val indexMcpDist = hypot(lm[5].x - lm[0].x, lm[5].y - lm[0].y)
        val notClosedFist = middleExt || ringExt || pinkyExt || indexTipDist > indexMcpDist * 1.15f

        val pinchRatio = hypot(thumbTip.x - indexTip.x, thumbTip.y - indexTip.y) / palm
        val isPinchingNow = notClosedFist && if (pinchActive) {
            pinchRatio < PINCH_RELEASE_RATIO
        } else {
            pinchRatio < PINCH_ENGAGE_RATIO
        }

        if (isPinchingNow) {
            if (!pinchActive) {
                pinchActive = true
                pinchStartMs = nowMs
                holdPinchFired = false
                lastPinchAnchorY = indexTip.y
                swipeOriginInitialized = false
            } else {
                val holdMs = nowMs - pinchStartMs
                if (!paused && settings.continuousVolumeEnabled && volumeModeActive) {
                    val deltaY = indexTip.y - lastPinchAnchorY
                    lastPinchAnchorY = indexTip.y
                    return GestureRecognitionOutput(
                        detectedPose = HandGestureType.HOLD_PINCH,
                        triggeredGesture = null,
                        triggeredAction = null,
                        isTrackingPaused = false,
                        volumeModeActive = true,
                        continuousVolumeDeltaY = deltaY,
                        pendingClearConfirm = pendingClearConfirm
                    )
                }

                if (!paused && !holdPinchFired && holdMs >= HOLD_PINCH_THRESHOLD_MS && holdMs <= settings.maxGestureHoldMs) {
                    holdPinchFired = true
                    waitingSecondPinch = false
                    val mapped = resolveMappedAction(HandGestureType.HOLD_PINCH, settings)
                    if (mapped == GestureAction.ENTER_VOLUME_MODE && settings.continuousVolumeEnabled) {
                        volumeModeActive = true
                        lastPinchAnchorY = indexTip.y
                        return GestureRecognitionOutput(
                            detectedPose = HandGestureType.HOLD_PINCH,
                            triggeredGesture = HandGestureType.HOLD_PINCH,
                            triggeredAction = mapped,
                            isTrackingPaused = false,
                            volumeModeActive = true,
                            continuousVolumeDeltaY = 0f,
                            pendingClearConfirm = pendingClearConfirm
                        )
                    } else if (canTrigger(mapped, nowMs, settings)) {
                        return emitAction(HandGestureType.HOLD_PINCH, HandGestureType.HOLD_PINCH, mapped, nowMs, settings)
                    }
                }
            }
            return GestureRecognitionOutput(
                detectedPose = if (holdPinchFired) HandGestureType.HOLD_PINCH else HandGestureType.PINCH,
                triggeredGesture = null,
                triggeredAction = null,
                isTrackingPaused = paused,
                volumeModeActive = volumeModeActive,
                continuousVolumeDeltaY = 0f,
                pendingClearConfirm = pendingClearConfirm
            )
        } else if (pinchActive) {
            // Pinch released
            val heldMs = nowMs - pinchStartMs
            pinchActive = false
            if (volumeModeActive) {
                volumeModeActive = false
                return GestureRecognitionOutput(
                    detectedPose = null,
                    triggeredGesture = null,
                    triggeredAction = null,
                    isTrackingPaused = paused,
                    volumeModeActive = false,
                    continuousVolumeDeltaY = 0f,
                    pendingClearConfirm = pendingClearConfirm
                )
            }
            if (!paused && !holdPinchFired && heldMs in 35L..HOLD_PINCH_THRESHOLD_MS) {
                if (waitingSecondPinch && (nowMs - firstPinchReleaseMs) <= DOUBLE_PINCH_WINDOW_MS) {
                    waitingSecondPinch = false
                    val doubleAction = resolveMappedAction(HandGestureType.DOUBLE_PINCH, settings)
                    if (canTrigger(doubleAction, nowMs, settings)) {
                        return emitAction(HandGestureType.DOUBLE_PINCH, HandGestureType.DOUBLE_PINCH, doubleAction, nowMs, settings)
                    }
                } else {
                    val doubleMapped = resolveMappedAction(HandGestureType.DOUBLE_PINCH, settings)
                    if (doubleMapped == GestureAction.NONE) {
                        val singleAction = resolveMappedAction(HandGestureType.PINCH, settings)
                        if (canTrigger(singleAction, nowMs, settings)) {
                            return emitAction(HandGestureType.PINCH, HandGestureType.PINCH, singleAction, nowMs, settings)
                        }
                    } else {
                        waitingSecondPinch = true
                        firstPinchReleaseMs = nowMs
                    }
                }
            }
        }

        // 2. Detect directional swipes when index + middle extended (two-finger swipe)
        if (!paused && indexExt && middleExt && !ringExt && !pinkyExt) {
            val midX = (lm[8].x + lm[12].x) * 0.5f
            val midY = (lm[8].y + lm[12].y) * 0.5f
            if (!swipeOriginInitialized) {
                swipeOriginX = midX
                swipeOriginY = midY
                swipeOriginMs = nowMs
                swipeOriginInitialized = true
            } else {
                val dt = nowMs - swipeOriginMs
                val dx = midX - swipeOriginX
                val dy = midY - swipeOriginY
                val threshold = (0.14f / settings.trackingSensitivity.coerceIn(0.5f, 2.2f)).coerceIn(0.06f, 0.24f)
                if (dt in 70L..480L) {
                    val swipeGesture = when {
                        abs(dy) > abs(dx) * 1.3f && dy < -threshold -> HandGestureType.TWO_FINGER_SWIPE_UP
                        abs(dy) > abs(dx) * 1.3f && dy > threshold -> HandGestureType.TWO_FINGER_SWIPE_DOWN
                        abs(dx) > abs(dy) * 1.3f && dx < -threshold -> HandGestureType.SWIPE_LEFT
                        abs(dx) > abs(dy) * 1.3f && dx > threshold -> HandGestureType.SWIPE_RIGHT
                        else -> null
                    }
                    if (swipeGesture != null) {
                        swipeOriginInitialized = false
                        val action = resolveMappedAction(swipeGesture, settings)
                        if (canTrigger(action, nowMs, settings)) {
                            return emitAction(swipeGesture, swipeGesture, action, nowMs, settings)
                        }
                    }
                } else if (dt > 480L) {
                    swipeOriginX = midX
                    swipeOriginY = midY
                    swipeOriginMs = nowMs
                }
            }
        } else {
            swipeOriginInitialized = false
        }

        // 4. Static pose classification
        val pose = classifyStaticPose(lm, palm, thumbExt, indexExt, middleExt, ringExt, pinkyExt)

        // If paused, only Open Palm (or mapped ACTIVATE_TRACKING gesture) can wake tracking.
        if (paused) {
            val wakeAction = pose?.let { resolveMappedAction(it, settings) }
            if (pose != null && wakeAction == GestureAction.ACTIVATE_TRACKING) {
                return handleStaticPoseDebounce(pose, wakeAction, nowMs, settings)
            }
            candidatePose = pose
            return GestureRecognitionOutput(
                detectedPose = pose,
                triggeredGesture = null,
                triggeredAction = null,
                isTrackingPaused = true,
                volumeModeActive = false,
                continuousVolumeDeltaY = 0f,
                pendingClearConfirm = pendingClearConfirm
            )
        }

        if (pose == null || pose == HandGestureType.INDEX_POINTING) {
            candidatePose = pose
            candidateFrameCount = 0
            staticPoseFiredForHold = false
            return GestureRecognitionOutput(
                detectedPose = pose,
                triggeredGesture = null,
                triggeredAction = null,
                isTrackingPaused = false,
                volumeModeActive = false,
                continuousVolumeDeltaY = 0f,
                pendingClearConfirm = pendingClearConfirm
            )
        }

        val mappedAction = resolveMappedAction(pose, settings)
        return handleStaticPoseDebounce(pose, mappedAction, nowMs, settings)
    }

    private fun handleStaticPoseDebounce(
        pose: HandGestureType,
        action: GestureAction,
        nowMs: Long,
        settings: ControllerSettings
    ): GestureRecognitionOutput {
        if (candidatePose != pose) {
            candidatePose = pose
            candidateFrameCount = 1
            candidateStartMs = nowMs
            staticPoseFiredForHold = false
            return GestureRecognitionOutput(
                detectedPose = pose,
                triggeredGesture = null,
                triggeredAction = null,
                isTrackingPaused = paused,
                volumeModeActive = false,
                continuousVolumeDeltaY = 0f,
                pendingClearConfirm = pendingClearConfirm
            )
        }

        candidateFrameCount++
        val heldMs = nowMs - candidateStartMs

        // Repeat thumb up/down gently while held, otherwise fire once per hold.
        val isRepeatableVolume = action == GestureAction.VOLUME_UP || action == GestureAction.VOLUME_DOWN
        val readyByHold = candidateFrameCount >= settings.debounceFrames &&
            heldMs >= settings.minGestureHoldMs &&
            heldMs <= settings.maxGestureHoldMs

        if (readyByHold && (!staticPoseFiredForHold || isRepeatableVolume) && canTrigger(action, nowMs, settings)) {
            staticPoseFiredForHold = true
            return emitAction(pose, pose, action, nowMs, settings)
        }

        return GestureRecognitionOutput(
            detectedPose = pose,
            triggeredGesture = null,
            triggeredAction = null,
            isTrackingPaused = paused,
            volumeModeActive = false,
            continuousVolumeDeltaY = 0f,
            pendingClearConfirm = pendingClearConfirm
        )
    }

    private fun classifyStaticPose(
        lm: List<LandmarkPoint>,
        palm: Float,
        thumbExt: Boolean,
        indexExt: Boolean,
        middleExt: Boolean,
        ringExt: Boolean,
        pinkyExt: Boolean
    ): HandGestureType? {
        if (thumbExt && indexExt && middleExt && ringExt && pinkyExt) {
            return HandGestureType.OPEN_PALM
        }
        if (!thumbExt && !indexExt && !middleExt && !ringExt && !pinkyExt) {
            return HandGestureType.FIST
        }
        if (indexExt && !middleExt && !ringExt && !pinkyExt) {
            return HandGestureType.INDEX_POINTING
        }
        if (indexExt && middleExt && !ringExt && !pinkyExt) {
            val spread = hypot(lm[8].x - lm[12].x, lm[8].y - lm[12].y) / palm
            if (spread > 0.28f) {
                return HandGestureType.VICTORY
            }
        }
        if (thumbExt && !indexExt && !middleExt && !ringExt && !pinkyExt) {
            val thumbTip = lm[4]
            val thumbMcp = lm[2]
            val dy = thumbTip.y - thumbMcp.y
            if (dy < -palm * 0.25f) return HandGestureType.THUMB_UP
            if (dy > palm * 0.25f) return HandGestureType.THUMB_DOWN
        }
        return null
    }

    private fun resolveMappedAction(gesture: HandGestureType, settings: ControllerSettings): GestureAction {
        return settings.gestureMappings[gesture] ?: GestureAction.NONE
    }

    private fun canTrigger(action: GestureAction, nowMs: Long, settings: ControllerSettings): Boolean {
        if (action == GestureAction.NONE || action == GestureAction.MOVE_POINTER) return false
        val cooldown = if (action == GestureAction.VOLUME_UP || action == GestureAction.VOLUME_DOWN) {
            (settings.gestureCooldownMs / 2L).coerceAtLeast(180L)
        } else {
            settings.gestureCooldownMs
        }
        if (lastActionType == action && (nowMs - lastActionTimeMs) < cooldown) {
            return false
        }
        return (nowMs - lastActionTimeMs) >= (cooldown * 0.6f).toLong()
    }

    private fun emitAction(
        pose: HandGestureType,
        triggeredGesture: HandGestureType,
        action: GestureAction,
        nowMs: Long,
        settings: ControllerSettings
    ): GestureRecognitionOutput {
        lastActionTimeMs = nowMs
        lastActionType = action

        when (action) {
            GestureAction.PAUSE_TRACKING -> paused = true
            GestureAction.ACTIVATE_TRACKING -> paused = false
            GestureAction.CLEAR_RECENT_APPS -> {
                if (settings.confirmClearRecentApps && !pendingClearConfirm) {
                    pendingClearConfirm = true
                    pendingClearTimestampMs = nowMs
                    return GestureRecognitionOutput(
                        detectedPose = pose,
                        triggeredGesture = triggeredGesture,
                        triggeredAction = null,
                        isTrackingPaused = paused,
                        volumeModeActive = volumeModeActive,
                        continuousVolumeDeltaY = 0f,
                        pendingClearConfirm = true
                    )
                }
                pendingClearConfirm = false
            }
            else -> {}
        }

        return GestureRecognitionOutput(
            detectedPose = pose,
            triggeredGesture = triggeredGesture,
            triggeredAction = action,
            isTrackingPaused = paused,
            volumeModeActive = volumeModeActive,
            continuousVolumeDeltaY = 0f,
            pendingClearConfirm = pendingClearConfirm
        )
    }

    companion object {
        private const val PINCH_ENGAGE_RATIO = 0.28f
        private const val PINCH_RELEASE_RATIO = 0.38f
        private const val HOLD_PINCH_THRESHOLD_MS = 520L
        private const val DOUBLE_PINCH_WINDOW_MS = 380L
        private const val CLEAR_CONFIRM_TIMEOUT_MS = 5000L
    }
}

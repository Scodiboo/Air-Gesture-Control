package com.example.airgesture.tracking

import com.example.airgesture.model.ControllerSettings
import com.example.airgesture.model.FingerSelectionMode
import com.example.airgesture.model.FingerType
import com.example.airgesture.model.HandPreference
import com.example.airgesture.model.LandmarkPoint
import com.example.airgesture.model.TrackedHand
import kotlin.math.hypot

data class FingerSelectionResult(
    val hand: TrackedHand?,
    val activeFinger: FingerType,
    val fingertip: LandmarkPoint?,
    val reacquired: Boolean,
    val trackingLostReset: Boolean
)

/**
 * Maintains consistent hand identity across up to 2 detected hands and locks onto the selected
 * fingertip so the pointer never jumps unpredictably between hands or fingers.
 */
class FingerTracker {

    private var lockedHandLabel: String? = null
    private var lastCentroidX: Float = 0.5f
    private var lastCentroidY: Float = 0.5f
    private var hasLastCentroid = false
    private var lastSeenMs = 0L
    private var lockedAutoFinger: FingerType = FingerType.INDEX
    private var lastAutoSwitchMs = 0L

    fun reset() {
        lockedHandLabel = null
        hasLastCentroid = false
        lastSeenMs = 0L
        lockedAutoFinger = FingerType.INDEX
        lastAutoSwitchMs = 0L
    }

    fun selectHandAndFinger(
        hands: List<TrackedHand>,
        nowMs: Long,
        settings: ControllerSettings
    ): FingerSelectionResult {
        val filtered = hands.filter { hand ->
            hand.landmarks.size >= 21 &&
                hand.palmSize >= settings.maxTrackingDistanceScore &&
                matchesPreference(hand.handLabel, settings.handPreference)
        }

        if (filtered.isEmpty()) {
            val elapsedSinceSeen = if (lastSeenMs == 0L) Long.MAX_VALUE else (nowMs - lastSeenMs)
            val shouldReset = elapsedSinceSeen > REACQUIRE_WINDOW_MS
            if (shouldReset) {
                hasLastCentroid = false
                lockedHandLabel = null
            }
            return FingerSelectionResult(
                hand = null,
                activeFinger = resolveCurrentFinger(settings),
                fingertip = null,
                reacquired = false,
                trackingLostReset = shouldReset
            )
        }

        val wasTemporarilyLost = !hasLastCentroid || (nowMs - lastSeenMs > 150L)

        // Pick closest hand to previous tracked centroid (or matching locked handedness) to prevent jumping.
        val chosenHand = if (hasLastCentroid && filtered.size > 1) {
            filtered.minByOrNull { hand ->
                val wrist = hand.landmarks[0]
                val midMcp = hand.landmarks[9]
                val cx = (wrist.x + midMcp.x) * 0.5f
                val cy = (wrist.y + midMcp.y) * 0.5f
                val distPenalty = hypot(cx - lastCentroidX, cy - lastCentroidY)
                val labelPenalty = if (lockedHandLabel != null && !hand.handLabel.equals(lockedHandLabel, true)) 0.20f else 0f
                distPenalty + labelPenalty
            }!!
        } else if (lockedHandLabel != null && filtered.size > 1) {
            filtered.firstOrNull { it.handLabel.equals(lockedHandLabel, true) } ?: filtered.maxByOrNull { it.score }!!
        } else {
            filtered.maxByOrNull { it.score }!!
        }

        val wrist = chosenHand.landmarks[0]
        val midMcp = chosenHand.landmarks[9]
        lastCentroidX = (wrist.x + midMcp.x) * 0.5f
        lastCentroidY = (wrist.y + midMcp.y) * 0.5f
        hasLastCentroid = true
        lockedHandLabel = chosenHand.handLabel
        lastSeenMs = nowMs

        val activeFinger = when (settings.fingerSelectionMode) {
            FingerSelectionMode.MANUAL -> settings.selectedFinger
            FingerSelectionMode.AUTO -> selectAutoFinger(chosenHand, nowMs, settings.fingerLockEnabled)
        }

        val fingertip = chosenHand.landmarks.getOrNull(activeFinger.landmarkIndex)
        return FingerSelectionResult(
            hand = chosenHand,
            activeFinger = activeFinger,
            fingertip = fingertip,
            reacquired = wasTemporarilyLost,
            trackingLostReset = false
        )
    }

    private fun resolveCurrentFinger(settings: ControllerSettings): FingerType {
        return if (settings.fingerSelectionMode == FingerSelectionMode.MANUAL) {
            settings.selectedFinger
        } else {
            lockedAutoFinger
        }
    }

    private fun selectAutoFinger(hand: TrackedHand, nowMs: Long, lockEnabled: Boolean): FingerType {
        val indexExt = isFingerExtended(hand.landmarks, FingerType.INDEX)
        if (indexExt) {
            lockedAutoFinger = FingerType.INDEX
            lastAutoSwitchMs = nowMs
            return FingerType.INDEX
        }

        // If finger lock is enabled, hold the locked finger unless another finger is cleanly solo-extended for >350ms.
        if (lockEnabled && (nowMs - lastAutoSwitchMs) < 350L) {
            return lockedAutoFinger
        }

        val candidate = listOf(
            FingerType.INDEX,
            FingerType.MIDDLE,
            FingerType.RING,
            FingerType.PINKY,
            FingerType.THUMB
        ).firstOrNull { isFingerExtended(hand.landmarks, it) }

        if (candidate != null) {
            lockedAutoFinger = candidate
            lastAutoSwitchMs = nowMs
        }
        return lockedAutoFinger
    }

    private fun matchesPreference(label: String, preference: HandPreference): Boolean {
        return when (preference) {
            HandPreference.ANY -> true
            HandPreference.LEFT -> label.equals("Left", ignoreCase = true)
            HandPreference.RIGHT -> label.equals("Right", ignoreCase = true)
        }
    }

    companion object {
        private const val REACQUIRE_WINDOW_MS = 650L

        fun isFingerExtended(lm: List<LandmarkPoint>, finger: FingerType): Boolean {
            if (lm.size < 21) return false
            val wrist = lm[0]
            return when (finger) {
                FingerType.THUMB -> {
                    val mcp = lm[2]
                    val ip = lm[3]
                    val tip = lm[4]
                    val pinkyMcp = lm[17]
                    hypot(tip.x - pinkyMcp.x, tip.y - pinkyMcp.y) >
                        hypot(ip.x - pinkyMcp.x, ip.y - pinkyMcp.y) * 1.12f &&
                        hypot(tip.x - wrist.x, tip.y - wrist.y) >
                        hypot(mcp.x - wrist.x, mcp.y - wrist.y) * 1.15f
                }
                FingerType.INDEX -> isLongFingerExtended(lm, mcpIdx = 5, pipIdx = 6, tipIdx = 8)
                FingerType.MIDDLE -> isLongFingerExtended(lm, mcpIdx = 9, pipIdx = 10, tipIdx = 12)
                FingerType.RING -> isLongFingerExtended(lm, mcpIdx = 13, pipIdx = 14, tipIdx = 16)
                FingerType.PINKY -> isLongFingerExtended(lm, mcpIdx = 17, pipIdx = 18, tipIdx = 20)
            }
        }

        private fun isLongFingerExtended(
            lm: List<LandmarkPoint>,
            mcpIdx: Int,
            pipIdx: Int,
            tipIdx: Int
        ): Boolean {
            val wrist = lm[0]
            val mcp = lm[mcpIdx]
            val pip = lm[pipIdx]
            val tip = lm[tipIdx]
            val tipDist = hypot(tip.x - wrist.x, tip.y - wrist.y)
            val pipDist = hypot(pip.x - wrist.x, pip.y - wrist.y)
            val mcpDist = hypot(mcp.x - wrist.x, mcp.y - wrist.y)
            return tipDist > pipDist * 1.07f && pipDist > mcpDist * 0.95f
        }
    }
}

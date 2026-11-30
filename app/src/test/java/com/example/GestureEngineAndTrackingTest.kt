package com.example

import com.example.airgesture.gesture.GestureRecognizer
import com.example.airgesture.model.ControllerSettings
import com.example.airgesture.model.FingerSelectionMode
import com.example.airgesture.model.FingerType
import com.example.airgesture.model.GestureAction
import com.example.airgesture.model.HandGestureType
import com.example.airgesture.model.HandPreference
import com.example.airgesture.model.LandmarkPoint
import com.example.airgesture.model.TrackedHand
import com.example.airgesture.tracking.FingerTracker
import com.example.airgesture.tracking.PointerStabilizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureEngineAndTrackingTest {

    private fun makeHandLandmarks(
        wristX: Float = 0.5f,
        wristY: Float = 0.7f,
        scale: Float = 0.20f,
        thumbExt: Boolean = false,
        indexExt: Boolean = false,
        middleExt: Boolean = false,
        ringExt: Boolean = false,
        pinkyExt: Boolean = false,
        pinchIndexToThumb: Boolean = false,
        thumbDown: Boolean = false,
        indexOffsetX: Float = 0f,
        indexOffsetY: Float = 0f
    ): List<LandmarkPoint> {
        val pts = MutableList(21) { LandmarkPoint(wristX, wristY, 0f) }
        pts[0] = LandmarkPoint(wristX, wristY, 0f)

        // Thumb joints (1..4)
        pts[1] = LandmarkPoint(wristX - scale * 0.20f, wristY - scale * 0.15f, 0f)
        pts[2] = LandmarkPoint(wristX - scale * 0.32f, wristY - scale * 0.35f, 0f)
        pts[3] = LandmarkPoint(wristX - scale * 0.40f, wristY - scale * 0.50f, 0f)
        pts[4] = when {
            pinchIndexToThumb -> LandmarkPoint(wristX - scale * 0.12f + indexOffsetX, wristY - scale * 1.15f + indexOffsetY, 0f)
            thumbDown -> LandmarkPoint(wristX - scale * 0.45f, wristY + scale * 0.35f, 0f)
            thumbExt -> LandmarkPoint(wristX - scale * 0.60f, wristY - scale * 0.85f, 0f)
            else -> LandmarkPoint(wristX - scale * 0.05f, wristY - scale * 0.35f, 0f)
        }

        // Helper to set a finger chain
        fun setFinger(mcpIdx: Int, baseOffsetX: Float, extended: Boolean, dxTip: Float = 0f, dyTip: Float = 0f) {
            val mcpX = wristX + baseOffsetX * scale
            val mcpY = wristY - scale * 0.75f
            pts[mcpIdx] = LandmarkPoint(mcpX, mcpY, 0f)
            pts[mcpIdx + 1] = LandmarkPoint(mcpX, mcpY - scale * 0.30f, 0f)
            pts[mcpIdx + 2] = LandmarkPoint(mcpX, mcpY - scale * 0.55f, 0f)
            pts[mcpIdx + 3] = if (extended) {
                LandmarkPoint(mcpX + dxTip, mcpY - scale * 0.85f + dyTip, 0f)
            } else {
                LandmarkPoint(mcpX, wristY - scale * 0.50f, 0f)
            }
        }

        setFinger(5, -0.18f, indexExt || pinchIndexToThumb, indexOffsetX, indexOffsetY)
        if (pinchIndexToThumb) {
            pts[8] = LandmarkPoint(pts[4].x + 0.005f, pts[4].y + 0.005f, 0f)
        }
        setFinger(9, 0.0f, middleExt, 0f, indexOffsetY)
        setFinger(13, 0.18f, ringExt)
        setFinger(17, 0.34f, pinkyExt)
        return pts
    }

    @Test
    fun fingerTracker_filtersDistanceAndLocksManualFinger() {
        val tracker = FingerTracker()
        val settings = ControllerSettings(
            fingerSelectionMode = FingerSelectionMode.MANUAL,
            selectedFinger = FingerType.RING,
            handPreference = HandPreference.RIGHT,
            maxTrackingDistanceScore = 0.08f
        )

        val tooFarHand = TrackedHand("Right", 0.95f, makeHandLandmarks(scale = 0.04f, indexExt = true), palmSize = 0.03f)
        val wrongHand = TrackedHand("Left", 0.95f, makeHandLandmarks(scale = 0.25f, indexExt = true), palmSize = 0.19f)
        val validHand = TrackedHand("Right", 0.90f, makeHandLandmarks(scale = 0.25f, ringExt = true), palmSize = 0.19f)

        val res = tracker.selectHandAndFinger(listOf(tooFarHand, wrongHand, validHand), 1000L, settings)
        assertNotNull(res.hand)
        assertEquals("Right", res.hand?.handLabel)
        assertEquals(FingerType.RING, res.activeFinger)
        assertEquals(validHand.landmarks[FingerType.RING.landmarkIndex], res.fingertip)
    }

    @Test
    fun fingerTracker_maintainsIdentityAcrossTwoHandsAndResetsOnLoss() {
        val tracker = FingerTracker()
        val settings = ControllerSettings(handPreference = HandPreference.ANY)

        val h1 = TrackedHand("Right", 0.92f, makeHandLandmarks(wristX = 0.3f, indexExt = true), palmSize = 0.18f)
        val h2 = TrackedHand("Left", 0.85f, makeHandLandmarks(wristX = 0.8f, indexExt = true), palmSize = 0.18f)
        val first = tracker.selectHandAndFinger(listOf(h1, h2), 1000L, settings)
        assertEquals("Right", first.hand?.handLabel)

        // Even if Left has higher score now, spatial continuity keeps Right locked
        val h1Moved = TrackedHand("Right", 0.78f, makeHandLandmarks(wristX = 0.33f, indexExt = true), palmSize = 0.18f)
        val h2High = TrackedHand("Left", 0.96f, makeHandLandmarks(wristX = 0.82f, indexExt = true), palmSize = 0.18f)
        val second = tracker.selectHandAndFinger(listOf(h1Moved, h2High), 1040L, settings)
        assertEquals("Right", second.hand?.handLabel)

        // Brief loss does not reset immediately; extended loss > 650ms resets safely
        val briefLoss = tracker.selectHandAndFinger(emptyList(), 1200L, settings)
        assertNull(briefLoss.hand)
        assertFalse(briefLoss.trackingLostReset)

        val fullLoss = tracker.selectHandAndFinger(emptyList(), 2000L, settings)
        assertNull(fullLoss.hand)
        assertTrue(fullLoss.trackingLostReset)
    }

    @Test
    fun pointerStabilizer_suppressesJitterAndMapsEdges() {
        val stabilizer = PointerStabilizer()
        val settings = ControllerSettings(
            edgeLeft = 0.1f,
            edgeRight = 0.9f,
            edgeTop = 0.1f,
            edgeBottom = 0.9f,
            pointerSpeed = 1.0f,
            trackingSensitivity = 1.18f,
            deadZoneRadius = 0.01f
        )

        val (x0, y0) = stabilizer.update(0.5f, 0.5f, 1_000_000_000L, settings)
        assertEquals(0.5f, x0, 0.01f)
        assertEquals(0.5f, y0, 0.01f)

        // Tiny jitter within dead-zone should not move pointer
        val (x1, y1) = stabilizer.update(0.502f, 0.499f, 1_033_000_000L, settings)
        assertEquals(x0, x1, 0.0001f)
        assertEquals(y0, y1, 0.0001f)

        // Edge reachability
        val (xEdge, yEdge) = stabilizer.update(0.08f, 0.92f, 1_066_000_000L, settings)
        assertTrue(xEdge < x0)
        assertTrue(yEdge > y0)
    }

    @Test
    fun gestureRecognizer_recognizesPinchDoublePinchHoldPinchAndPauseWake() {
        val recognizer = GestureRecognizer()
        val settings = ControllerSettings(
            debounceFrames = 2,
            minGestureHoldMs = 50L,
            gestureCooldownMs = 200L
        )

        val pinchHand = TrackedHand("Right", 0.9f, makeHandLandmarks(pinchIndexToThumb = true), 0.18f)
        val openHand = TrackedHand("Right", 0.9f, makeHandLandmarks(thumbExt = true, indexExt = true, middleExt = true, ringExt = true, pinkyExt = true), 0.18f)
        val fistHand = TrackedHand("Right", 0.9f, makeHandLandmarks(), 0.18f)

        // Single pinch -> release -> wait past double pinch window -> TAP
        recognizer.process(pinchHand, 100L, settings)
        recognizer.process(pinchHand, 160L, settings)
        recognizer.process(openHand, 200L, settings)
        val tapOut = recognizer.process(openHand, 650L, settings)
        assertEquals(GestureAction.TAP, tapOut.triggeredAction)

        // Double pinch -> DOUBLE_TAP
        recognizer.process(pinchHand, 1000L, settings)
        recognizer.process(openHand, 1080L, settings)
        recognizer.process(pinchHand, 1180L, settings)
        val doubleTapOut = recognizer.process(openHand, 1260L, settings)
        assertEquals(GestureAction.DOUBLE_TAP, doubleTapOut.triggeredAction)

        // Hold pinch -> LONG_PRESS
        recognizer.process(pinchHand, 2000L, settings)
        val holdOut = recognizer.process(pinchHand, 2600L, settings)
        assertEquals(GestureAction.LONG_PRESS, holdOut.triggeredAction)
        recognizer.process(openHand, 2700L, settings)

        // Fist -> Pause tracking
        recognizer.process(fistHand, 3200L, settings)
        val pauseOut = recognizer.process(fistHand, 3300L, settings)
        assertEquals(GestureAction.PAUSE_TRACKING, pauseOut.triggeredAction)
        assertTrue(pauseOut.isTrackingPaused)

        // Open palm -> Activate tracking
        recognizer.process(openHand, 3800L, settings)
        val resumeOut = recognizer.process(openHand, 3900L, settings)
        assertEquals(GestureAction.ACTIVATE_TRACKING, resumeOut.triggeredAction)
        assertFalse(resumeOut.isTrackingPaused)
    }

    @Test
    fun gestureRecognizer_recognizesScrollVictoryVolumeAndClearConfirmation() {
        val recognizer = GestureRecognizer()
        val settings = ControllerSettings(
            debounceFrames = 2,
            minGestureHoldMs = 50L,
            gestureCooldownMs = 180L,
            confirmClearRecentApps = true,
            gestureMappings = ControllerSettings.defaultGestureMappings() +
                (HandGestureType.FIST to GestureAction.CLEAR_RECENT_APPS)
        )

        // Two-finger swipe up -> SCROLL_UP
        val twoStart = TrackedHand("Right", 0.9f, makeHandLandmarks(indexExt = true, middleExt = true, indexOffsetY = 0f), 0.18f)
        val twoEndUp = TrackedHand("Right", 0.9f, makeHandLandmarks(indexExt = true, middleExt = true, indexOffsetY = -0.22f), 0.18f)
        recognizer.process(twoStart, 100L, settings)
        val scrollUpOut = recognizer.process(twoEndUp, 240L, settings)
        assertEquals(GestureAction.SCROLL_UP, scrollUpOut.triggeredAction)

        // Victory -> OPEN_RECENT_APPS
        val victoryHand = TrackedHand(
            "Right",
            0.9f,
            makeHandLandmarks(indexExt = true, middleExt = true, indexOffsetX = -0.06f),
            0.18f
        )
        recognizer.process(victoryHand, 600L, settings)
        val victoryOut = recognizer.process(victoryHand, 700L, settings)
        assertEquals(GestureAction.OPEN_RECENT_APPS, victoryOut.triggeredAction)

        // Thumb up -> VOLUME_UP
        val thumbUpHand = TrackedHand("Right", 0.9f, makeHandLandmarks(thumbExt = true), 0.18f)
        recognizer.process(thumbUpHand, 1100L, settings)
        val volUpOut = recognizer.process(thumbUpHand, 1200L, settings)
        assertEquals(GestureAction.VOLUME_UP, volUpOut.triggeredAction)

        // Clear recent apps confirmation: first fist sets pending, second confirms
        val fistHand = TrackedHand("Right", 0.9f, makeHandLandmarks(), 0.18f)
        recognizer.process(fistHand, 1600L, settings)
        val confirmReq = recognizer.process(fistHand, 1700L, settings)
        assertNull(confirmReq.triggeredAction)
        assertTrue(confirmReq.pendingClearConfirm)

        recognizer.process(thumbUpHand, 1800L, settings) // break pose
        recognizer.process(fistHand, 2100L, settings)
        val confirmed = recognizer.process(fistHand, 2200L, settings)
        assertEquals(GestureAction.CLEAR_RECENT_APPS, confirmed.triggeredAction)
        assertFalse(confirmed.pendingClearConfirm)
    }
}

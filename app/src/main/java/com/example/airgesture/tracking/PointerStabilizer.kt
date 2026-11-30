package com.example.airgesture.tracking

import com.example.airgesture.model.ControllerSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Low-latency adaptive One-Euro filter with dead-zone suppression and screen-edge calibration.
 * Eliminates cursor jitter while holding steady without introducing sluggish drag lag.
 */
class PointerStabilizer {

    private var initialized = false
    private var lastTimeNs = 0L
    private var filteredX = 0.5f
    private var filteredY = 0.5f
    private var prevRawX = 0.5f
    private var prevRawY = 0.5f
    private var derivX = 0f
    private var derivY = 0f

    fun reset() {
        initialized = false
        lastTimeNs = 0L
        derivX = 0f
        derivY = 0f
    }

    fun update(
        rawCamX: Float,
        rawCamY: Float,
        timestampNs: Long,
        settings: ControllerSettings
    ): Pair<Float, Float> {
        val left = settings.edgeLeft.coerceIn(0f, 0.45f)
        val right = settings.edgeRight.coerceIn(left + 0.1f, 1f)
        val top = settings.edgeTop.coerceIn(0f, 0.45f)
        val bottom = settings.edgeBottom.coerceIn(top + 0.1f, 1f)

        // Map calibrated camera ROI to normalized [0f..1f] screen coordinates.
        val normX = ((rawCamX - left) / (right - left)).coerceIn(0f, 1f)
        val normY = ((rawCamY - top) / (bottom - top)).coerceIn(0f, 1f)

        // Apply pointer speed around center [0.5, 0.5] so edges remain reachable.
        val speed = (settings.pointerSpeed * settings.trackingSensitivity * 0.85f).coerceIn(0.4f, 3.0f)
        val targetX = (0.5f + (normX - 0.5f) * speed).coerceIn(0f, 1f)
        val targetY = (0.5f + (normY - 0.5f) * speed).coerceIn(0f, 1f)

        if (!initialized) {
            initialized = true
            lastTimeNs = timestampNs
            filteredX = targetX
            filteredY = targetY
            prevRawX = targetX
            prevRawY = targetY
            return filteredX to filteredY
        }

        val dtSec = ((timestampNs - lastTimeNs) / 1_000_000_000f).coerceIn(0.004f, 0.25f)
        lastTimeNs = timestampNs

        // Dead-zone jitter gate in normalized screen space.
        val moveDist = hypot(targetX - filteredX, targetY - filteredY)
        if (moveDist < settings.deadZoneRadius) {
            return filteredX to filteredY
        }

        // Map smoothingFactor [0.05..0.90] to One-Euro minCutoff & speed responsiveness (beta).
        val smoothNorm = settings.smoothingFactor.coerceIn(0.05f, 0.90f)
        val minCutoff = (1.0f - smoothNorm) * 4.5f + 0.45f
        val beta = (1.0f - smoothNorm) * 18.0f + 1.5f
        val dCutoff = 1.0f

        val rawDx = (targetX - prevRawX) / dtSec
        val rawDy = (targetY - prevRawY) / dtSec
        prevRawX = targetX
        prevRawY = targetY

        val alphaD = smoothingAlpha(dtSec, dCutoff)
        derivX += alphaD * (rawDx - derivX)
        derivY += alphaD * (rawDy - derivY)

        val cutoffX = minCutoff + beta * abs(derivX)
        val cutoffY = minCutoff + beta * abs(derivY)

        val alphaX = smoothingAlpha(dtSec, cutoffX)
        val alphaY = smoothingAlpha(dtSec, cutoffY)

        filteredX = (filteredX + alphaX * (targetX - filteredX)).coerceIn(0f, 1f)
        filteredY = (filteredY + alphaY * (targetY - filteredY)).coerceIn(0f, 1f)

        return filteredX to filteredY
    }

    private fun smoothingAlpha(dtSec: Float, cutoffHz: Float): Float {
        val tau = (1.0f / (2.0f * PI.toFloat() * cutoffHz.coerceAtLeast(0.1f)))
        return (1.0f / (1.0f + tau / dtSec)).coerceIn(0.02f, 1.0f)
    }
}

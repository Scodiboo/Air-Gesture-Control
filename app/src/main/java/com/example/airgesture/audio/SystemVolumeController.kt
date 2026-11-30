package com.example.airgesture.audio

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.example.airgesture.model.VolumeIndicatorState
import com.example.airgesture.model.VolumeStreamType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

class SystemVolumeController(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    private val _indicator = MutableStateFlow(VolumeIndicatorState())
    val indicator: StateFlow<VolumeIndicatorState> = _indicator.asStateFlow()

    private var continuousAccumulator = 0f

    fun stepUp(streamType: VolumeStreamType, showSystemUi: Boolean = false) {
        adjustBySteps(streamType, 1, showSystemUi)
    }

    fun stepDown(streamType: VolumeStreamType, showSystemUi: Boolean = false) {
        adjustBySteps(streamType, -1, showSystemUi)
    }

    fun toggleMute(streamType: VolumeStreamType) {
        val stream = mapStream(streamType)
        if (!canModifyStream(stream)) {
            emitStatus(streamType, "Ringtone mute requires Do Not Disturb access.")
            return
        }
        try {
            val currentlyMuted = isStreamMuted(stream)
            val direction = if (currentlyMuted) AudioManager.ADJUST_UNMUTE else AudioManager.ADJUST_MUTE
            audioManager.adjustStreamVolume(stream, direction, 0)
            emitStatus(streamType, null)
        } catch (se: SecurityException) {
            Log.w(TAG, "Mute blocked by system DND policy", se)
            emitStatus(streamType, "Blocked by Do Not Disturb policy.")
        }
    }

    fun resetContinuousAccumulator() {
        continuousAccumulator = 0f
    }

    /**
     * Converts upward/downward finger movement (negative deltaY = upward) into discrete system
     * volume steps using a fractional accumulator so continuous dragging feels smooth.
     */
    fun applyContinuousDelta(deltaY: Float, sensitivity: Float, streamType: VolumeStreamType): Boolean {
        // Negative deltaY means finger moved UP -> increase volume.
        continuousAccumulator += (-deltaY) * sensitivity * 28f
        val steps = continuousAccumulator.toInt()
        if (abs(steps) >= 1) {
            continuousAccumulator -= steps
            adjustBySteps(streamType, steps.coerceIn(-3, 3), showSystemUi = false)
            return true
        }
        return false
    }

    fun snapshot(streamType: VolumeStreamType): VolumeIndicatorState {
        val stream = mapStream(streamType)
        val current = audioManager.getStreamVolume(stream)
        val max = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
        val muted = isStreamMuted(stream) || current == 0
        return VolumeIndicatorState(
            visible = false,
            currentLevel = current,
            maxLevel = max,
            isMuted = muted,
            streamLabel = streamType.label
        )
    }

    private fun adjustBySteps(streamType: VolumeStreamType, deltaSteps: Int, showSystemUi: Boolean) {
        if (deltaSteps == 0) return
        val stream = mapStream(streamType)
        if (!canModifyStream(stream)) {
            emitStatus(streamType, "Ringtone volume blocked by Do Not Disturb policy.")
            return
        }
        val max = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
        val current = audioManager.getStreamVolume(stream)
        val target = (current + deltaSteps).coerceIn(0, max)
        val flags = if (showSystemUi) AudioManager.FLAG_SHOW_UI else 0
        try {
            audioManager.setStreamVolume(stream, target, flags)
            emitStatus(streamType, null)
        } catch (se: SecurityException) {
            Log.w(TAG, "Volume change blocked by system policy", se)
            emitStatus(streamType, "Blocked by Do Not Disturb policy.")
        }
    }

    private fun canModifyStream(stream: Int): Boolean {
        if (stream != AudioManager.STREAM_RING) return true
        val policyGranted = notificationManager?.isNotificationPolicyAccessGranted ?: true
        val ringerMode = audioManager.ringerMode
        return policyGranted || ringerMode == AudioManager.RINGER_MODE_NORMAL
    }

    private fun isStreamMuted(stream: Int): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            audioManager.isStreamMute(stream)
        } else {
            audioManager.getStreamVolume(stream) == 0
        }
    }

    private fun emitStatus(streamType: VolumeStreamType, note: String?) {
        val stream = mapStream(streamType)
        val current = audioManager.getStreamVolume(stream)
        val max = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
        val muted = isStreamMuted(stream) || current == 0
        _indicator.value = VolumeIndicatorState(
            visible = true,
            currentLevel = current,
            maxLevel = max,
            isMuted = muted,
            streamLabel = streamType.label,
            note = note,
            timestampMs = System.currentTimeMillis()
        )
    }

    private fun mapStream(streamType: VolumeStreamType): Int = when (streamType) {
        VolumeStreamType.MEDIA -> AudioManager.STREAM_MUSIC
        VolumeStreamType.RINGTONE -> AudioManager.STREAM_RING
    }

    companion object {
        private const val TAG = "SystemVolumeController"
    }
}

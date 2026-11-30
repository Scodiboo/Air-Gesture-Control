package com.example.airgesture.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.airgesture.model.ControllerSettings
import com.example.airgesture.model.GestureAction
import com.example.airgesture.model.HandGestureType
import com.example.airgesture.model.PerformanceProfile
import com.example.airgesture.model.ResolvedPerformanceConfig
import com.example.airgesture.model.VolumeIndicatorState
import com.example.airgesture.model.VolumeStreamType
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GestureSettingsSheet(
    settings: ControllerSettings,
    onUpdateMapping: (HandGestureType, GestureAction) -> Unit,
    onUpdateTiming: (Long?, Int?, Long?, Long?, Boolean?) -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Gesture Settings", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onResetDefaults) { Text("Reset Defaults") }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Confirm Before Clear Recent Apps", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Requires repeating the gesture within 5s to clear recents.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.confirmClearRecentApps,
                    onCheckedChange = { onUpdateTiming(null, null, null, null, it) }
                )
            }

            LabeledSlider(
                label = "Gesture Cooldown",
                valueText = "${settings.gestureCooldownMs} ms",
                value = settings.gestureCooldownMs.toFloat(),
                range = 150f..1500f,
                onValueChange = { onUpdateTiming(it.roundToInt().toLong(), null, null, null, null) }
            )
            LabeledSlider(
                label = "Debounce Frames",
                valueText = "${settings.debounceFrames} frames",
                value = settings.debounceFrames.toFloat(),
                range = 1f..8f,
                onValueChange = { onUpdateTiming(null, it.roundToInt(), null, null, null) }
            )
            LabeledSlider(
                label = "Min Gesture Duration",
                valueText = "${settings.minGestureHoldMs} ms",
                value = settings.minGestureHoldMs.toFloat(),
                range = 60f..600f,
                onValueChange = { onUpdateTiming(null, null, it.roundToInt().toLong(), null, null) }
            )
            LabeledSlider(
                label = "Max Gesture Duration",
                valueText = "${settings.maxGestureHoldMs} ms",
                value = settings.maxGestureHoldMs.toFloat(),
                range = 800f..4000f,
                onValueChange = { onUpdateTiming(null, null, null, it.roundToInt().toLong(), null) }
            )

            HorizontalDivider()
            Text("Custom Gesture Mappings", style = MaterialTheme.typography.titleMedium)

            HandGestureType.entries.forEach { gesture ->
                var expanded by remember { mutableStateOf(false) }
                val currentAction = settings.gestureMappings[gesture] ?: GestureAction.NONE
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(gesture.label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            gesture.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box {
                        OutlinedButton(onClick = { expanded = true }) {
                            Text(currentAction.label, style = MaterialTheme.typography.bodySmall)
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            GestureAction.entries.forEach { action ->
                                DropdownMenuItem(
                                    text = { Text(action.label) },
                                    onClick = {
                                        expanded = false
                                        onUpdateMapping(gesture, action)
                                    }
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PointerCalibrationSheet(
    settings: ControllerSettings,
    onUpdateCalibration: (
        edgeLeft: Float?, edgeRight: Float?, edgeTop: Float?, edgeBottom: Float?,
        pointerSpeed: Float?, trackingSensitivity: Float?, smoothingFactor: Float?,
        deadZoneRadius: Float?, minDetectionConfidence: Float?, minPresenceConfidence: Float?,
        minTrackingConfidence: Float?, maxTrackingDistanceScore: Float?
    ) -> Unit,
    onResetCalibration: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Pointer & Tracking Calibration", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onResetCalibration) { Text("Reset") }
            }

            Text("Screen-Edge Mapping (Camera ROI)", style = MaterialTheme.typography.titleMedium)
            LabeledSlider("Left Edge", "${(settings.edgeLeft * 100).roundToInt()}%", settings.edgeLeft, 0.0f..0.40f) {
                onUpdateCalibration(it, null, null, null, null, null, null, null, null, null, null, null)
            }
            LabeledSlider("Right Edge", "${(settings.edgeRight * 100).roundToInt()}%", settings.edgeRight, 0.60f..1.0f) {
                onUpdateCalibration(null, it, null, null, null, null, null, null, null, null, null, null)
            }
            LabeledSlider("Top Edge", "${(settings.edgeTop * 100).roundToInt()}%", settings.edgeTop, 0.0f..0.40f) {
                onUpdateCalibration(null, null, it, null, null, null, null, null, null, null, null, null)
            }
            LabeledSlider("Bottom Edge", "${(settings.edgeBottom * 100).roundToInt()}%", settings.edgeBottom, 0.60f..1.0f) {
                onUpdateCalibration(null, null, null, it, null, null, null, null, null, null, null, null)
            }

            HorizontalDivider()
            Text("Pointer Dynamics", style = MaterialTheme.typography.titleMedium)
            LabeledSlider("Pointer Speed", String.format("%.2fx", settings.pointerSpeed), settings.pointerSpeed, 0.5f..2.5f) {
                onUpdateCalibration(null, null, null, null, it, null, null, null, null, null, null, null)
            }
            LabeledSlider("Tracking Sensitivity", String.format("%.2fx", settings.trackingSensitivity), settings.trackingSensitivity, 0.5f..2.2f) {
                onUpdateCalibration(null, null, null, null, null, it, null, null, null, null, null, null)
            }
            LabeledSlider("Smoothing (Anti-Jitter)", "${(settings.smoothingFactor * 100).roundToInt()}%", settings.smoothingFactor, 0.05f..0.90f) {
                onUpdateCalibration(null, null, null, null, null, null, it, null, null, null, null, null)
            }
            LabeledSlider("Dead-Zone Radius", String.format("%.3f", settings.deadZoneRadius), settings.deadZoneRadius, 0.002f..0.025f) {
                onUpdateCalibration(null, null, null, null, null, null, null, it, null, null, null, null)
            }

            HorizontalDivider()
            Text("MediaPipe Confidence & Distance", style = MaterialTheme.typography.titleMedium)
            LabeledSlider("Min Detection Confidence", "${(settings.minDetectionConfidence * 100).roundToInt()}%", settings.minDetectionConfidence, 0.30f..0.95f) {
                onUpdateCalibration(null, null, null, null, null, null, null, null, it, null, null, null)
            }
            LabeledSlider("Min Presence Confidence", "${(settings.minPresenceConfidence * 100).roundToInt()}%", settings.minPresenceConfidence, 0.30f..0.95f) {
                onUpdateCalibration(null, null, null, null, null, null, null, null, null, it, null, null)
            }
            LabeledSlider("Min Tracking Confidence", "${(settings.minTrackingConfidence * 100).roundToInt()}%", settings.minTrackingConfidence, 0.30f..0.95f) {
                onUpdateCalibration(null, null, null, null, null, null, null, null, null, null, it, null)
            }
            LabeledSlider("Max Distance Gate (Min Palm Span)", "${(settings.maxTrackingDistanceScore * 100).roundToInt()}%", settings.maxTrackingDistanceScore, 0.02f..0.25f) {
                onUpdateCalibration(null, null, null, null, null, null, null, null, null, null, null, it)
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VolumeSettingsSheet(
    settings: ControllerSettings,
    volumeState: VolumeIndicatorState,
    onUpdateVolume: (VolumeStreamType?, Float?, Boolean?) -> Unit,
    onTestStep: (Boolean) -> Unit,
    onTestMute: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Volume Control Settings", style = MaterialTheme.typography.titleLarge)

            Text("Target Audio Stream", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VolumeStreamType.entries.forEach { stream ->
                    val selected = settings.volumeStream == stream
                    OutlinedButton(
                        onClick = { onUpdateVolume(stream, null, null) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (selected) "* ${stream.label}" else stream.label)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Continuous Pinch-Drag Volume Mode", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "When Hold Pinch is mapped to Volume Mode, move finger up/down smoothly to change volume.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.continuousVolumeEnabled,
                    onCheckedChange = { onUpdateVolume(null, null, it) }
                )
            }

            LabeledSlider(
                label = "Volume Sensitivity",
                valueText = String.format("%.2fx", settings.volumeSensitivity),
                value = settings.volumeSensitivity,
                range = 0.5f..2.5f,
                onValueChange = { onUpdateVolume(null, it, null) }
            )

            HorizontalDivider()
            Text(
                text = "Current ${settings.volumeStream.label}: ${volumeState.currentLevel}/${volumeState.maxLevel}" +
                    if (volumeState.isMuted) " (Muted)" else "",
                style = MaterialTheme.typography.labelMedium
            )
            volumeState.note?.let { note ->
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onTestStep(false) },
                    modifier = Modifier.weight(1f).testTag("vol_down_test_btn")
                ) { Text("Vol -") }
                OutlinedButton(
                    onClick = onTestMute,
                    modifier = Modifier.weight(1f).testTag("vol_mute_test_btn")
                ) { Text("Mute") }
                OutlinedButton(
                    onClick = { onTestStep(true) },
                    modifier = Modifier.weight(1f).testTag("vol_up_test_btn")
                ) { Text("Vol +") }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PerformanceSettingsSheet(
    selectedProfile: PerformanceProfile,
    resolvedConfig: ResolvedPerformanceConfig,
    onSelectProfile: (PerformanceProfile) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Performance Settings", style = MaterialTheme.typography.titleLarge)
            Text(
                "Active: ${resolvedConfig.profile.label} | ${resolvedConfig.targetWidth}x${resolvedConfig.targetHeight} | " +
                    "~${(1000L / resolvedConfig.minFrameIntervalMs).toInt()} FPS cap | " +
                    if (resolvedConfig.useGpuDelegate) "GPU+CPU" else "CPU",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )

            PerformanceProfile.entries.forEach { profile ->
                val isSelected = selectedProfile == profile
                val desc = when (profile) {
                    PerformanceProfile.AUTO -> "Selects safe defaults from device RAM and CPU core count."
                    PerformanceProfile.LOW_POWER -> "320x240, ~12 FPS, CPU delegate, minimal overlay."
                    PerformanceProfile.BALANCED -> "480x360, ~24 FPS, GPU delegate with CPU fallback."
                    PerformanceProfile.HIGH_PERFORMANCE -> "640x480, ~35 FPS, max responsiveness."
                }
                OutlinedButton(
                    onClick = { onSelectProfile(profile) },
                    modifier = Modifier.fillMaxWidth().testTag("perf_${profile.name.lowercase()}")
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(if (isSelected) "* ${profile.label}" else profile.label)
                        Text(
                            desc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.labelMedium)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onValueChange, valueRange = range)
    }
}

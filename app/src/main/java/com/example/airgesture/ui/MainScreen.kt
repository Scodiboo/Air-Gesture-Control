package com.example.airgesture.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.airgesture.model.ControllerSettings
import com.example.airgesture.model.FingerSelectionMode
import com.example.airgesture.model.FingerType
import com.example.airgesture.model.HandPreference
import com.example.airgesture.model.TrackingEngineStatus
import com.example.airgesture.model.TrackingUiState
import com.example.airgesture.model.VolumeIndicatorState
import kotlin.math.roundToInt

private enum class ActiveSheet {
    NONE, GESTURES, CALIBRATION, VOLUME, PERFORMANCE
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
    settings: ControllerSettings,
    trackingState: TrackingUiState,
    volumeState: VolumeIndicatorState,
    permissions: PermissionStatusState,
    viewModel: MainViewModel,
    onRequestCameraPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    var activeSheet by remember { mutableStateOf(ActiveSheet.NONE) }
    val resolvedPerf = remember(settings.performanceProfile) {
        viewModel.resolvePerfConfig(settings.performanceProfile)
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge
            )

            // 1 & 2. Start Tracking / Stop Tracking (+ Pause/Resume)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        if (!permissions.cameraGranted) {
                            onRequestCameraPermission()
                        } else {
                            viewModel.startTracking()
                        }
                    },
                    enabled = !trackingState.isServiceRunning,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("start_tracking_button")
                ) {
                    Text(stringResource(R.string.btn_start_tracking))
                }

                OutlinedButton(
                    onClick = { viewModel.stopTracking() },
                    enabled = trackingState.isServiceRunning,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("stop_tracking_button")
                ) {
                    Text(stringResource(R.string.btn_stop_tracking))
                }
            }

            if (trackingState.isServiceRunning) {
                val isPaused = trackingState.engineStatus == TrackingEngineStatus.PAUSED
                OutlinedButton(
                    onClick = { viewModel.togglePause(!isPaused) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("pause_resume_button")
                ) {
                    Text(
                        if (isPaused) stringResource(R.string.btn_resume_tracking)
                        else stringResource(R.string.btn_pause_tracking)
                    )
                }
            }

            // 3. Camera Preview
            SectionPanel(title = stringResource(R.string.section_camera_preview)) {
                CameraPreviewSection(
                    trackingState = trackingState,
                    settings = settings,
                    cameraGranted = permissions.cameraGranted
                )
            }

            // 4. Hand Tracking Status
            SectionPanel(title = stringResource(R.string.section_tracking_status)) {
                val confPct = (trackingState.confidence * 100f).roundToInt().coerceIn(0, 100)
                val xPct = (trackingState.pointerX * 100f).roundToInt()
                val yPct = (trackingState.pointerY * 100f).roundToInt()
                StatusLine("Engine", "${trackingState.engineStatus.label} (${trackingState.activeProfile.label})")
                StatusLine("Hand", if (trackingState.handDetected) "${trackingState.activeHandLabel} (${trackingState.detectedHandCount} visible)" else "None")
                StatusLine("Finger / Pos", "${trackingState.activeFinger.label} | ($xPct%, $yPct%) | $confPct%")
                StatusLine("Last Gesture", trackingState.lastGesture)
                StatusLine("Last Action", trackingState.lastAction)

                trackingState.statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                trackingState.errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            // 5. Selected Finger & Hand Mode
            SectionPanel(title = stringResource(R.string.section_selected_finger)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FingerSelectionMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.fingerSelectionMode == mode,
                            onClick = { viewModel.setFingerSelectionMode(mode) },
                            label = { Text(mode.label) },
                            modifier = Modifier.testTag("finger_mode_${mode.name.lowercase()}")
                        )
                    }
                    FilterChip(
                        selected = settings.useFrontCamera,
                        onClick = { viewModel.setFrontCamera(!settings.useFrontCamera) },
                        label = { Text(if (settings.useFrontCamera) "Front Cam" else "Back Cam") },
                        modifier = Modifier.testTag("toggle_camera_facing")
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FingerType.entries.forEach { finger ->
                        FilterChip(
                            selected = settings.fingerSelectionMode == FingerSelectionMode.MANUAL &&
                                settings.selectedFinger == finger,
                            onClick = { viewModel.setSelectedFinger(finger) },
                            label = { Text(finger.label) },
                            modifier = Modifier.testTag("finger_chip_${finger.name.lowercase()}")
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HandPreference.entries.forEach { pref ->
                        FilterChip(
                            selected = settings.handPreference == pref,
                            onClick = { viewModel.setHandPreference(pref) },
                            label = { Text(pref.label) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Lock Selected Finger & Reacquire", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.fingerLockEnabled,
                        onCheckedChange = { viewModel.setFingerLock(it) }
                    )
                }
            }

            // 9. Accessibility & Runtime Permissions
            SectionPanel(title = stringResource(R.string.section_permissions)) {
                PermissionRow(
                    label = "Accessibility Touch Service",
                    granted = permissions.accessibilityEnabled,
                    rationale = stringResource(R.string.perm_accessibility_why),
                    actionLabel = stringResource(R.string.btn_open_accessibility),
                    testTag = "open_accessibility_button",
                    onAction = onOpenAccessibilitySettings
                )
                HorizontalDivider()
                PermissionRow(
                    label = "Camera Permission",
                    granted = permissions.cameraGranted,
                    rationale = stringResource(R.string.perm_camera_why),
                    actionLabel = stringResource(R.string.btn_grant_camera),
                    testTag = "grant_camera_button",
                    onAction = onRequestCameraPermission
                )
                HorizontalDivider()
                PermissionRow(
                    label = "Persistent Notification",
                    granted = permissions.notificationGranted,
                    rationale = stringResource(R.string.perm_notification_why),
                    actionLabel = stringResource(R.string.btn_grant_notifications),
                    testTag = "grant_notifications_button",
                    onAction = onRequestNotificationPermission
                )
            }

            // 6, 7, 8, 10. Settings Controls
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { activeSheet = ActiveSheet.GESTURES },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("gesture_settings_button")
                    ) {
                        Text(stringResource(R.string.section_gesture_settings))
                    }
                    OutlinedButton(
                        onClick = { activeSheet = ActiveSheet.CALIBRATION },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("pointer_calibration_button")
                    ) {
                        Text(stringResource(R.string.section_pointer_calibration))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { activeSheet = ActiveSheet.VOLUME },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("volume_settings_button")
                    ) {
                        Text(stringResource(R.string.section_volume_settings))
                    }
                    OutlinedButton(
                        onClick = { activeSheet = ActiveSheet.PERFORMANCE },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("performance_settings_button")
                    ) {
                        Text(stringResource(R.string.section_performance_settings))
                    }
                }
            }

            // Honest Android limitations summary
            SectionPanel(title = stringResource(R.string.section_limitations)) {
                Text(
                    text = "- Camera exclusivity: Android allows only one foreground app/service on a camera sensor on most devices. If another app opens the camera, tracking pauses automatically and resumes when the camera is free.\n" +
                        "- Clear Recent Apps: Uses Accessibility node click on the system 'Clear all' button; some OEM launchers hide or label this differently.\n" +
                        "- Protected screens: Lock screen, secure password fields, and banking overlays block Accessibility gesture injection by OS security design.\n" +
                        "- Ringtone volume: Blocked by Android if Do Not Disturb restricts policy access; Media volume works universally.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    when (activeSheet) {
        ActiveSheet.GESTURES -> GestureSettingsSheet(
            settings = settings,
            onUpdateMapping = viewModel::updateGestureMapping,
            onUpdateTiming = viewModel::updateGestureTiming,
            onResetDefaults = viewModel::resetAllSettings,
            onDismiss = { activeSheet = ActiveSheet.NONE }
        )
        ActiveSheet.CALIBRATION -> PointerCalibrationSheet(
            settings = settings,
            onUpdateCalibration = viewModel::updateCalibration,
            onResetCalibration = viewModel::resetCalibration,
            onDismiss = { activeSheet = ActiveSheet.NONE }
        )
        ActiveSheet.VOLUME -> VolumeSettingsSheet(
            settings = settings,
            volumeState = volumeState,
            onUpdateVolume = viewModel::updateVolumeSettings,
            onTestStep = viewModel::testVolumeStep,
            onTestMute = viewModel::testVolumeMute,
            onDismiss = { activeSheet = ActiveSheet.NONE }
        )
        ActiveSheet.PERFORMANCE -> PerformanceSettingsSheet(
            selectedProfile = settings.performanceProfile,
            resolvedConfig = resolvedPerf,
            onSelectProfile = viewModel::setPerformanceProfile,
            onDismiss = { activeSheet = ActiveSheet.NONE }
        )
        ActiveSheet.NONE -> Unit
    }
}

@Composable
private fun SectionPanel(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun PermissionRow(
    label: String,
    granted: Boolean,
    rationale: String,
    actionLabel: String,
    testTag: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = "$label: ${if (granted) "Granted" else "Required"}",
                style = MaterialTheme.typography.bodyMedium,
                color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            Text(
                text = rationale,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!granted) {
            OutlinedButton(
                onClick = onAction,
                modifier = Modifier.height(48.dp).testTag(testTag)
            ) {
                Text(actionLabel, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

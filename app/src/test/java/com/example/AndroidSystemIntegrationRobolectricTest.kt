package com.example

import android.content.Context
import android.media.AudioManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.airgesture.audio.SystemVolumeController
import com.example.airgesture.model.PerformanceProfile
import com.example.airgesture.model.VolumeStreamType
import com.example.airgesture.settings.GestureSettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AndroidSystemIntegrationRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun volumeController_adjustsMediaVolumeAndContinuousDelta() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val shadowAudio = Shadows.shadowOf(audioManager)
        shadowAudio.setStreamMaxVolume(15)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)

        val controller = SystemVolumeController(context)
        controller.stepUp(VolumeStreamType.MEDIA)
        assertEquals(6, audioManager.getStreamVolume(AudioManager.STREAM_MUSIC))

        controller.stepDown(VolumeStreamType.MEDIA)
        assertEquals(5, audioManager.getStreamVolume(AudioManager.STREAM_MUSIC))

        val changed = controller.applyContinuousDelta(deltaY = -0.10f, sensitivity = 1.0f, streamType = VolumeStreamType.MEDIA)
        assertTrue(changed)
        assertTrue(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) > 5)
    }

    @Test
    fun settingsRepository_resolvesPerformanceProfiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GestureSettingsRepository(context)

        val low = repo.resolvePerformanceConfig(PerformanceProfile.LOW_POWER)
        assertEquals(320, low.targetWidth)
        assertEquals(false, low.useGpuDelegate)

        val high = repo.resolvePerformanceConfig(PerformanceProfile.HIGH_PERFORMANCE)
        assertEquals(640, high.targetWidth)
        assertEquals(true, high.useGpuDelegate)
    }

    @Test
    fun mainScreen_rendersAllRequiredControlsAndOpensSettingsSheets() {
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("start_tracking_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("stop_tracking_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("camera_preview_container").assertIsDisplayed()
        composeTestRule.onNodeWithTag("finger_mode_auto").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("finger_chip_index").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("gesture_settings_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("pointer_calibration_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("volume_settings_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("performance_settings_button").performScrollTo().assertIsDisplayed()

        // Verify finger selection chip interaction
        composeTestRule.onNodeWithTag("finger_chip_middle").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Open Gesture Settings sheet
        composeTestRule.onNodeWithTag("gesture_settings_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Reset Defaults").assertIsDisplayed()
        composeTestRule.onNodeWithText("Custom Gesture Mappings").performScrollTo().assertIsDisplayed()
    }
}

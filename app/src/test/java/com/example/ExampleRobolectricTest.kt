package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.SyncAndVersionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun istTimeLabelFormatsWithoutIllegalPatternCrash() {
        val label = SyncAndVersionEngine.currentIstTimeLabel()
        assertTrue("Expected IST suffix but got: $label", label.endsWith(" IST"))
    }

    @Test
    fun appLaunchesDirectlyIntoHomeScreenWithoutCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("करंट अफेयर", context.getString(R.string.app_name))

        composeRule.waitForIdle()
        // Dismiss update dialog if shown
        try {
            composeRule.onNodeWithTag("update_later_button").performClick()
            composeRule.waitForIdle()
        } catch (_: Throwable) {
            // Update dialog might not be present
        }

        // Switch categories on Home screen
        composeRule.onNodeWithTag("category_tab_national").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("category_tab_rajasthan").performClick()
        composeRule.waitForIdle()

        // Open and close manual paste modal
        composeRule.onNodeWithTag("open_paste_modal_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paste_cancel_button").performClick()
        composeRule.waitForIdle()

        // Navigate to Settings and back to Home
        composeRule.onNodeWithTag("bottom_nav_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_nav_home").performClick()
        composeRule.waitForIdle()
    }
}

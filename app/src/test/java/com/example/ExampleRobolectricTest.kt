package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.CurrentAffairsRepository
import com.example.data.SyncAndVersionEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
        assertEquals(
            "https://www.youtube.com/watch?v=Qco6VITvsXs",
            SyncAndVersionEngine.normalizeYouTubeWatchUrl("https://www.youtube.com/live/Qco6VITvsXs")
        )
    }

    @Test
    fun repositorySeeds10Dec2026Successfully() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = CurrentAffairsRepository(context)
        val seedResult = repo.seedInitial10DecIfMissing()
        assertTrue("Seed failed: ${seedResult.exceptionOrNull()}", seedResult.isSuccess)
        val records = repo.observeDailyRecords().first()
        assertTrue("Expected at least 1 seeded record, got ${records.size}", records.isNotEmpty())
        assertEquals(7, records.first().items.size)
    }

    @Test
    fun appLaunchesDirectlyIntoHomeWithSeedDataAndNoUpdatePopup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("करंट अफेयर", context.getString(R.string.app_name))

        composeRule.waitForIdle()
        // Update popup must NOT block app launch
        composeRule.onNodeWithTag("update_later_button").assertDoesNotExist()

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

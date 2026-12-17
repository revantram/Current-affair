package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.CurrentAffairCategory
import com.example.data.CurrentAffairsRepository
import com.example.data.SyncAndVersionEngine
import com.example.data.VideoFeedCandidate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun istDateAndSmartDailyFilterRulesWorkAccurately() {
        val label = SyncAndVersionEngine.currentIstTimeLabel()
        assertTrue("Expected IST suffix but got: $label", label.endsWith(" IST"))
        assertEquals(
            "https://www.youtube.com/watch?v=Qco6VITvsXs",
            SyncAndVersionEngine.normalizeYouTubeWatchUrl("https://www.youtube.com/live/Qco6VITvsXs")
        )
        // 19:00 UTC on Dec 9 is 00:30 AM IST on Dec 10
        assertEquals(
            "2026-12-10",
            SyncAndVersionEngine.parseIsoTimestampToIstDate("2026-12-09T19:00:00+00:00")
        )

        // Regular daily National/International class passes
        assertTrue(
            SyncAndVersionEngine.isEligibleDailyClass(
                VideoFeedCandidate("v1", "10 December Daily Current Affairs | फूल पत्ती वाली क्लास | Kumar Gaurav Sir", "url", "2026-12-10"),
                CurrentAffairCategory.NATIONAL_INTERNATIONAL
            )
        )
        // Regular daily Rajasthan class passes
        assertTrue(
            SyncAndVersionEngine.isEligibleDailyClass(
                VideoFeedCandidate("v2", "10 Dec Rajasthan Current Affairs | नरेंद्र सर", "url", "2026-12-10"),
                CurrentAffairCategory.RAJASTHAN
            )
        )
        // Maha-Revision / Marathon Current Affairs class is now included automatically
        assertTrue(
            SyncAndVersionEngine.isEligibleDailyClass(
                VideoFeedCandidate("v3", "Current Affairs महारिवीजन 2026 | Kumar Gaurav Sir", "url", "2026-12-13"),
                CurrentAffairCategory.NATIONAL_INTERNATIONAL
            )
        )
        // Sunday/weekly revision class is now included automatically
        assertTrue(
            SyncAndVersionEngine.isEligibleDailyClass(
                VideoFeedCandidate("v4", "रविवार साप्ताहिक करंट अफेयर रिवीजन", "url", "2026-12-13"),
                CurrentAffairCategory.RAJASTHAN
            )
        )
        // Non-Current-Affairs video strictly skipped
        assertFalse(
            SyncAndVersionEngine.isEligibleDailyClass(
                VideoFeedCandidate("v5", "SSC GD Reasoning Practice Set 12", "url", "2026-12-10"),
                CurrentAffairCategory.NATIONAL_INTERNATIONAL
            )
        )
        // Live / upcoming stream strictly skipped
        assertFalse(
            SyncAndVersionEngine.isEligibleDailyClass(
                VideoFeedCandidate("v6", "Daily Current Affairs Class", "url", "2026-12-10", liveStatus = "live"),
                CurrentAffairCategory.NATIONAL_INTERNATIONAL
            )
        )

        // Daily class with "SSC Special" or "with Revision" passes cleanly
        assertTrue(
            SyncAndVersionEngine.isEligibleDailyClass(
                VideoFeedCandidate("v7", "10 Dec 2026 Current Affairs | SSC GD Special | Kumar Gaurav Sir", "url", "2026-12-10"),
                CurrentAffairCategory.NATIONAL_INTERNATIONAL
            )
        )

        // ytInitialPlayerResponse parser ignores unrelated live sidebar videos in ytInitialData
        val sampleWatchHtml = """
            <script>var ytInitialPlayerResponse = {"playabilityStatus":{"status":"OK"},"videoDetails":{"title":"10 Dec Daily Current Affairs","isLive":false,"isUpcoming":false},"microformat":{"playerMicroformatRenderer":{"liveBroadcastDetails":{"isLiveNow":false,"startTimestamp":"2026-12-10T01:00:00+00:00"}}}};</script>
            <script>var ytInitialData = {"sidebar":{"isLiveNow":true,"isUpcoming":true}};</script>
        """.trimIndent()
        val parsedPlayer = SyncAndVersionEngine.extractPlayerResponseJson(sampleWatchHtml)
        assertTrue(parsedPlayer != null)
        assertFalse(
            parsedPlayer!!.getJSONObject("microformat")
                .getJSONObject("playerMicroformatRenderer")
                .getJSONObject("liveBroadcastDetails")
                .getBoolean("isLiveNow")
        )

        // GitHub release version comparator accurately detects newer tags/builds
        assertTrue(SyncAndVersionEngine.isRemoteReleaseNewer("v1.2.0-build.15", "v1.2.0-build.14", "1.2.0"))
        assertTrue(SyncAndVersionEngine.isRemoteReleaseNewer("v1.3.0-build.1", "v1.2.0-build.14", "1.2.0"))
        assertFalse(SyncAndVersionEngine.isRemoteReleaseNewer("v1.2.0-build.14", "v1.2.0-build.14", "1.2.0"))

        // Title date extraction handles English, Hindi, and numeric dates accurately
        assertEquals(
            "2026-12-10",
            SyncAndVersionEngine.extractDateFromTitle("10 Dec 2026 Current Affairs | Kumar Gaurav Sir", 2026)
        )
        assertEquals(
            "2026-12-10",
            SyncAndVersionEngine.extractDateFromTitle("10 दिसंबर 2026 | फूल पत्ती वाली क्लास", 2026)
        )
        assertEquals(
            "2026-12-09",
            SyncAndVersionEngine.extractDateFromTitle("09/12/2026 Rajasthan Current Affairs | Narendra Sir", 2026)
        )
        assertEquals(5, SyncAndVersionEngine.recentDatesIst(5).size)
    }

    @Test
    fun repositorySeeds10Dec2026Successfully() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val versionCfg = SyncAndVersionEngine.loadBundledVersionConfig(context)
        assertEquals("2.1.17", versionCfg.currentVersion)
        assertEquals("2.1.17", versionCfg.latestVersion)

        val repo = CurrentAffairsRepository(context)
        val seedResult = repo.seedInitial10DecIfMissing()
        assertTrue("Seed failed: ${seedResult.exceptionOrNull()}", seedResult.isSuccess)
        val records = repo.observeDailyRecords().first()
        assertTrue("Expected at least 1 seeded record, got ${records.size}", records.isNotEmpty())
        val dec10Raj = records.firstOrNull {
            it.date == "2026-12-10" && it.categoryEnum() == CurrentAffairCategory.RAJASTHAN
        }
        assertTrue("Expected 2026-12-10 Rajasthan seeded record", dec10Raj != null)
        assertTrue("Expected at least 7 items on 2026-12-10 Rajasthan, got ${dec10Raj!!.items.size}", dec10Raj.items.size >= 7)
    }

    @Test
    fun appLaunchesDirectlyIntoHomeWithSeedDataAndNoUpdatePopup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("करंट अफेयर", context.getString(R.string.app_name))

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("update_later_button").assertDoesNotExist()

        composeRule.onNodeWithTag("top_theme_toggle_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("category_tab_national").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("category_tab_rajasthan").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bottom_nav_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_theme_toggle_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_nav_home").performClick()
        composeRule.waitForIdle()
    }
}

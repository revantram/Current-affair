package com.example

import com.example.data.CurrentAffairCategory
import com.example.data.SyncAndVersionEngine
import com.example.data.VideoFeedCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncEngineUnitTest {

    @Test
    fun syncFiltersAndTitleDatesAndReleaseVersionWork() {
        val label = SyncAndVersionEngine.currentIstTimeLabel()
        assertTrue("Expected IST suffix but got: $label", label.endsWith(" IST"))

        assertEquals(
            "https://www.youtube.com/watch?v=Qco6VITvsXs",
            SyncAndVersionEngine.normalizeYouTubeWatchUrl("https://www.youtube.com/live/Qco6VITvsXs")
        )
        assertEquals(
            "2026-12-10",
            SyncAndVersionEngine.parseIsoTimestampToIstDate("2026-12-09T19:00:00+00:00")
        )

        // Regular daily National/International class including "SSC GD Special" passes
        assertTrue(
            SyncAndVersionEngine.isEligibleDailyClass(
                VideoFeedCandidate("v1", "10 Dec 2026 Current Affairs | SSC GD Special | Kumar Gaurav Sir", "url", "2026-12-10"),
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
        // Marathon & Sunday revision strictly skipped
        assertFalse(
            SyncAndVersionEngine.isEligibleDailyClass(
                VideoFeedCandidate("v3", "Current Affairs महामैराथन 2026 | Kumar Gaurav Sir", "url", "2026-12-10"),
                CurrentAffairCategory.NATIONAL_INTERNATIONAL
            )
        )
        assertFalse(
            SyncAndVersionEngine.isEligibleDailyClass(
                VideoFeedCandidate("v4", "रविवार साप्ताहिक करंट अफेयर रिवीजन", "url", "2026-12-10"),
                CurrentAffairCategory.RAJASTHAN
            )
        )

        // Title date extraction handles English, Hindi, and numeric formats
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

        // GitHub release version comparator
        assertTrue(SyncAndVersionEngine.isRemoteReleaseNewer("v1.2.0-build.15", "v1.2.0-build.14", "1.2.0"))
        assertTrue(SyncAndVersionEngine.isRemoteReleaseNewer("v1.3.0-build.1", "v1.2.0-build.14", "1.2.0"))
        assertFalse(SyncAndVersionEngine.isRemoteReleaseNewer("v1.2.0-build.14", "v1.2.0-build.14", "1.2.0"))

        // ytInitialPlayerResponse extraction isolates current video from sidebar live streams
        val sampleHtml = """
            <script>var ytInitialPlayerResponse = {"playabilityStatus":{"status":"OK"},"videoDetails":{"isLive":false,"isUpcoming":false}};</script>
            <script>var ytInitialData = {"sidebar":{"isLiveNow":true,"isUpcoming":true}};</script>
        """.trimIndent()
        val player = SyncAndVersionEngine.extractPlayerResponseJson(sampleHtml)
        assertNotNull(player)

        // JSON3 caption parser extracts clean Hindi transcript text
        val sampleJson3 = """
            {"events":[{"segs":[{"utf8":"नमस्कार"},{"utf8":" साथियों"}]},{"segs":[{"utf8":"[संगीत]"}]},{"segs":[{"utf8":"आज का पहला प्रश्न"}]}]}
        """.trimIndent()
        val parsedCaption = SyncAndVersionEngine.parseJson3Captions(sampleJson3)
        assertEquals("नमस्कार साथियों आज का पहला प्रश्न", parsedCaption)

        // Nested cause chain inside "Something unexpected happened." maps to clear Hindi guidance
        val wrappedAppCheck = RuntimeException(
            "Something unexpected happened.",
            IllegalStateException("HTTP 403 Firebase App Check token rejected")
        )
        val hindiAppCheckMsg = com.example.ai.CurrentAffairsAiService.toFriendlyHindiError(wrappedAppCheck)
        assertTrue("Expected App Check Hindi guidance but got: $hindiAppCheckMsg", "API Key" in hindiAppCheckMsg)

        val wrappedOther = RuntimeException(
            "Something unexpected happened.",
            IllegalStateException("Unsupported YouTube URI for model")
        )
        val hindiOtherMsg = com.example.ai.CurrentAffairsAiService.toFriendlyHindiError(wrappedOther)
        assertTrue("Expected inner cause in Hindi error but got: $hindiOtherMsg", "Unsupported YouTube URI" in hindiOtherMsg)

        // Promo-junk detector catches description/batch/episode promo cards and preserves real CA Q&As
        val mixedItems = listOf(
            com.example.data.QaItem("1", "1. दैनिक करेंट अफेयर्स एपिसोड 2253", "कौन सा एपिसोड 11 दिसंबर को प्रसारित किया गया?", "एपिसोड 2253", "विवरण"),
            com.example.data.QaItem("2", "2. अर्जुन बैच और स्टेटिक जीके", "कौन सा विशेष बैच संचालित किया जा रहा है?", "अर्जुन बैच 2.0", "http://link.utkarsh.com/GauravTest"),
            com.example.data.QaItem("3", "3. राष्ट्रीय मानवाधिकार दिवस 2026", "प्रतिवर्ष मानवाधिकार दिवस कब मनाया जाता है?", "10 दिसंबर", "संयुक्त राष्ट्र द्वारा 1948 में मानवाधिकार घोषणा अपनाई गई थी।")
        )
        assertTrue(com.example.ai.CurrentAffairsAiService.containsPromoJunk(mixedItems))
        val cleanedItems = com.example.ai.CurrentAffairsAiService.filterOutPromoItems(mixedItems)
        assertEquals(1, cleanedItems.size)
        assertEquals("1. राष्ट्रीय मानवाधिकार दिवस 2026", cleanedItems.first().title)

        // Compact numbered 4-line blocks without blank separator lines still parse into separate cards
        val compactGrounded = """
            ### 1. प्रवासी राजस्थानी दिवस 2026
            प्रश्न: प्रवासी राजस्थानी दिवस 2026 का आयोजन किस शहर में किया गया?
            उत्तर: जयपुर
            विवरण: जयपुर में प्रवासी राजस्थानियों के लिए विशेष सम्मेलन आयोजित हुआ।
            2. राष्ट्रीय मानवाधिकार दिवस 2026
            प्रश्न: प्रतिवर्ष मानवाधिकार दिवस कब मनाया जाता है?
            उत्तर: 10 दिसंबर
            विवरण: 10 दिसंबर 1948 को संयुक्त राष्ट्र ने मानवाधिकार घोषणा अपनाई थी।
        """.trimIndent()
        val parsedCompact = SyncAndVersionEngine.parseFourLineBlocks(compactGrounded)
        assertEquals(2, parsedCompact.size)
        assertEquals("जयपुर", parsedCompact[0].answer)
        assertEquals("10 दिसंबर", parsedCompact[1].answer)
        assertTrue(SyncAndVersionEngine.isRemoteReleaseNewer("v1.7.0-build.14", "v1.6.0-build.13", "1.6.0"))
    }

    @Test
    fun geminiShareChatParserSplitsRajasthanAndNationalAccurately() {
        assertEquals(
            "https://share.gemini.google/ssF5SxSPJXSj",
            com.example.data.GeminiShareSyncEngine.extractGeminiShareUrl(
                "Check this out https://share.gemini.google/ssF5SxSPJXSj today"
            )
        )
        assertTrue(
            com.example.data.GeminiShareSyncEngine.isGeminiShareUrl(
                com.example.data.GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL
            )
        )

        val sampleChatText = """
            Gemini
            Sign in
            11 दिसंबर 2026 करंट अफेयर्स

            राजस्थान करंट अफेयर्स
            1. प्रवासी राजस्थानी दिवस 2026
            प्रश्न: प्रवासी राजस्थानी दिवस 2026 का मुख्य सम्मेलन किस शहर में आयोजित किया गया?
            उत्तर: जयपुर
            विवरण: जयपुर में प्रवासी राजस्थानियों के निवेश और संस्कृति को बढ़ावा देने हेतु यह सम्मेलन आयोजित हुआ।

            राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर्स
            1. विश्व मानवाधिकार दिवस 2026
            प्रश्न: प्रतिवर्ष अंतरराष्ट्रीय मानवाधिकार दिवस कब मनाया जाता है?
            उत्तर: 10 दिसंबर
            विवरण: संयुक्त राष्ट्र महासभा ने 10 दिसंबर 1948 को मानवाधिकार घोषणा पत्र अपनाया था।

            Published using Google Gemini
        """.trimIndent()

        val batches = com.example.data.GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
            rawText = sampleChatText,
            fallbackDate = "2026-12-11"
        )
        assertEquals(2, batches.size)
        val rajBatch = batches.firstOrNull { it.category == CurrentAffairCategory.RAJASTHAN }
        val natBatch = batches.firstOrNull { it.category == CurrentAffairCategory.NATIONAL_INTERNATIONAL }
        assertTrue("Expected Rajasthan batch", rajBatch != null && rajBatch.items.size == 1)
        assertTrue("Expected National batch", natBatch != null && natBatch.items.size == 1)
        assertEquals("2026-12-11", rajBatch!!.date)
        assertEquals("जयपुर", rajBatch.items.first().answer)
        assertEquals("10 दिसंबर", natBatch!!.items.first().answer)
    }
}

package com.example

import com.example.data.CurrentAffairCategory
import com.example.data.CurrentAffairsAiEngine
import com.example.data.DailyGeminiSyncJobService
import com.example.data.GeminiShareSyncEngine
import com.example.data.SyncAndVersionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class SyncEngineUnitTest {

    @Test
    fun istDateAndReleaseVersionAndFourLineParserWork() {
        val label = SyncAndVersionEngine.currentIstTimeLabel()
        assertTrue("Expected IST suffix but got: $label", label.endsWith(" IST"))

        // Title date extraction handles English, Hindi, and numeric formats
        assertEquals(
            "2026-12-12",
            SyncAndVersionEngine.extractDateFromTitle("12 Dec 2026 Current Affairs", 2026)
        )
        assertEquals(
            "2026-12-12",
            SyncAndVersionEngine.extractDateFromTitle("12 दिसंबर 2026 करंट अफेयर्स", 2026)
        )
        assertEquals(
            "2026-12-09",
            SyncAndVersionEngine.extractDateFromTitle("09/12/2026 Rajasthan Current Affairs", 2026)
        )
        assertEquals(5, SyncAndVersionEngine.recentDatesIst(5).size)

        // GitHub release version comparator
        assertTrue(SyncAndVersionEngine.isRemoteReleaseNewer("v2.0.0-build.15", "v1.9.0-build.14", "1.9.0"))
        assertTrue(SyncAndVersionEngine.isRemoteReleaseNewer("v2.0.0-build.16", "v2.0.0-build.15", "2.0.0"))
        assertFalse(SyncAndVersionEngine.isRemoteReleaseNewer("v2.0.0-build.15", "v2.0.0-build.15", "2.0.0"))

        assertEquals(
            "https://revantram.github.io/Current-affair/",
            SyncAndVersionEngine.buildGitHubPagesWebAppUrl("revantram/Current-affair")
        )
        assertEquals(
            "https://revantram.github.io/yuva-shakti-app/",
            SyncAndVersionEngine.buildGitHubPagesWebAppUrl("https://github.com/Revantram/yuva-shakti-app/")
        )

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
    }

    @Test
    fun geminiShareDefaultUrlAndAfInitDataExtractionWork() {
        assertEquals(
            "https://share.gemini.google/gqng4O7Qce8k",
            GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL
        )
        assertEquals(
            "https://share.gemini.google/9ieZTwSLKKkB",
            GeminiShareSyncEngine.GEMINI_REFINE_CHAT_URL
        )
        assertTrue(GeminiShareSyncEngine.isGeminiShareUrl(GeminiShareSyncEngine.GEMINI_REFINE_CHAT_URL))
        assertEquals(
            "https://share.gemini.google/gqng4O7Qce8k",
            GeminiShareSyncEngine.extractGeminiShareUrl(
                "आज का चैट https://share.gemini.google/gqng4O7Qce8k देखें"
            )
        )
        assertTrue(GeminiShareSyncEngine.isGeminiShareUrl(GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL))

        // Simulated Google WIZ AF_initDataCallback HTML with escaped newlines & Hindi Q&As inside <script>
        val sampleHtml = """
            <html><head><title>Gemini</title></head><body><div>Sign in</div>
            <script class="ds:1">
            AF_initDataCallback({key: 'ds:1', data: [[
              "12 दिसंबर 2026 करंट अफेयर्स\n\nराजस्थान करंट अफेयर्स\n1. राजस्थान सोलर पार्क विस्तार\nप्रश्न: राजस्थान के किस जिले में नया सोलर पार्क विस्तार शुरू किया गया?\nउत्तर: जैसलमेर\nविवरण: जैसलमेर में सौर ऊर्जा उत्पादन क्षमता बढ़ाने हेतु नया चरण शुरू हुआ।\n\nराष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर्स\n1. अंतर्राष्ट्रीय पर्वत दिवस 2026\nप्रश्न: प्रतिवर्ष अंतर्राष्ट्रीय पर्वत दिवस कब मनाया जाता है?\nउत्तर: 11 दिसंबर\nविवरण: संयुक्त राष्ट्र महासभा द्वारा 2003 से यह दिवस मनाया जा रहा है।"
            ]]});
            </script></body></html>
        """.trimIndent()

        val extracted = GeminiShareSyncEngine.extractTextFromGeminiHtml(sampleHtml)
        assertTrue("Expected extracted Hindi content from AF_initDataCallback", extracted.contains("जैसलमेर"))
        val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
            rawText = extracted,
            fallbackDate = "2026-12-12"
        )
        assertEquals(2, batches.size)
        val raj = batches.firstOrNull { it.category == CurrentAffairCategory.RAJASTHAN }
        val nat = batches.firstOrNull { it.category == CurrentAffairCategory.NATIONAL_INTERNATIONAL }
        assertTrue(raj != null && raj.items.first().answer == "जैसलमेर")
        assertTrue(nat != null && nat.items.first().answer == "11 दिसंबर")
    }

    @Test
    fun geminiShareParserHandlesMcqAndBulletFormatsAccurately() {
        val mcqChat = """
            12 दिसंबर 2026

            राजस्थान करंट अफेयर्स
            प्रश्न 1: राजस्थान में 'राइजिंग राजस्थान' ग्लोबल इन्वेस्टमेंट समिट का आयोजन कहाँ किया गया?
            (A) जोधपुर
            (B) जयपुर
            (C) उदयपुर
            (D) कोटा
            उत्तर: (B) जयपुर
            व्याख्या: जयपुर के JECC सीतापुरा में इस ग्लोबल इन्वेस्टमेंट समिट का आयोजन हुआ।

            राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर्स
            प्रश्न 1: भारत का पहला डिजिटल महाकुंभ किस शहर में आयोजित किया गया?
            (A) वाराणसी
            (B) हरिद्वार
            (C) प्रयागराज
            (D) उज्जैन
            उत्तर: (C) प्रयागराज
            मुख्य बिंदु: प्रयागराज में AI और डिजिटल नेविगेशन आधारित महाकुंभ आयोजित हुआ।
        """.trimIndent()

        val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
            rawText = mcqChat,
            fallbackDate = "2026-12-12"
        )
        assertEquals(2, batches.size)
        val raj = batches.first { it.category == CurrentAffairCategory.RAJASTHAN }
        val nat = batches.first { it.category == CurrentAffairCategory.NATIONAL_INTERNATIONAL }
        assertEquals(1, raj.items.size)
        assertTrue(raj.items.first().answer.contains("जयपुर"))
        assertTrue(raj.items.first().detail.contains("JECC"))
        assertEquals(1, nat.items.size)
        assertTrue(nat.items.first().answer.contains("प्रयागराज"))
    }

    @Test
    fun batchExecuteExtractionParsesMultiBulletQaAndRejectsLandingBoilerplate() {
        // 1. Google Gemini Hindi landing-page marketing HTML must NEVER be mistaken for Current Affairs
        val landingBoilerplateHtml = """
            <html><body>
            <script>
            var data = ["आपको उत्तर भारत घूमने के लिए बेहतरीन जगहें बताता हूँ। ∞https://www.gstatic.com/lamda/images/landing/a/i18n/hi/m1_img.png ∰माफ़ी के लिए मैसेज कैसे लिखूं और हिप-हॉप संगीत का इतिहास"];
            </script>
            </body></html>
        """.trimIndent()
        assertEquals("", GeminiShareSyncEngine.extractTextFromGeminiHtml(landingBoilerplateHtml))
        assertFalse(
            GeminiShareSyncEngine.hasMeaningfulCurrentAffairsText(
                "यह जगह इंडिया गेट है। आपको उत्तर भारत घूमने के लिए सुझाव चाहिए? ∰माफ़ी के लिए मैसेज कैसे लिखूं"
            )
        )

        // 2. Public Gemini Share batchexecute (`ujx1Bf`) response with multi-bullet विवरण and BOTH class links
        val turnMarkdown = """
            Utkarsh Classes के दोनों आधिकारिक चैनलों पर पिछले 24 घंटे (**12 दिसंबर 2026**) में अपलोड हुई दोनों नई दैनिक करंट अफेयर्स क्लासेस मिल गई हैं:

            1. **राष्ट्रीय एवं अंतर्राष्ट्रीय करेंट अफेयर्स (`Utkarsh Classes` — 12 दिसंबर 2026):**
               * **क्लास:** *12 December 2026 Current Affairs | Episode 2254*
               * **वीडियो लिंक:** [http://www.youtube.com/watch?v=_EaNzrehSj0](http://www.youtube.com/watch?v=_EaNzrehSj0)

            2. **राजस्थान करेंट अफेयर्स (`Rajasthan Utkarsh` — 12 दिसंबर 2026):**
               * **क्लास:** *12 December 2026 Rajasthan Current Affairs | Narendra Sir*
               * **वीडियो लिंक:** [https://www.youtube.com/live/RajClass123](https://www.youtube.com/live/RajClass123)

            ### राष्ट्रीय एवं अंतर्राष्ट्रीय करेंट अफेयर्स (12 दिसंबर 2026)

            **1. 19वें विश्व शतरंज चैंपियन**
            * **प्रश्न:** हाल ही में 19वें विश्व शतरंज चैंपियन कौन बने हैं?
            * **उत्तर:** **जावोखिर सिंदारोव (Javokhir Sindarov)** — उज्बेकिस्तान
            * **विवरण:**
              * उन्होंने फाइनल मुकाबले में शानदार प्रदर्शन कर खिताब जीता।
              * वे उज्बेकिस्तान के युवा ग्रैंडमास्टर हैं।

            ### राजस्थान करेंट अफेयर्स (12 दिसंबर 2026)

            **1. सांस्कृतिक कार्यक्रम 'माटी धुन'**
            * **प्रश्न:** प्रवासी राजस्थानी दिवस की पूर्व संध्या पर जयपुर में कौनसा सांस्कृतिक कार्यक्रम आयोजित हुआ?
            * **उत्तर:** **माटी धुन (Maati Dhun)**
            * **विवरण:**
              * इसमें राजस्थान के लोक कलाकारों ने विशेष प्रस्तुति दी।
              * *(अन्य प्रमुख आयोजन: 8 दिसंबर को खेतड़ी में शेखावाटी हेरिटेज कॉन्क्लेव आयोजित हुआ।)*
        """.trimIndent()

        // Double-escape like Google batchexecute wrb.fr payload
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        val innerJson = "[[null,[[[\"c_1\",\"r_1\"],null,null,null,[[\"rc_1\",[\"${esc(turnMarkdown)}\"]]]]]]]"
        val rpcBody = ")]}'\n1234\n[[\"wrb.fr\",\"ujx1Bf\",\"${esc(innerJson)}\",null,null,null,\"generic\"]]"

        val turns = GeminiShareSyncEngine.extractAssistantTurnsFromBatchExecute(rpcBody)
        assertEquals(1, turns.size)

        val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
            rawText = turns.joinToString("\n\n"),
            fallbackDate = "2026-12-12"
        )
        assertEquals(2, batches.size)

        val nat = batches.first { it.category == CurrentAffairCategory.NATIONAL_INTERNATIONAL }
        val raj = batches.first { it.category == CurrentAffairCategory.RAJASTHAN }
        assertEquals("2026-12-12", nat.date)
        assertEquals("https://www.youtube.com/watch?v=_EaNzrehSj0", nat.classVideoUrl)
        assertEquals(1, nat.items.size)
        assertTrue(nat.items.first().answer.contains("जावोखिर सिंदारोव"))
        assertTrue(nat.items.first().detail.contains("ग्रैंडमास्टर"))

        assertEquals("2026-12-12", raj.date)
        assertEquals("https://www.youtube.com/watch?v=RajClass123", raj.classVideoUrl)
        assertEquals(1, raj.items.size)
        assertTrue(raj.items.first().answer.contains("माटी धुन"))
        assertFalse(raj.items.first().detail.contains("*(अन्य"))

        // Clipboard export puts the exact class link at the very top for BOTH categories
        val natFullCopy = SyncAndVersionEngine.formatFullExport(nat.date, nat.classVideoUrl, nat.items)
        assertTrue(natFullCopy.startsWith("https://www.youtube.com/watch?v=_EaNzrehSj0\n\nतारीख: 2026-12-12"))

        val rajFullCopy = SyncAndVersionEngine.formatFullExport(raj.date, raj.classVideoUrl, raj.items)
        assertTrue(rajFullCopy.startsWith("https://www.youtube.com/watch?v=RajClass123\n\nतारीख: 2026-12-12"))

        val rajSingleCopy = SyncAndVersionEngine.formatSingleItemExport(
            title = raj.items.first().title,
            question = raj.items.first().question,
            answer = raj.items.first().answer,
            detail = raj.items.first().detail,
            videoUrl = raj.classVideoUrl
        )
        assertTrue(rajSingleCopy.startsWith("https://www.youtube.com/watch?v=RajClass123\n\n"))
        assertTrue(rajSingleCopy.contains("प्रश्न:"))
        assertTrue(rajSingleCopy.contains("उत्तर:"))

        // Gemini Share URL itself is never treated as a class link
        assertEquals("", SyncAndVersionEngine.extractCopyableClassLink(GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL))

        // Copy-history UI preview strips URLs completely so no link is shown in the app UI
        val preview = SyncAndVersionEngine.buildHistoryPreviewWithoutLinks(rajFullCopy)
        assertFalse("UI preview must hide class link", preview.contains("http"))
        assertFalse("UI preview must hide youtube link", preview.contains("youtube.com"))
        assertTrue(preview.contains("तारीख: 2026-12-12"))
    }

    @Test
    fun hindiDandaDateIntroAndSevenPmSchedulerWorkAccurately() {
        val multiDayTranscript = """
            आज 12 दिसंबर 2026 के करंट अफेयर्स के प्रश्न-उत्तर तैयार हैं।
            राजस्थान करंट अफेयर्स
            1. पुराना प्रश्न
            प्रश्न: 12 दिसंबर का राजस्थान प्रश्न क्या है?
            उत्तर: जयपुर
            विवरण: यह 12 दिसंबर का विवरण है।

            आज 13 दिसंबर 2026 के करंट अफेयर्स के प्रमुख प्रश्न-उत्तर नीचे दिए गए हैं।
            राजस्थान करंट अफेयर्स
            1. नया राजस्थान सम्मेलन
            प्रश्न: 13 दिसंबर 2026 को राजस्थान में कौन-सा नया अभियान शुरू हुआ?
            उत्तर: हरित राजस्थान मिशन
            विवरण: राज्य सरकार ने 13 दिसंबर को वृक्षारोपण अभियान की शुरुआत की।
        """.trimIndent()

        val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
            rawText = multiDayTranscript,
            fallbackDate = "2026-12-13"
        )
        val dec13 = batches.firstOrNull { it.date == "2026-12-13" && it.category == CurrentAffairCategory.RAJASTHAN }
        assertTrue("Expected 2026-12-13 batch parsed from danda intro line", dec13 != null)
        assertEquals("हरित राजस्थान मिशन", dec13!!.items.first().answer)

        // Verify 7:00 PM IST scheduler computes ~1 hour delay at 6:00 PM IST and ~23 hours at 8:00 PM IST
        val tz = TimeZone.getTimeZone("Asia/Kolkata")
        val sixPm = Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 13, 18, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val delayAt6Pm = DailyGeminiSyncJobService.computeMillisUntilNextSevenPmIst(sixPm)
        assertTrue("Expected ~1 hour delay at 6 PM IST, got $delayAt6Pm", delayAt6Pm in 3_550_000L..3_700_000L)

        val eightPm = Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 13, 20, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val delayAt8Pm = DailyGeminiSyncJobService.computeMillisUntilNextSevenPmIst(eightPm)
        assertTrue("Expected ~23 hours delay at 8 PM IST, got $delayAt8Pm", delayAt8Pm in 82_000_000L..83_500_000L)
    }

    @Test
    fun structuredAiJsonParserAndOfficialChannelsWorkAccurately() {
        assertEquals("UCxqCowPF4OO0AN17m12Nr0g", CurrentAffairCategory.RAJASTHAN.channelId)
        assertEquals("UC_yuiK5r5fo4i2orrgvub5A", CurrentAffairCategory.NATIONAL_INTERNATIONAL.channelId)

        val aiJson = """
            {
              "items": [
                {
                  "title": "1. राजस्थान जल संरक्षण अभियान 2026",
                  "question": "13 दिसंबर 2026 को राजस्थान सरकार ने किस नए जल संरक्षण अभियान की शुरुआत की?",
                  "answer": "मुख्यमंत्री जल स्वावलंबन 3.0",
                  "keyPoints": [
                    "यह अभियान **जयपुर** से प्रारंभ किया गया।",
                    "• इसमें राज्य के **50 जिलों** के जल स्रोतों का जीर्णोद्धार होगा।"
                  ]
                },
                {
                  "title": "अधूरा",
                  "question": "छोटा?",
                  "answer": "",
                  "keyPoints": []
                }
              ]
            }
        """.trimIndent()

        val parsed = CurrentAffairsAiEngine.parseStructuredQaJson(
            jsonString = aiJson,
            date = "2026-12-13",
            category = CurrentAffairCategory.RAJASTHAN
        )
        assertEquals(1, parsed.size)
        assertEquals("1. राजस्थान जल संरक्षण अभियान 2026", parsed[0].title)
        assertEquals("मुख्यमंत्री जल स्वावलंबन 3.0", parsed[0].answer)
        assertTrue(parsed[0].detail.contains("• यह अभियान **जयपुर** से प्रारंभ किया गया।"))
        assertTrue(parsed[0].detail.contains("• इसमें राज्य के **50 जिलों**"))
        assertFalse(parsed[0].detail.contains("• •"))

        // Exact user prompts for both categories
        assertTrue(
            CurrentAffairsAiEngine.promptInstructionForCategory(CurrentAffairCategory.NATIONAL_INTERNATIONAL)
                .contains("20 मिनट के बाद")
        )
        assertTrue(
            CurrentAffairsAiEngine.promptInstructionForCategory(CurrentAffairCategory.RAJASTHAN)
                .contains("सभी करंट अफेयर्स प्रश्नों की सूची")
        )

        // Corrupted Hinglish / Python script items from old chat turn MUST be rejected
        val corruptedItems = listOf(
            com.example.data.QaItem(
                id = "bad_1",
                title = "1. YouTube RSS + Transcript Fetcher (Python Script):",
                question = "* Utkarsh Rajasthan Exams aur Utkarsh Classes Jodhpur ke RSS feeds se aaj ki latest Current Affairs video ka ID nikalega.",
                answer = "* `youtube-transcript-api` library ka use karke video ke Hindi captions/transcript extract karega.",
                detail = ""
            ),
            com.example.data.QaItem(
                id = "bad_2",
                title = "2. Gemini API Processor (Q&A + MCQ Generator):",
                question = "* Transcript ko Google AI Studio (Gemini 2.5 Flash - Free Tier) API par bhejega.",
                answer = "* Wahi exact prompt chalega jo aapne video mein dikhaya.",
                detail = ""
            )
        )
        assertFalse(SyncAndVersionEngine.isValidCurrentAffairsItems(corruptedItems))
        assertTrue(SyncAndVersionEngine.isValidCurrentAffairsItems(parsed))

        // 20-minute offset filter in json3 captions excludes intro/revision (< 20m) and keeps post-20m Q&As
        val sampleJson3 = """
            {"events":[
              {"tStartMs":60000,"segs":[{"utf8":"नमस्कार साथियों आज हम कल के प्रश्नों का फटाफट रिवीजन करेंगे और मोटिवेशन सुनेंगे।"}]},
              {"tStartMs":1250000,"segs":[{"utf8":"आज का पहला मुख्य करंट अफेयर्स प्रश्न है कि भारत ने किस देश के साथ नया रक्षा समझौता किया है और इसका आयोजन नई दिल्ली में हुआ।"}]}
            ]}
        """.trimIndent()
        val after20Min = SyncAndVersionEngine.parseJson3Captions(sampleJson3, minStartMs = 20L * 60L * 1000L)
        assertFalse("Intro before 20 min must be excluded", after20Min.contains("मोटिवेशन"))
        assertTrue("Post-20-min Q&A must be kept", after20Min.contains("रक्षा समझौता"))

        // Revision / Maha-Revision classes MUST be eligible and start at 00:00 (not 20 min),
        // whereas regular National & International classes start at 20 min (1_200_000 ms).
        val sundayRevisionTitle = "13 December 2026 Sunday Weekly Current Affairs महारिवीजन | Kumar Gaurav Sir"
        val regularNationalTitle = "12 December 2026 Daily Current Affairs | फूल पत्ती वाली क्लास | Kumar Gaurav Sir"
        assertTrue(SyncAndVersionEngine.isRevisionOrMahaRevisionClass(sundayRevisionTitle))
        assertFalse(SyncAndVersionEngine.isRevisionOrMahaRevisionClass(regularNationalTitle))
        assertTrue(
            SyncAndVersionEngine.isEligibleDailyClass(
                com.example.data.VideoFeedCandidate("rev1", sundayRevisionTitle, "https://www.youtube.com/watch?v=rev1", "2026-12-13"),
                CurrentAffairCategory.NATIONAL_INTERNATIONAL
            )
        )
        assertEquals(
            0L,
            CurrentAffairsAiEngine.resolveTranscriptStartOffsetMs(
                CurrentAffairCategory.NATIONAL_INTERNATIONAL,
                sundayRevisionTitle
            )
        )
        assertEquals(
            20L * 60L * 1000L,
            CurrentAffairsAiEngine.resolveTranscriptStartOffsetMs(
                CurrentAffairCategory.NATIONAL_INTERNATIONAL,
                regularNationalTitle
            )
        )
        assertTrue(
            CurrentAffairsAiEngine.promptInstructionForCategory(
                CurrentAffairCategory.NATIONAL_INTERNATIONAL,
                isRevisionClass = true
            ).contains("रिवीजन / महारिवीजन")
        )

        // Sunday (2026-12-13) has NO Rajasthan CA class, while National & International runs normally
        assertTrue(SyncAndVersionEngine.isSundayDate("2026-12-13"))
        assertFalse(SyncAndVersionEngine.isSundayDate("2026-12-12"))
        assertFalse(
            SyncAndVersionEngine.isCategoryScheduledOnDate(CurrentAffairCategory.RAJASTHAN, "2026-12-13")
        )
        assertTrue(
            SyncAndVersionEngine.isCategoryScheduledOnDate(CurrentAffairCategory.NATIONAL_INTERNATIONAL, "2026-12-13")
        )
        assertTrue(
            SyncAndVersionEngine.isCategoryScheduledOnDate(CurrentAffairCategory.RAJASTHAN, "2026-12-12")
        )

        // Multi-date / Sunday Weekly Revision range titles MUST resolve to the end (broadcast) date
        assertEquals(
            "2026-12-13",
            SyncAndVersionEngine.extractDateFromTitle("Weekly Current Affairs Revision | 7 Dec to 13 Dec 2026 | Kumar Gaurav Sir", 2026)
        )
        assertEquals(
            "2026-12-13",
            SyncAndVersionEngine.extractDateFromTitle("07-13 दिसंबर 2026 साप्ताहिक महारिवीजन | करंट अफेयर्स", 2026)
        )
        assertTrue(
            SyncAndVersionEngine.extractAllDatesFromTitle("7 से 13 दिसंबर 2026 महारिवीजन", 2026)
                .containsAll(listOf("2026-12-07", "2026-12-13"))
        )
        assertEquals(
            "2026-12-13",
            SyncAndVersionEngine.resolveBestClassDate(
                title = "Sunday Weekly Current Affairs Revision | 7 Dec to 13 Dec",
                watchBroadcastDateIst = "2026-12-13",
                rssPublishedDateIst = "2026-12-13",
                allowedDates = setOf("2026-12-13")
            )
        )

        // Direct YouTube Share text & category auto-detection
        assertEquals(
            "https://www.youtube.com/watch?v=_EaNzrehSj0",
            SyncAndVersionEngine.extractYouTubeWatchUrl(
                "13 Dec Current Affairs Class\nhttps://youtu.be/_EaNzrehSj0?si=xyz123"
            )
        )
        assertEquals(
            CurrentAffairCategory.RAJASTHAN,
            CurrentAffairsAiEngine.resolveCategoryFromVideoMeta(
                title = "12 Dec 2026 Rajasthan Current Affairs | Narendra Sir",
                authorName = "Utkarsh Rajasthan Exams",
                fallbackCategory = CurrentAffairCategory.NATIONAL_INTERNATIONAL
            )
        )
        assertEquals(
            CurrentAffairCategory.NATIONAL_INTERNATIONAL,
            CurrentAffairsAiEngine.resolveCategoryFromVideoMeta(
                title = "13 Dec 2026 फूल पत्ती वाली क्लास महारिवीजन | Kumar Gaurav Sir",
                authorName = "Utkarsh Classes",
                fallbackCategory = CurrentAffairCategory.RAJASTHAN
            )
        )

        // Exact link + Hindi prompt builder for 1-tap Gemini backup
        val natPromptBundle = CurrentAffairsAiEngine.buildPromptWithVideoLink(
            videoUrl = "https://www.youtube.com/live/_EaNzrehSj0",
            category = CurrentAffairCategory.NATIONAL_INTERNATIONAL,
            isRevisionClass = false
        )
        assertTrue(natPromptBundle.startsWith("https://www.youtube.com/watch?v=_EaNzrehSj0\n\n"))
        assertTrue(natPromptBundle.contains("20 मिनट के बाद"))

        val revPromptBundle = CurrentAffairsAiEngine.buildPromptWithVideoLink(
            videoUrl = "https://youtu.be/RevVideo123",
            category = CurrentAffairCategory.NATIONAL_INTERNATIONAL,
            isRevisionClass = true
        )
        assertTrue(revPromptBundle.startsWith("https://www.youtube.com/watch?v=RevVideo123\n\n"))
        assertTrue(revPromptBundle.contains("रिवीजन / महारिवीजन"))

        // Per-category IST class completion windows:
        // National & International: 6:30–8:00 AM -> eligible from 8:00 AM IST onward
        // Rajasthan: 6:00–7:00 PM (Mon–Sat) -> eligible from 7:00 PM IST onward
        val istTz = TimeZone.getTimeZone("Asia/Kolkata")
        fun istTime(day: Int, hour: Int, min: Int): Long = Calendar.getInstance(istTz).apply {
            set(2026, Calendar.DECEMBER, day, hour, min, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val mon759Am = istTime(14, 7, 59)
        val mon800Am = istTime(14, 8, 0)
        val mon659Pm = istTime(14, 18, 59)
        val mon700Pm = istTime(14, 19, 0)

        assertFalse(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.NATIONAL_INTERNATIONAL, "2026-12-14", mon759Am))
        assertFalse(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.RAJASTHAN, "2026-12-14", mon759Am))

        assertTrue(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.NATIONAL_INTERNATIONAL, "2026-12-14", mon800Am))
        assertFalse(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.RAJASTHAN, "2026-12-14", mon800Am))

        assertTrue(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.NATIONAL_INTERNATIONAL, "2026-12-14", mon659Pm))
        assertFalse(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.RAJASTHAN, "2026-12-14", mon659Pm))

        assertTrue(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.NATIONAL_INTERNATIONAL, "2026-12-14", mon700Pm))
        assertTrue(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.RAJASTHAN, "2026-12-14", mon700Pm))

        // Past dates (13 Dec Sunday = National only; 12 Dec Saturday = both) are immediately eligible even at 7:59 AM IST
        assertTrue(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.NATIONAL_INTERNATIONAL, "2026-12-13", mon759Am))
        assertFalse(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.RAJASTHAN, "2026-12-13", mon759Am))
        assertTrue(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.RAJASTHAN, "2026-12-12", mon759Am))
        assertFalse(SyncAndVersionEngine.isCategoryEligibleToSyncNow(CurrentAffairCategory.NATIONAL_INTERNATIONAL, "2026-12-15", mon700Pm))

        // Dual-window scheduler picks 8:05 AM IST from 7:00 AM, 7:05 PM IST from 9:00 AM, and tomorrow 8:05 AM from 8:00 PM
        val delayFrom7Am = DailyGeminiSyncJobService.computeMillisUntilNextSyncWindowIst(istTime(14, 7, 0))
        assertTrue("Expected ~1h5m until 8:05 AM IST, got $delayFrom7Am", delayFrom7Am in 3_800_000L..4_000_000L)
        val delayFrom9Am = DailyGeminiSyncJobService.computeMillisUntilNextSyncWindowIst(istTime(14, 9, 0))
        assertTrue("Expected ~10h5m until 7:05 PM IST, got $delayFrom9Am", delayFrom9Am in 36_200_000L..36_400_000L)
        val delayFrom8Pm = DailyGeminiSyncJobService.computeMillisUntilNextSyncWindowIst(istTime(14, 20, 0))
        assertTrue("Expected ~12h5m until tomorrow 8:05 AM IST, got $delayFrom8Pm", delayFrom8Pm in 43_400_000L..43_600_000L)

        assertTrue(DailyGeminiSyncJobService.formatNextSyncWindowLabelIst(istTime(14, 7, 0)).contains("8:05 AM IST"))
        assertTrue(DailyGeminiSyncJobService.formatNextSyncWindowLabelIst(istTime(14, 9, 0)).contains("7:05 PM IST"))
        assertTrue(DailyGeminiSyncJobService.formatNextSyncWindowLabelIst(istTime(13, 9, 0)).contains("कल सुबह 8:05 AM IST"))
        assertTrue(DailyGeminiSyncJobService.formatNextSyncWindowLabelIst(istTime(14, 20, 0)).contains("कल सुबह 8:05 AM IST"))

        assertEquals("13 December 2026", SyncAndVersionEngine.formatDateForYouTubeSearch("2026-12-13"))
    }

    @Test
    fun dec13SundayRevisionAndDec14LiveSharePatternParseAccurately() {
        val realShareTranscript = """
            आज रविवार (**13 दिसंबर 2026**) होने के कारण दोनों आधिकारिक चैनलों पर स्थिति इस प्रकार है:

            1. **राष्ट्रीय एवं अंतर्राष्ट्रीय करेंट अफेयर्स (`Utkarsh Classes`):**
               * आज दैनिक करंट अफेयर्स के स्थान पर कुमार गौरव सर की संपूर्ण रिवीजन क्लास अपलोड हुई है: *1-12 December 2026 Current Affairs | Current Affairs Revision | Kumar Gaurav Sir*
            2. **राजस्थान करेंट अफेयर्स (`Utkarsh Rajasthan Exams`):**
               * आधिकारिक चैनल `@utkarshrajasthanexams` पर रविवार होने के कारण आज नरेंद्र सर की कोई नई दैनिक राजस्थान करंट अफेयर्स क्लास अपलोड नहीं हुई है (अगली नियमित क्लास कल **सोमवार, 14 दिसंबर** को होगी)।

            ---

            ### आज की रिवीजन क्लास (13 दिसंबर 2026) — प्रमुख प्रश्न-उत्तर (1 से 12 दिसंबर 2026 का संपूर्ण रिवीजन)

            **1. प्रमुख अंतर्राष्ट्रीय नियुक्तियां व राजनीति (1–12 दिसंबर 2026)**
            * **प्रश्न:** हाल ही में स्पेन और स्वीडन के नए प्रधानमंत्री तथा इजराइल के 15वें प्रधानमंत्री कौन बने हैं?
            * **उत्तर:** स्पेन: **अल्बर्टो नुनेज फीझो**; स्वीडन: **उल्फ क्रिस्टरसन**; इजराइल: **गादी आइजनकोट**
            * **विवरण:**
              * **क्रिस्टीन लेगार्ड** को विश्व आर्थिक मंच (WEF) का अगला अध्यक्ष चुना गया है।

            ---
            आज की संपूर्ण रिवीजन क्लास देखने के लिए आप [1-12 December 2026 Current Affairs Revision by Kumar Gaurav Sir](http://www.youtube.com/watch?v=vWJ-HDFxiE4) देख सकते हैं।

            Utkarsh Classes के आधिकारिक चैनल पर पिछले 24 घंटे (**14 दिसंबर 2026**) में कुमार गौरव सर की नई दैनिक करंट अफेयर्स क्लास (**Episode 2256**) अपलोड हुई है।
            * **राष्ट्रीय एवं अंतर्राष्ट्रीय करेंट अफेयर्स (`Utkarsh Classes` — 14 दिसंबर 2026):**
              * **क्लास:** *14 December 2026 Current Affairs | Episode 2256 | Current Affairs Today | Kumar Gaurav Sir*
              * **वीडियो लिंक:** [http://www.youtube.com/watch?v=xNyPJSV34oU](http://www.youtube.com/watch?v=xNyPJSV34oU)

            ---

            ### भाग 1: राष्ट्रीय एवं अंतर्राष्ट्रीय करेंट अफेयर्स (14 दिसंबर 2026 — कुमार गौरव सर, Episode 2256)

            **1. अमेरिका (USA) की मेजबानी में 'G20 समिट 2026' प्रारंभ**
            * **प्रश्न:** 14 और 15 दिसंबर 2026 को 'G20 शिखर सम्मेलन 2026' किस देश की मेजबानी और अध्यक्षता में आयोजित किया जा रहा है?
            * **उत्तर:** **संयुक्त राज्य अमेरिका (USA)** — आयोजन स्थल: **मियामी, फ्लोरिडा**; अध्यक्षता: **डोनाल्ड ट्रंप**
            * **विवरण:**
              * **थीम 2026:** *"समृद्धि को बढ़ावा देना और ठोस परिणाम देना"*।

            ---

            ### भाग 2: राजस्थान करेंट अफेयर्स अपडेट (`Utkarsh Rajasthan Exams`)
            * `@utkarshrajasthanexams` चैनल पर आज शाम की नरेंद्र सर की दैनिक राजस्थान करंट अफेयर्स क्लास का वीडियो अभी लाइव/प्रोसेसिंग चरण में है।

            आज की मुख्य राष्ट्रीय एवं अंतर्राष्ट्रीय क्लास देखने के लिए आप यह वीडियो देख सकते हैं: [14 December 2026 Current Affairs | Episode 2256 by Kumar Gaurav Sir](http://www.youtube.com/watch?v=xNyPJSV34oU)
        """.trimIndent()

        val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
            rawText = realShareTranscript,
            fallbackDate = "2026-12-14"
        )

        val dec13Nat = batches.firstOrNull {
            it.date == "2026-12-13" && it.category == CurrentAffairCategory.NATIONAL_INTERNATIONAL
        }
        val dec13Raj = batches.firstOrNull {
            it.date == "2026-12-13" && it.category == CurrentAffairCategory.RAJASTHAN
        }
        val dec14Nat = batches.firstOrNull {
            it.date == "2026-12-14" && it.category == CurrentAffairCategory.NATIONAL_INTERNATIONAL
        }

        assertTrue("Dec 13 Sunday Revision MUST be saved under NATIONAL_INTERNATIONAL", dec13Nat != null)
        assertEquals(null, dec13Raj)
        assertEquals("https://www.youtube.com/watch?v=vWJ-HDFxiE4", dec13Nat!!.classVideoUrl)
        assertEquals(1, dec13Nat.items.size)

        assertTrue("Dec 14 National MUST be saved under NATIONAL_INTERNATIONAL", dec14Nat != null)
        assertEquals("https://www.youtube.com/watch?v=xNyPJSV34oU", dec14Nat!!.classVideoUrl)
        assertEquals(1, dec14Nat.items.size)
        assertTrue(dec14Nat.items.first().answer.contains("संयुक्त राज्य अमेरिका"))
    }

    @Test
    fun geminiOnboardingSetupChatterIsExcludedAndNeverPollutesToday() {
        val onboardingSetupTurn = """
            हाँ, यह संभव है!
            ### इसे ऑटोमेटिक (अपने आप) करने के लिए क्या करना होगा?
            1. **एक तय समय चुनें:** आपको बस यह तय करना है कि आप रोज़ किस समय करंट अफेयर्स के प्रश्न-उत्तर तैयार चाहते हैं (जैसे: "रोज़ सुबह 10 बजे" या "रोज़ रात 8 बजे")।
            2. **मुझे निर्देश दें:** इसी चैट में मुझे बताएं ताकि मैं Scheduled Actions (Left sidebar) के लिए सेटअप कर सकूँ।
        """.trimIndent()

        assertFalse(GeminiShareSyncEngine.hasMeaningfulCurrentAffairsText(onboardingSetupTurn))

        val corruptedSetupItem = com.example.data.QaItem(
            id = "setup_1",
            title = "1. एक तय समय चुनें",
            question = "एक तय समय चुनें के संबंध में प्रमुख तथ्य क्या हैं?",
            answer = "आपको बस यह तय करना है कि आप रोज़ किस समय करंट अफेयर्स के प्रश्न-उत्तर तैयार चाहते हैं",
            detail = "आपको बस यह तय करना है..."
        )
        assertTrue(SyncAndVersionEngine.isCorruptedNonCurrentAffairsItem(corruptedSetupItem))
        assertFalse(SyncAndVersionEngine.isValidCurrentAffairsItems(listOf(corruptedSetupItem)))

        // Even if onboarding text accidentally appears before dated Dec 14 turns, undated preamble
        // must be discarded rather than stamped onto fallbackDate = 2026-12-14.
        val mixedTranscript = """
            $onboardingSetupTurn

            ### भाग 1: राष्ट्रीय एवं अंतर्राष्ट्रीय करेंट अफेयर्स (14 दिसंबर 2026 — कुमार गौरव सर, Episode 2256)
            * **वीडियो लिंक:** [http://www.youtube.com/watch?v=xNyPJSV34oU](http://www.youtube.com/watch?v=xNyPJSV34oU)

            **1. अमेरिका (USA) की मेजबानी में 'G20 समिट 2026' प्रारंभ**
            * **प्रश्न:** 14 और 15 दिसंबर 2026 को 'G20 शिखर सम्मेलन 2026' किस देश की मेजबानी और अध्यक्षता में आयोजित किया जा रहा है?
            * **उत्तर:** **संयुक्त राज्य अमेरिका (USA)** — आयोजन स्थल: **मियामी, फ्लोरिडा**
            * **विवरण:**
              * **थीम 2026:** "समृद्धि को बढ़ावा देना और ठोस परिणाम देना"।
        """.trimIndent()

        val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
            rawText = mixedTranscript,
            fallbackDate = "2026-12-14"
        )
        val dec14Nat = batches.firstOrNull {
            it.date == "2026-12-14" && it.category == CurrentAffairCategory.NATIONAL_INTERNATIONAL
        }
        assertTrue("Expected Dec 14 National batch", dec14Nat != null)
        assertEquals(1, dec14Nat!!.items.size)
        assertFalse(dec14Nat.items.any { it.title.contains("एक तय समय चुनें") })
        assertTrue(dec14Nat.items.first().title.contains("G20"))
    }

    @Test
    fun selectLatestQaTurnsNeverDropsDec14EvenWhenEarlyTurnMentionsFutureDate() {
        val earlyTurnWithFutureDate = """
            ### वार्षिक परीक्षा कैलेंडर (31 दिसंबर तक की योजना)
            * **प्रश्न:** आगामी परीक्षाओं की तैयारी कब तक पूरी करनी है?
            * **उत्तर:** 31 दिसंबर 2026 तक।
            * **विवरण:** **नियमित रिवीजन** जारी रखें।
        """.trimIndent()

        val fillerTurns = (1..15).map { idx ->
            """
            ### राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर्स ($idx दिसंबर 2026)
            * **प्रश्न:** $idx दिसंबर 2026 का प्रमुख राष्ट्रीय करंट अफेयर प्रश्न क्या है?
            * **उत्तर:** उत्तर क्रमांक $idx
            * **विवरण:** **मुख्य तथ्य $idx**।
            """.trimIndent()
        }

        val dec14LatestTurn = """
            ### भाग 1: राष्ट्रीय एवं अंतर्राष्ट्रीय करेंट अफेयर्स (14 दिसंबर 2026 — कुमार गौरव सर, Episode 2256)
            * **वीडियो लिंक:** [http://www.youtube.com/watch?v=xNyPJSV34oU](http://www.youtube.com/watch?v=xNyPJSV34oU)
            **1. अमेरिका (USA) की मेजबानी में 'G20 समिट 2026' प्रारंभ**
            * **प्रश्न:** 14 और 15 दिसंबर 2026 को 'G20 शिखर सम्मेलन 2026' कहाँ आयोजित हो रहा है?
            * **उत्तर:** संयुक्त राज्य अमेरिका (USA)
            * **विवरण:**
              * आयोजन स्थल: **मियामी, फ्लोरिडा**।
            """.trimIndent()

        val allTurns = listOf(earlyTurnWithFutureDate) + fillerTurns + listOf(dec14LatestTurn)
        val selected = GeminiShareSyncEngine.selectLatestQaTurns(
            allTurns = allTurns,
            recentAllowedDates = setOf("2026-12-14", "2026-12-13", "2026-12-12")
        )
        assertTrue("Newest 14 दिसंबर turn must be retained", selected.any { it.contains("14 दिसंबर 2026") && it.contains("G20") })
        assertFalse("Oldest unrelated turn must not be retained over Dec 14", selected.any { it.contains("वार्षिक परीक्षा कैलेंडर") })

        val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
            rawText = selected.joinToString("\n\n"),
            fallbackDate = "2026-12-14"
        )
        val dec14 = batches.firstOrNull { it.date == "2026-12-14" && it.category == CurrentAffairCategory.NATIONAL_INTERNATIONAL }
        assertTrue("Dec 14 National batch must parse cleanly", dec14 != null && dec14.items.isNotEmpty())
        assertEquals("https://www.youtube.com/watch?v=xNyPJSV34oU", dec14!!.classVideoUrl)
    }

    @Test
    fun shareableWebPayloadFragmentRoundTripsAccurately() {
        val sampleRecord = com.example.data.DailyRecord(
            id = "2026-12-16_rajasthan",
            date = "2026-12-16",
            category = CurrentAffairCategory.RAJASTHAN.wireValue,
            videoId = "abc123xyz",
            videoUrl = "https://www.youtube.com/watch?v=abc123xyz",
            items = listOf(
                com.example.data.QaItem(
                    id = "q1",
                    title = "1. राजस्थान सोलर पार्क विस्तार",
                    question = "राजस्थान में नया सोलर पार्क कहाँ शुरू किया गया?",
                    answer = "जैसलमेर",
                    detail = "• मुख्य बिंदु एवं नोट्स\n• सौर ऊर्जा क्षमता में वृद्धि।"
                )
            ),
            createdAtMillis = 1797400000000L
        )
        val fragment = SyncAndVersionEngine.buildShareableWebPayloadFragment(listOf(sampleRecord))
        assertTrue("Expected #s= fragment, got: $fragment", fragment.startsWith("#s="))

        val encoded = fragment.removePrefix("#s=")
        val b64 = encoded.replace('-', '+').replace('_', '/')
        val padded = b64 + "=".repeat((4 - b64.length % 4) % 4)
        val gzBytes = java.util.Base64.getDecoder().decode(padded)
        val decompressed = java.util.zip.GZIPInputStream(gzBytes.inputStream()).bufferedReader(Charsets.UTF_8).readText()
        assertTrue(decompressed.contains("2026-12-16"))
        assertTrue(decompressed.contains("जैसलमेर"))
        assertTrue(decompressed.contains("https://www.youtube.com/watch?v=abc123xyz"))

        // Inverse decoder used by Android incoming share/link handler must reconstruct the exact DailyRecord
        val decoded = SyncAndVersionEngine.decodeShareableWebPayloadFragment(
            "https://revantram.github.io/Current-affair/$fragment"
        )
        assertEquals(1, decoded.size)
        assertEquals("2026-12-16_rajasthan", decoded[0].id)
        assertEquals("https://www.youtube.com/watch?v=abc123xyz", decoded[0].videoUrl)
        assertEquals("जैसलमेर", decoded[0].items.first().answer)
    }

    @Test
    fun cloudSyncSnapshotAndTombstoneMergeWorkAccurately() {
        val now = 1797400500000L
        val olderRecord = com.example.data.DailyRecord(
            id = "2026-12-15_national_international",
            date = "2026-12-15",
            category = CurrentAffairCategory.NATIONAL_INTERNATIONAL.wireValue,
            videoId = "vidOld",
            videoUrl = "https://www.youtube.com/watch?v=vidOld",
            items = listOf(
                com.example.data.QaItem(
                    id = "q_old",
                    title = "1. पुराना राष्ट्रीय करंट अफेयर",
                    question = "15 दिसंबर 2026 का प्रमुख राष्ट्रीय करंट अफेयर प्रश्न क्या है?",
                    answer = "नई दिल्ली",
                    detail = "• स्थान: नई दिल्ली में सम्मेलन आयोजित हुआ।"
                )
            ),
            createdAtMillis = now - 500_000L,
            updatedAtMillis = now - 400_000L
        )
        val newerRemoteRecord = olderRecord.copy(
            videoId = "vidNew",
            videoUrl = "https://www.youtube.com/watch?v=vidNew",
            items = olderRecord.items + com.example.data.QaItem(
                id = "q_new",
                title = "2. नया अंतर्राष्ट्रीय समझौता",
                question = "भारत ने किस देश के साथ ऊर्जा समझौते पर हस्ताक्षर किए?",
                answer = "जापान",
                detail = "• प्रमुख तथ्य: स्वच्छ ऊर्जा क्षेत्र में सहयोग बढ़ेगा।"
            ),
            updatedAtMillis = now - 100_000L
        )
        val deletedRecord = com.example.data.DailyRecord(
            id = "2026-12-14_rajasthan",
            date = "2026-12-14",
            category = CurrentAffairCategory.RAJASTHAN.wireValue,
            videoId = "vidDel",
            videoUrl = "https://www.youtube.com/watch?v=vidDel",
            items = olderRecord.items,
            createdAtMillis = now - 600_000L,
            updatedAtMillis = now - 300_000L
        )

        val localTombstones = mapOf("2026-12-14_rajasthan" to (now - 10_000L))
        val remoteTombstones = mapOf(
            "2026-12-14_rajasthan" to (now - 50_000L),
            "2026-12-10_rajasthan" to (now - 8L * 24L * 60L * 60L * 1000L) // expired >7d tombstone
        )
        val mergedTombstones = SyncAndVersionEngine.mergeTombstones(
            local = localTombstones,
            remote = remoteTombstones,
            nowMillis = now
        )
        assertEquals(1, mergedTombstones.size)
        assertEquals(now - 10_000L, mergedTombstones["2026-12-14_rajasthan"])

        val serializedTomb = SyncAndVersionEngine.serializeTombstonesJson(mergedTombstones)
        assertEquals(mergedTombstones, SyncAndVersionEngine.parseTombstonesJson(serializedTomb))

        val mergedRecords = SyncAndVersionEngine.mergeCloudRecords(
            localRecords = listOf(olderRecord, deletedRecord),
            remoteRecords = listOf(newerRemoteRecord),
            tombstones = mergedTombstones
        )
        assertEquals(1, mergedRecords.size)
        assertEquals(2, mergedRecords[0].items.size)
        assertEquals("https://www.youtube.com/watch?v=vidNew", mergedRecords[0].videoUrl)

        val localPinKeep = com.example.data.PinnedItem(
            id = "pin_1",
            itemId = "q_new",
            date = "2026-12-15",
            category = CurrentAffairCategory.NATIONAL_INTERNATIONAL.wireValue,
            title = "2. नया अंतर्राष्ट्रीय समझौता",
            question = "भारत ने किस देश के साथ ऊर्जा समझौते पर हस्ताक्षर किए?",
            answer = "जापान",
            detail = "• प्रमुख तथ्य: स्वच्छ ऊर्जा क्षेत्र में सहयोग बढ़ेगा।",
            videoUrl = "https://www.youtube.com/watch?v=vidNew",
            createdAtMillis = now
        )
        val remoteUnpinned = localPinKeep.copy(
            id = "pin_unpinned",
            itemId = "q_old",
            title = "1. पुराना राष्ट्रीय करंट अफेयर",
            answer = "नई दिल्ली",
            createdAtMillis = now - 50_000L
        )
        val repinnedNewer = remoteUnpinned.copy(
            id = "pin_repin",
            itemId = "q_repin",
            createdAtMillis = now + 20_000L
        )
        val pinTombstones = mapOf(
            "pin_unpinned" to (now - 10_000L),
            "pin_repin" to (now - 10_000L)
        )
        val mergedPins = SyncAndVersionEngine.mergePins(
            localPins = listOf(localPinKeep, repinnedNewer),
            remotePins = listOf(remoteUnpinned),
            deletedPins = pinTombstones
        )
        assertEquals(2, mergedPins.size)
        assertFalse(mergedPins.any { it.id == "pin_unpinned" })
        assertTrue(mergedPins.any { it.id == "pin_1" })
        assertTrue(mergedPins.any { it.id == "pin_repin" })

        val snapshot = SyncAndVersionEngine.CloudSyncSnapshot(
            updatedAt = now,
            records = mergedRecords,
            pins = mergedPins,
            deletedRecords = mergedTombstones,
            deletedPins = pinTombstones,
            theme = "emerald",
            font = "noto"
        )
        val json = SyncAndVersionEngine.serializeCloudSyncSnapshotJson(snapshot)
        val parsed = SyncAndVersionEngine.parseCloudSyncSnapshotJson(json)
        assertTrue(parsed != null)
        assertEquals(now, parsed!!.updatedAt)
        assertEquals(1, parsed.records.size)
        assertEquals(2, parsed.records[0].items.size)
        assertEquals(2, parsed.pins.size)
        assertTrue(parsed.pins.any { it.answer == "जापान" })
        assertEquals("emerald", parsed.theme)
        assertEquals("noto", parsed.font)
        assertEquals(mergedTombstones, parsed.deletedRecords)
        assertEquals(pinTombstones, parsed.deletedPins)
    }
}

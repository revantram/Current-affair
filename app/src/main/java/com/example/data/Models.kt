package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import com.squareup.moshi.JsonClass

enum class CurrentAffairCategory(
    val wireValue: String,
    val labelHi: String,
    val sourceHintHi: String,
    val sourceUrl: String
) {
    RAJASTHAN(
        wireValue = "rajasthan",
        labelHi = "राजस्थान करंट अफेयर",
        sourceHintHi = "स्रोत: Utkarsh Rajasthan (शाम)",
        sourceUrl = "https://youtube.com/@utkarshrajasthanexams"
    ),
    NATIONAL_INTERNATIONAL(
        wireValue = "national_international",
        labelHi = "राष्ट्रीय एवं अंतर्राष्ट्रीय",
        sourceHintHi = "स्रोत: राष्ट्रीय/अंतर्राष्ट्रीय प्लेलिस्ट (सुबह 6:30)",
        sourceUrl = "https://youtube.com/playlist?list=PLOXTRjfQ1uOk"
    );

    companion object {
        fun fromWire(value: String?): CurrentAffairCategory =
            entries.firstOrNull { it.wireValue == value } ?: RAJASTHAN
    }
}

enum class AppBackgroundTheme(val wireValue: String, val displayLabel: String) {
    OLED("oled", "Pure OLED Black"),
    OCEAN("ocean", "Deep Ocean Blue"),
    AURORA("aurora", "Aurora Dark"),
    SLATE("slate", "Frosted Slate");

    companion object {
        fun fromWire(value: String?): AppBackgroundTheme =
            entries.firstOrNull { it.wireValue == value } ?: OLED
    }
}

enum class AppFontSize(val wireValue: String, val labelHi: String, val scaleFactor: Float) {
    SMALL("small", "छोटा", 0.90f),
    MEDIUM("medium", "सामान्य", 1.00f),
    LARGE("large", "बड़ा", 1.15f);

    companion object {
        fun fromWire(value: String?): AppFontSize =
            entries.firstOrNull { it.wireValue == value } ?: MEDIUM
    }
}

@Keep
@IgnoreExtraProperties
data class QaItem(
    val id: String = "",
    val title: String = "",
    val question: String = "",
    val answer: String = "",
    val detail: String = ""
) {
    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "id" to id.take(128),
        "title" to title.take(300),
        "question" to question.take(1000),
        "answer" to answer.take(500),
        "detail" to detail.take(4000)
    )
}

@Keep
@IgnoreExtraProperties
data class DailyRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val date: String = "",
    val category: String = CurrentAffairCategory.RAJASTHAN.wireValue,
    val videoId: String = "",
    val videoUrl: String = "",
    val items: List<QaItem> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun categoryEnum(): CurrentAffairCategory = CurrentAffairCategory.fromWire(category)
}

@Keep
@IgnoreExtraProperties
data class PinnedItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val itemId: String = "",
    val date: String = "",
    val category: String = CurrentAffairCategory.RAJASTHAN.wireValue,
    val title: String = "",
    val question: String = "",
    val answer: String = "",
    val detail: String = "",
    val videoUrl: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CopyHistoryEntry(
    @DocumentId val id: String = "",
    val userId: String = "",
    val date: String = "",
    val category: String = CurrentAffairCategory.RAJASTHAN.wireValue,
    val preview: String = "",
    val fullText: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class UserPreferences(
    @DocumentId val id: String = "",
    val userId: String = "",
    val backgroundTheme: String = AppBackgroundTheme.OLED.wireValue,
    val fontSize: String = AppFontSize.MEDIUM.wireValue,
    val lastSyncDate: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun themeEnum(): AppBackgroundTheme = AppBackgroundTheme.fromWire(backgroundTheme)
    fun fontEnum(): AppFontSize = AppFontSize.fromWire(fontSize)
}

@JsonClass(generateAdapter = true)
data class VersionConfig(
    val currentVersion: String = "1.0.0",
    val latestVersion: String = "1.1.0",
    val releaseTitle: String = "नया अपडेट उपलब्ध है",
    val changelog: List<String> = emptyList(),
    val downloadUrl: String = ""
)

object SeedData {
    const val SEED_DATE = "2026-12-10"
    const val SEED_VIDEO_ID = "HlPzlqsXpaM"
    const val SEED_VIDEO_URL = "https://www.youtube.com/live/HlPzlqsXpaM"

    val rajasthan10Dec2026Items: List<QaItem> = listOf(
        QaItem(
            id = "raj_2026_12_10_1",
            title = "1. प्रवासी राजस्थानी दिवस 2026 का आयोजन स्थल",
            question = "10 दिसंबर 2026 को आयोजित 'प्रवासी राजस्थानी दिवस 2026' के दूसरे संस्करण का आयोजन कहाँ किया गया?",
            answer = "जेईईसीसी (JECC), सीतापुरा (जयपुर)",
            detail = "इस आयोजन में 43 देशों से पंजीकरण प्राप्त हुए; इसके मुख्य आयोजक राजस्थान फाउंडेशन, बीआईपी (BIP) और रीको (RIICO) रहे तथा इंडस्ट्री पार्टनर सीआईआई (CII) था। इस अवसर पर 'कॉमन एप्लीकेशन फॉर्म 2.0' और 'राज सपोर्ट डेवलपमेंट 2.0' का शुभारंभ किया गया तथा पांच हस्तियों—आर. के. दमानी, लक्ष्मी निवास मित्तल, डॉ. समीन के. शर्मा, हरिमोहन बांगड़ और अरविंद पनगड़िया—को 'प्रवासी राजस्थानी सम्मान' से नवाजा गया (घोषणा राइजिंग राजस्थान 2024 के दौरान हुई थी और प्रथम आयोजन 10 दिसंबर 2025 को हुआ था)।"
        ),
        QaItem(
            id = "raj_2026_12_10_2",
            title = "2. एक्सरसाइज रुद्र शक्ति 2026 का आयोजन स्थल",
            question = "भारतीय सेना द्वारा 'एक्सरसाइज रुद्र शक्ति 2026' का आयोजन किस स्थान पर किया गया?",
            answer = "पोकरण (जैसलमेर)",
            detail = "इसमें 32 देशों के रक्षा पत्रकारों ने भाग लिया और रोबोटिक डॉग का प्रदर्शन किया गया (पोकरण क्षेत्र में बगीरा-81, भार्गवास्त्र, के.एल. स्वदेशी स्ट्राइक ड्रोन, वायु शक्ति 2026, बैटल एक्स तथा इंदिरा शक्ति पनोरमा के संदर्भ भी जुड़े हैं)।"
        ),
        QaItem(
            id = "raj_2026_12_10_3",
            title = "3. राष्ट्रीय जल सम्मेलन 'जल 2026' का आयोजन स्थल",
            question = "दो दिवसीय राष्ट्रीय जल सम्मेलन 'जल 2026' (10–11 दिसंबर 2026) का आयोजन किस संस्थान में किया गया?",
            answer = "कृषि विश्वविद्यालय, जोधपुर",
            detail = "इससे पिछला जल सम्मेलन (2025) उदयपुर में आयोजित हुआ था, जबकि आईआईटी जोधपुर में 28–30 अक्टूबर 2026 को अंतरराष्ट्रीय जल सम्मेलन आयोजित हुआ था (जोधपुर कृषि विश्वविद्यालय में संविधान पार्क, नमो दीदी ड्रोन प्रशिक्षण केंद्र व 'मरुधरा' पत्रिका का संदर्भ भी शामिल है)।"
        ),
        QaItem(
            id = "raj_2026_12_10_4",
            title = "4. बेलफास्ट मार्केट मीट में जयपुर की शिल्प कला का प्रदर्शन",
            question = "आयरलैंड के बेलफास्ट में आयोजित 'मार्केट मीट' में किस कलाकार ने जयपुर की पारंपरिक शिल्प और हस्तकला का प्रदर्शन किया?",
            answer = "पृथ्वीराज कुमावत",
            detail = "भारतीय महावाणिज्य दूतावास द्वारा आयोजित इस कार्यक्रम में हस्तकला व शिल्प का प्रदर्शन किया गया; इसी संदर्भ में सीमा राठौड़ (रूस में घूमर नृत्य) और गायत्री रानी (हांगकांग में मीनाकारी कला) का भी उल्लेख किया गया।"
        ),
        QaItem(
            id = "raj_2026_12_10_5",
            title = "5. सुशासन के लिए स्कोच अवार्ड में राजस्थान का स्थान",
            question = "गवर्नेंस में बेहतर प्रदर्शन के लिए स्कोच अवार्ड के तहत राजस्थान को देश में कौन-सा स्थान प्राप्त हुआ?",
            answer = "दूसरा स्थान",
            detail = "शिक्षा विभाग की 'खुशीशाला' व 'एआई दक्षता आकलन' पहलों तथा जयपुर पुलिस के 'नजर ऐप' को भी स्कोच अवार्ड से सम्मानित किया गया है (साथ ही 29वें राष्ट्रीय ई-गवर्नेंस कार्यक्रम व व्हाट्सएप ई-मित्र सेवा का उल्लेख भी हुआ)।"
        ),
        QaItem(
            id = "raj_2026_12_10_6",
            title = "6. राजस्थान स्टेट टेस्टिंग एजेंसी (RSTA) का गठन",
            question = "एनटीए (NTA) की तर्ज पर पेपर लीक रोकने के लिए 'राजस्थान स्टेट टेस्टिंग एजेंसी' (RSTA) का गठन किसके सहयोग से किया जा रहा है?",
            answer = "आईआईटी मद्रास (IIT Madras)",
            detail = "इसकी घोषणा बजट 2026–27 में की गई थी और इसका उद्देश्य परीक्षाओं में पेपर लीक व अनियमितताओं को रोकना है।"
        ),
        QaItem(
            id = "raj_2026_12_10_7",
            title = "7. वर्ल्ड आर्चरी पैरा सीरीज (दुबई) में स्वर्ण पदक विजेता",
            question = "दुबई में आयोजित 'वर्ल्ड आर्चरी पैरा सीरीज' के कंपाउंड इवेंट में राजस्थान के किस खिलाड़ी ने स्वर्ण पदक जीता?",
            answer = "श्याम सुंदर स्वामी (बीकानेर)",
            detail = "उन्होंने कंपाउंड वर्ग में स्वर्ण पदक हासिल किया (वहीं शॉटगन निशानेबाज विवान कपूर के वर्ल्ड चैंपियनशिप सिल्वर व ओलंपिक क्वालीफिकेशन का संदर्भ भी जुड़ा)।"
        )
    )
}

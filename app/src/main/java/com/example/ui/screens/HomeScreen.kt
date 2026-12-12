package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.CurrentAffairCategory
import com.example.data.DailyRecord
import com.example.data.PinnedItem
import com.example.data.QaItem
import com.example.data.SeedData
import com.example.ui.AiFormatState
import com.example.ui.AiRevisionState
import com.example.ui.DataUiState
import com.example.ui.DiscoveredClassInfo
import com.example.ui.components.AiRevisionCard
import com.example.ui.components.CategorySwitcherBar
import com.example.ui.components.DateMetaAndShareCard
import com.example.ui.components.GlassChipButton
import com.example.ui.components.MonthlyDualDotCalendar
import com.example.ui.components.StudyQaCard
import com.example.ui.theme.AppIcons
import com.example.ui.theme.LocalAppPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    selectedCategory: CurrentAffairCategory,
    selectedDate: String,
    calYear: Int,
    calMonth: Int,
    recordsState: DataUiState<List<DailyRecord>>,
    pinnedItemsState: DataUiState<List<PinnedItem>>,
    isSyncing: Boolean,
    syncProgressLabel: String?,
    isUpdateAvailable: Boolean,
    availableUpdateVersion: String,
    discoveredClass: DiscoveredClassInfo?,
    directExtractState: AiFormatState,
    aiRevisionState: AiRevisionState,
    onSelectCategory: (CurrentAffairCategory) -> Unit,
    onSyncCheck: () -> Unit,
    onSyncGeminiChat: () -> Unit,
    onCancelSync: () -> Unit,
    onOpenUpdateModal: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPasteModal: (String) -> Unit,
    onExtractYouTubeDirect: (String, String?) -> Unit,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectDate: (String) -> Unit,
    onJumpToSyncedDate: (String) -> Unit,
    onOpenVideoUrl: (String) -> Unit,
    onCopyRawUrl: (String, String, CurrentAffairCategory) -> Unit,
    onCopyLink: (DailyRecord) -> Unit,
    onCopyAllNotes: (DailyRecord) -> Unit,
    onShareWhatsApp: (DailyRecord) -> Unit,
    onCopyGoogleDocs: (DailyRecord) -> Unit,
    onCopyMeriTaiyari: (DailyRecord) -> Unit,
    onTogglePin: (QaItem, DailyRecord) -> Unit,
    onGenerateAiRevision: (DailyRecord) -> Unit,
    onReExtractRecord: (DailyRecord) -> Unit,
    onCopyAiRevision: (String) -> Unit,
    onDismissAiRevision: () -> Unit
) {
    val palette = LocalAppPalette.current
    val allRecords = (recordsState as? DataUiState.Success)?.data.orEmpty()
    val pinnedIds = ((pinnedItemsState as? DataUiState.Success)?.data.orEmpty())
        .flatMap { listOf(it.itemId, it.id) }
        .toSet()

    // Map each date to which categories have saved class items (for Dual Dot Indicators)
    val recordsByDateAndCategory: Map<String, Set<CurrentAffairCategory>> = buildMap {
        for (rec in allRecords) {
            if (rec.items.isNotEmpty()) {
                val existing = get(rec.date).orEmpty()
                put(rec.date, existing + rec.categoryEnum())
            }
        }
    }

    val currentRecord = allRecords.firstOrNull {
        it.date == selectedDate && it.categoryEnum() == selectedCategory && it.items.isNotEmpty()
    }

    val latestSyncedForCategory = allRecords
        .filter { it.categoryEnum() == selectedCategory && it.items.isNotEmpty() && it.date != selectedDate }
        .maxByOrNull { it.date }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 108.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Top Header Bar
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "करंट अफेयर",
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.accentPrimary.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.34f))
                    ) {
                        Text(
                            text = "8:00 AM • 7:00 PM सिंक",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            // 1.5 Automatic In-App Update Banner (visible whenever a newer release is detected)
            if (isUpdateAvailable) {
                item(key = "home_update_banner") {
                    Surface(
                        onClick = onOpenUpdateModal,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("home_update_banner"),
                        shape = RoundedCornerShape(16.dp),
                        color = palette.accentPrimary.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.SystemUpdate,
                                contentDescription = "नया अपडेट उपलब्ध है",
                                tint = palette.accentPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "नया अपडेट v$availableUpdateVersion उपलब्ध है — टैप करके अपडेट करें",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 2. Top Category Switcher
            item(key = "category_switcher") {
                CategorySwitcherBar(
                    selectedCategory = selectedCategory,
                    onSelectCategory = onSelectCategory
                )
            }

            // 3. Sync, Connected Gemini Chat & Manual "+ लिंक पेस्ट करें" Toolbar above Calendar
            item(key = "sync_toolbar") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${selectedCategory.sourceHintHi} • Gemini शेयर चैट जुड़ा है",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        GlassChipButton(
                            label = if (isSyncing) "सिंक..." else "Gemini चैट सिंक",
                            icon = AppIcons.AutoAwesome,
                            highlighted = true,
                            accentOverride = palette.accentNational,
                            testTag = "sync_gemini_chat_button",
                            onClick = onSyncGeminiChat
                        )
                        GlassChipButton(
                            label = if (isSyncing) "जांच..." else "YouTube सिंक",
                            icon = AppIcons.Sync,
                            highlighted = false,
                            testTag = "sync_check_button",
                            onClick = onSyncCheck
                        )
                        GlassChipButton(
                            label = "लिंक पेस्ट करें",
                            icon = Icons.Rounded.Add,
                            highlighted = false,
                            testTag = "open_paste_modal_button",
                            onClick = { onOpenPasteModal("") }
                        )
                    }
                }
            }

            // 4. Monthly Calendar with Dual Dot Indicators
            item(key = "calendar") {
                MonthlyDualDotCalendar(
                    year = calYear,
                    month = calMonth,
                    selectedDate = selectedDate,
                    recordsByDateAndCategory = recordsByDateAndCategory,
                    onPrevMonth = onPrevMonth,
                    onNextMonth = onNextMonth,
                    onSelectDate = onSelectDate
                )
            }

            if (isSyncing && !syncProgressLabel.isNullOrBlank()) {
                item(key = "sync_progress") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = palette.accentPrimary.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.36f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = palette.accentPrimary
                            )
                            Text(
                                text = syncProgressLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                onClick = onCancelSync,
                                shape = RoundedCornerShape(999.dp),
                                color = palette.surfaceElevated,
                                border = BorderStroke(1.dp, palette.borderSubtle),
                                modifier = Modifier.testTag("cancel_sync_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "रोकें",
                                        tint = palette.textPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "रोकें",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5. Loading / Error / Empty / Notes Content
            when (recordsState) {
                is DataUiState.Loading -> {
                    item(key = "loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = palette.accentPrimary)
                        }
                    }
                }
                is DataUiState.Error -> {
                    item(key = "error") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = palette.surfaceCard,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = recordsState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }
                is DataUiState.Success -> {
                    if (currentRecord == null) {
                        // Show discovered class from channel if Gemini extraction failed/pending
                        if (discoveredClass != null) {
                            item(key = "discovered_class_card") {
                                val isExtracting = directExtractState is AiFormatState.Loading
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(20.dp),
                                    color = palette.surfaceCard,
                                    border = BorderStroke(1.dp, palette.accentNational.copy(alpha = 0.45f))
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "${discoveredClass.category.channelHandle} पर नियमित क्लास मिली (${discoveredClass.date})",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.accentNational,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = discoveredClass.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = palette.textPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (!discoveredClass.errorMessage.isNullOrBlank()) {
                                            Text(
                                                text = discoveredClass.errorMessage,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                onExtractYouTubeDirect(
                                                    discoveredClass.videoUrl,
                                                    discoveredClass.date
                                                )
                                            },
                                            enabled = !isExtracting,
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = palette.accentNational,
                                                contentColor = MaterialTheme.colorScheme.onTertiary
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("retry_discovered_extract_button")
                                        ) {
                                            if (isExtracting) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp,
                                                    color = MaterialTheme.colorScheme.onTertiary
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = "Gemini 4-लाइन नोट्स बना रहा है...",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = AppIcons.AutoAwesome,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = "इस क्लास से 4-लाइन नोट्स निकालें",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                        val showSettingsShortcut = discoveredClass.errorMessage
                                            ?.let { "API Key" in it || "App Check" in it || "सेटिंग्स" in it } == true
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            GlassChipButton(
                                                label = "लिंक कॉपी",
                                                icon = AppIcons.ContentCopy,
                                                highlighted = false,
                                                onClick = {
                                                    onCopyRawUrl(
                                                        discoveredClass.videoUrl,
                                                        discoveredClass.date,
                                                        discoveredClass.category
                                                    )
                                                }
                                            )
                                            GlassChipButton(
                                                label = "YouTube खोलें",
                                                icon = Icons.Rounded.PlayArrow,
                                                highlighted = false,
                                                onClick = { onOpenVideoUrl(discoveredClass.videoUrl) }
                                            )
                                        }
                                        if (showSettingsShortcut) {
                                            GlassChipButton(
                                                label = "सेटिंग्स में Gemini Key जोड़ें",
                                                icon = Icons.Rounded.Settings,
                                                highlighted = true,
                                                testTag = "open_settings_for_api_key_button",
                                                onClick = onOpenSettings
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        item(key = "empty_date") {
                            val hasSuggestedNationalClass =
                                selectedCategory == CurrentAffairCategory.NATIONAL_INTERNATIONAL &&
                                    selectedDate == SeedData.SEED_DATE &&
                                    discoveredClass == null
                            val isExtracting = directExtractState is AiFormatState.Loading

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                color = palette.surfaceCard,
                                border = BorderStroke(1.dp, palette.borderSubtle)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        imageVector = AppIcons.EventBusy,
                                        contentDescription = null,
                                        tint = palette.textMuted,
                                        modifier = Modifier.size(34.dp)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = "$selectedDate — कोई क्लास डेटा उपलब्ध नहीं",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = if (hasSuggestedNationalClass) {
                                            "${selectedCategory.channelHandle} से सुबह 8:00 AM ऑटो-सिंक (या सीधे दिए गए लिंक से प्रश्न निकालें)।"
                                        } else {
                                            "जिस दिन क्लास नहीं होती या केवल मैराथन/रविवार क्लास होती है, वह तारीख खाली रहती है। ${selectedCategory.channelHandle} से जांचने के लिए नीचे दबाएं।"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary,
                                        textAlign = TextAlign.Center
                                    )

                                    if (latestSyncedForCategory != null) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        GlassChipButton(
                                            label = "नवीनतम सिंक क्लास देखें: ${latestSyncedForCategory.date}",
                                            icon = AppIcons.CalendarMonth,
                                            highlighted = true,
                                            testTag = "jump_latest_synced_date_button",
                                            onClick = { onJumpToSyncedDate(latestSyncedForCategory.date) }
                                        )
                                    }

                                    if (directExtractState is AiFormatState.Error) {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Text(
                                            text = directExtractState.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                            textAlign = TextAlign.Center
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    if (hasSuggestedNationalClass) {
                                        Button(
                                            onClick = {
                                                onExtractYouTubeDirect(
                                                    SeedData.NATIONAL_10_DEC_VIDEO_URL,
                                                    selectedDate
                                                )
                                            },
                                            enabled = !isExtracting,
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = palette.accentNational,
                                                contentColor = MaterialTheme.colorScheme.onTertiary
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("extract_national_10dec_button")
                                        ) {
                                            if (isExtracting) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp,
                                                    color = MaterialTheme.colorScheme.onTertiary
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = "YouTube से प्रश्न निकल रहे हैं...",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = AppIcons.AutoAwesome,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = "इस क्लास से प्रश्न निकालें (Gemini)",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            GlassChipButton(
                                                label = if (isSyncing) "सिंक हो रहा..." else "चैनल सिंक चेक",
                                                icon = AppIcons.Sync,
                                                highlighted = false,
                                                onClick = onSyncCheck
                                            )
                                            GlassChipButton(
                                                label = "अन्य लिंक पेस्ट करें",
                                                icon = Icons.Rounded.Add,
                                                highlighted = false,
                                                onClick = { onOpenPasteModal(SeedData.NATIONAL_10_DEC_VIDEO_URL) }
                                            )
                                        }
                                    } else {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            GlassChipButton(
                                                label = if (isSyncing) "सिंक हो रहा..." else "ऑटो-सिंक चेक",
                                                icon = AppIcons.Sync,
                                                highlighted = true,
                                                onClick = onSyncCheck
                                            )
                                            GlassChipButton(
                                                label = "लिंक पेस्ट करें",
                                                icon = Icons.Rounded.Add,
                                                highlighted = false,
                                                onClick = { onOpenPasteModal("") }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        item(key = "meta_card_${currentRecord.id}") {
                            DateMetaAndShareCard(
                                record = currentRecord,
                                onOpenVideoUrl = onOpenVideoUrl,
                                onCopyLink = { onCopyLink(currentRecord) },
                                onCopyAllNotes = { onCopyAllNotes(currentRecord) },
                                onShareWhatsApp = { onShareWhatsApp(currentRecord) },
                                onCopyGoogleDocs = { onCopyGoogleDocs(currentRecord) },
                                onCopyMeriTaiyari = { onCopyMeriTaiyari(currentRecord) },
                                onGenerateAiRevision = { onGenerateAiRevision(currentRecord) },
                                isAiRevisionLoading = aiRevisionState is AiRevisionState.Loading ||
                                    aiRevisionState is AiRevisionState.Streaming,
                                onReExtractRecord = { onReExtractRecord(currentRecord) },
                                isReExtracting = directExtractState is AiFormatState.Loading
                            )
                        }

                        if (aiRevisionState !is AiRevisionState.Idle) {
                            item(key = "ai_revision_card") {
                                AiRevisionCard(
                                    state = aiRevisionState,
                                    onCopySummary = onCopyAiRevision,
                                    onDismiss = onDismissAiRevision
                                )
                            }
                        }

                        items(
                            items = currentRecord.items,
                            key = { "${currentRecord.id}_${it.id}" }
                        ) { qaItem ->
                            StudyQaCard(
                                item = qaItem,
                                isPinned = qaItem.id in pinnedIds,
                                onTogglePin = { onTogglePin(qaItem, currentRecord) }
                            )
                        }
                    }
                }
            }
        }
    }
}

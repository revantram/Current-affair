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
import com.example.ui.DataUiState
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
    interactiveImportHint: String?,
    isUpdateAvailable: Boolean,
    availableUpdateVersion: String,
    onSelectCategory: (CurrentAffairCategory) -> Unit,
    onSyncGeminiChat: () -> Unit,
    onOpenLiveGeminiBrowser: () -> Unit,
    onCancelSync: () -> Unit,
    onOpenUpdateModal: () -> Unit,
    onOpenPasteModal: () -> Unit,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectDate: (String) -> Unit,
    onJumpToSyncedDate: (String) -> Unit,
    onOpenSourceUrl: (String) -> Unit,
    onCopyLink: (DailyRecord) -> Unit,
    onCopyAllNotes: (DailyRecord) -> Unit,
    onCopyQaOnly: (DailyRecord) -> Unit,
    onCopySingleItem: (QaItem, DailyRecord) -> Unit,
    onShareWhatsApp: (DailyRecord) -> Unit,
    onCopyGoogleDocs: (DailyRecord) -> Unit,
    onCopyMeriTaiyari: (DailyRecord) -> Unit,
    onTogglePin: (QaItem, DailyRecord) -> Unit
) {
    val palette = LocalAppPalette.current
    val allRecords = (recordsState as? DataUiState.Success)?.data.orEmpty()
    val pinnedIds = ((pinnedItemsState as? DataUiState.Success)?.data.orEmpty())
        .flatMap { listOf(it.itemId, it.id) }
        .toSet()

    // Map each date to which categories have saved Q&As (for Dual Dot Indicators)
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
                            text = "रोज़ 7:00 PM • Gemini सिंक",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            // 1.5 Automatic In-App Update Banner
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

            // 2. Top Category Switcher (Rajasthan vs National & International)
            item(key = "category_switcher") {
                CategorySwitcherBar(
                    selectedCategory = selectedCategory,
                    onSelectCategory = onSelectCategory
                )
            }

            // 3. Single-Source Google Gemini Share Chat Toolbar
            item(key = "sync_toolbar") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = selectedCategory.sourceHintHi,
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
                            label = if (isSyncing) "सिंक हो रहा..." else "Gemini चैट सिंक",
                            icon = AppIcons.Sync,
                            highlighted = true,
                            accentOverride = palette.accentNational,
                            testTag = "sync_gemini_chat_button",
                            onClick = onSyncGeminiChat
                        )
                        GlassChipButton(
                            label = "चैट से लाइव लाएं",
                            icon = AppIcons.AutoAwesome,
                            highlighted = false,
                            testTag = "open_live_gemini_browser_button",
                            onClick = onOpenLiveGeminiBrowser
                        )
                        GlassChipButton(
                            label = "पेस्ट करें",
                            icon = Icons.Rounded.Add,
                            highlighted = false,
                            testTag = "open_paste_modal_button",
                            onClick = onOpenPasteModal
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

            // Helpful interactive import card if background sync hit a Google consent/login wall
            if (!isSyncing && !interactiveImportHint.isNullOrBlank()) {
                item(key = "interactive_import_card") {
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
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Google Gemini चैट से सीधे प्रश्न लाएं",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.accentNational,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = interactiveImportHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                            Button(
                                onClick = onOpenLiveGeminiBrowser,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accentNational,
                                    contentColor = MaterialTheme.colorScheme.onTertiary
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("hint_open_live_gemini_button")
                            ) {
                                Icon(
                                    imageVector = AppIcons.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "चैट खोलकर 1 टैप में इम्पोर्ट करें",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // 5. Loading / Error / Empty / Copy-Ready Q&A Content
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
                        item(key = "empty_date") {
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
                                        text = "$selectedDate — अभी कोई प्रश्न-उत्तर सेव नहीं हैं",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "रोज़ शाम 7:00 बजे जुड़े हुए Google Gemini शेयर चैट से राजस्थान और राष्ट्रीय करंट अफेयर के प्रश्न-उत्तर अपने आप यहाँ आ जाते हैं।",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary,
                                        textAlign = TextAlign.Center
                                    )

                                    if (latestSyncedForCategory != null) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        GlassChipButton(
                                            label = "नवीनतम सेव तारीख देखें: ${latestSyncedForCategory.date}",
                                            icon = AppIcons.CalendarMonth,
                                            highlighted = true,
                                            testTag = "jump_latest_synced_date_button",
                                            onClick = { onJumpToSyncedDate(latestSyncedForCategory.date) }
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        GlassChipButton(
                                            label = if (isSyncing) "सिंक हो रहा..." else "अभी सिंक करें",
                                            icon = AppIcons.Sync,
                                            highlighted = true,
                                            accentOverride = palette.accentNational,
                                            onClick = onSyncGeminiChat
                                        )
                                        GlassChipButton(
                                            label = "चैट खोलकर लाएं",
                                            icon = AppIcons.AutoAwesome,
                                            highlighted = false,
                                            onClick = onOpenLiveGeminiBrowser
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        item(key = "meta_card_${currentRecord.id}") {
                            DateMetaAndShareCard(
                                record = currentRecord,
                                onOpenSourceUrl = onOpenSourceUrl,
                                onCopyLink = { onCopyLink(currentRecord) },
                                onCopyAllNotes = { onCopyAllNotes(currentRecord) },
                                onCopyQaOnly = { onCopyQaOnly(currentRecord) },
                                onShareWhatsApp = { onShareWhatsApp(currentRecord) },
                                onCopyGoogleDocs = { onCopyGoogleDocs(currentRecord) },
                                onCopyMeriTaiyari = { onCopyMeriTaiyari(currentRecord) },
                                onSyncGeminiChat = onSyncGeminiChat,
                                isSyncing = isSyncing
                            )
                        }

                        items(
                            items = currentRecord.items,
                            key = { "${currentRecord.id}_${it.id}" }
                        ) { qaItem ->
                            StudyQaCard(
                                item = qaItem,
                                isPinned = qaItem.id in pinnedIds,
                                onCopyItem = { onCopySingleItem(qaItem, currentRecord) },
                                onTogglePin = { onTogglePin(qaItem, currentRecord) }
                            )
                        }
                    }
                }
            }
        }
    }
}

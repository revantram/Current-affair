package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.CurrentAffairCategory
import com.example.data.DailyRecord
import com.example.data.PinnedItem
import com.example.data.QaItem
import com.example.ui.AiRevisionState
import com.example.ui.DataUiState
import com.example.ui.components.AiRevisionCard
import com.example.ui.components.CategorySwitcherBar
import com.example.ui.components.DateMetaAndShareCard
import com.example.ui.components.GlassChipButton
import com.example.ui.components.MonthlyDualDotCalendar
import com.example.ui.components.StudyQaCard
import com.example.ui.theme.LocalAppPalette

@Composable
fun HomeScreen(
    userDisplayName: String,
    selectedCategory: CurrentAffairCategory,
    selectedDate: String,
    calYear: Int,
    calMonth: Int,
    recordsState: DataUiState<List<DailyRecord>>,
    pinnedItemsState: DataUiState<List<PinnedItem>>,
    isSyncing: Boolean,
    aiRevisionState: AiRevisionState,
    onOpenSettings: () -> Unit,
    onSelectCategory: (CurrentAffairCategory) -> Unit,
    onSyncCheck: () -> Unit,
    onOpenPasteModal: () -> Unit,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectDate: (String) -> Unit,
    onOpenVideoUrl: (String) -> Unit,
    onCopyLink: (DailyRecord) -> Unit,
    onCopyAllNotes: (DailyRecord) -> Unit,
    onShareWhatsApp: (DailyRecord) -> Unit,
    onCopyGoogleDocs: (DailyRecord) -> Unit,
    onCopyMeriTaiyari: (DailyRecord) -> Unit,
    onTogglePin: (QaItem, DailyRecord) -> Unit,
    onGenerateAiRevision: (DailyRecord) -> Unit,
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                                text = "7:00 PM ऑटो-सिंक",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accentPrimary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.surfaceCard,
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onOpenSettings)
                            .testTag("header_user_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = "प्रोफ़ाइल",
                                tint = palette.accentPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = userDisplayName.ifBlank { "Google लॉगिन" },
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 110.dp)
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

            // 3. Sync & Manual "+ लिंक पेस्ट करें" Toolbar above Calendar
            item(key = "sync_toolbar") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = selectedCategory.sourceHintHi,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassChipButton(
                            label = if (isSyncing) "जांच..." else "सिंक चेक",
                            icon = Icons.Rounded.Sync,
                            highlighted = false,
                            testTag = "sync_check_button",
                            onClick = onSyncCheck
                        )
                        GlassChipButton(
                            label = "+ लिंक पेस्ट करें",
                            icon = Icons.Rounded.Add,
                            highlighted = true,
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
                                        .padding(horizontal = 20.dp, vertical = 28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.EventBusy,
                                        contentDescription = null,
                                        tint = palette.textMuted,
                                        modifier = Modifier.size(36.dp)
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
                                        text = "जिस दिन क्लास नहीं होती, वह तारीख खाली रहती है। आप ऊपर '+ लिंक पेस्ट करें' से भी जोड़ सकते हैं।",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary,
                                        textAlign = TextAlign.Center
                                    )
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
                                    aiRevisionState is AiRevisionState.Streaming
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

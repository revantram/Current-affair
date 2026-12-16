package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.CurrentAffairCategory
import com.example.data.CurrentAffairsAiEngine
import com.example.data.DailyRecord
import com.example.data.PinnedItem
import com.example.data.QaItem
import com.example.data.SyncAndVersionEngine
import com.example.ui.DataUiState
import com.example.ui.UpdateDownloadState
import com.example.ui.components.CategorySwitcherBar
import com.example.ui.components.DateMetaAndShareCard
import com.example.ui.components.GlassChipButton
import com.example.ui.components.HorizontalScrollableDateStrip
import com.example.ui.components.StudyQaCard
import com.example.ui.theme.AppIcons
import com.example.ui.theme.LocalAppPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    selectedCategory: CurrentAffairCategory,
    selectedDate: String,
    recordsState: DataUiState<List<DailyRecord>>,
    pinnedItemsState: DataUiState<List<PinnedItem>>,
    isSyncing: Boolean,
    syncProgressLabel: String?,
    syncErrorMessage: String?,
    interactiveImportHint: String?,
    staleSnapshotLatestDate: String?,
    isUpdateAvailable: Boolean,
    availableUpdateVersion: String,
    updateDownloadState: UpdateDownloadState,
    onSelectCategory: (CurrentAffairCategory) -> Unit,
    onSyncGeminiChat: () -> Unit,
    onDismissSyncError: () -> Unit,
    onOpenGeminiAppWithPrompt: () -> Unit,
    onOpenLiveGeminiBrowser: () -> Unit,
    onOpenPasteModal: () -> Unit,
    onCancelSync: () -> Unit,
    onOpenUpdateModal: () -> Unit,
    onStartDirectUpdateDownload: () -> Unit,
    onOpenDownloadedUpdate: () -> Unit,
    onOpenAppShareDialog: () -> Unit,
    onCopyErrorFingerprints: (String) -> Unit,
    onSelectDate: (String) -> Unit,
    onJumpToSyncedDate: (String) -> Unit,
    onCopyAllNotes: (DailyRecord) -> Unit,
    onCopyAllAndOpenGemini: (DailyRecord) -> Unit = {},
    onCopySingleItem: (QaItem, DailyRecord) -> Unit,
    onShareWhatsApp: (DailyRecord) -> Unit,
    onTogglePin: (QaItem, DailyRecord) -> Unit,
    onDeleteRecord: (DailyRecord) -> Unit = {}
) {
    val palette = LocalAppPalette.current
    val liveProgress by CurrentAffairsAiEngine.liveProgress.collectAsState()
    var hideProgressDialog by remember { mutableStateOf(false) }
    var recordToDelete by remember { mutableStateOf<DailyRecord?>(null) }

    if (recordToDelete != null) {
        val target = recordToDelete!!
        AlertDialog(
            onDismissRequest = { recordToDelete = null },
            title = {
                Text(
                    text = "नोट्स हटाएं?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "क्या आप ${target.date} (${target.categoryEnum().labelHi}) के सभी ${target.items.size} प्रश्न-उत्तर हटाना चाहते हैं? इसके बाद आप दोबारा सिंक या पेस्ट कर सकते हैं।",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteRecord(target)
                        recordToDelete = null
                    }
                ) {
                    Text("हाँ, हटाएं", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { recordToDelete = null }) {
                    Text("रद्द करें")
                }
            }
        )
    }

    if (liveProgress == null && hideProgressDialog) {
        hideProgressDialog = false
    }

    if (liveProgress != null && !hideProgressDialog) {
        val progress = liveProgress!!
        AlertDialog(
            onDismissRequest = { hideProgressDialog = true },
            title = {
                Text(
                    text = progress.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (progress.totalSteps > 0) {
                        LinearProgressIndicator(
                            progress = {
                                (progress.currentStep.toFloat() / progress.totalSteps.toFloat())
                                    .coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        text = progress.message,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { hideProgressDialog = true }) {
                    Text("बैकग्राउंड में चलने दें")
                }
            }
        )
    }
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            onClick = onOpenAppShareDialog,
                            shape = RoundedCornerShape(999.dp),
                            color = palette.surfaceElevated,
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("home_share_app_button")
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = AppIcons.Share,
                                    contentDescription = "iOS / Android ऐप लिंक शेयर करें",
                                    tint = palette.accentPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Surface(
                            onClick = onSyncGeminiChat,
                            enabled = !isSyncing,
                            shape = RoundedCornerShape(999.dp),
                            color = palette.accentPrimary.copy(alpha = if (isSyncing) 0.24f else 0.16f),
                            border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.42f)),
                            modifier = Modifier.testTag("top_auto_sync_pill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (isSyncing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                        color = palette.accentPrimary
                                    )
                                } else {
                                    Icon(
                                        imageVector = AppIcons.AutoAwesome,
                                        contentDescription = "ऑटो Gemini AI सिंक चलाएं",
                                        tint = palette.accentPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Text(
                                    text = when {
                                        isSyncing -> "ऑटो सिंक हो रहा..."
                                        selectedCategory == CurrentAffairCategory.NATIONAL_INTERNATIONAL -> "ऑटो Gemini • 8:00 AM"
                                        else -> "ऑटो Gemini • 7:00 PM"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.accentPrimary,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            // 1.5 Automatic In-App Update Card with Live Download Bar & 1-Click Action
            if (isUpdateAvailable) {
                item(key = "home_update_banner") {
                    Surface(
                        onClick = {
                            when (updateDownloadState) {
                                is UpdateDownloadState.ReadyToInstall -> onOpenDownloadedUpdate()
                                is UpdateDownloadState.Downloading -> onOpenUpdateModal()
                                else -> onOpenUpdateModal()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("home_update_banner"),
                        shape = RoundedCornerShape(18.dp),
                        color = palette.surfaceCard,
                        shadowElevation = if (palette.isDark) 0.dp else 1.5.dp,
                        border = BorderStroke(1.25.dp, palette.accentPrimary.copy(alpha = 0.55f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.SystemUpdate,
                                        contentDescription = "नया अपडेट उपलब्ध है",
                                        tint = palette.accentPrimary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "नया अपडेट v$availableUpdateVersion उपलब्ध है",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = palette.textPrimary,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = when (updateDownloadState) {
                                                is UpdateDownloadState.Downloading -> updateDownloadState.sizeLabel
                                                is UpdateDownloadState.ReadyToInstall -> "डाउनलोड पूरा ✓ — टैप करके इंस्टॉल करें"
                                                is UpdateDownloadState.Failed -> updateDownloadState.reasonHi
                                                UpdateDownloadState.Idle -> "सीधे यहीं से 1 क्लिक में डाउनलोड व अपडेट करें"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (updateDownloadState is UpdateDownloadState.ReadyToInstall) {
                                                palette.answerGreen
                                            } else {
                                                palette.textSecondary
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                when (updateDownloadState) {
                                    is UpdateDownloadState.Downloading -> {
                                        Text(
                                            text = "${updateDownloadState.percent}%",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = palette.accentPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    is UpdateDownloadState.ReadyToInstall -> {
                                        GlassChipButton(
                                            label = "इंस्टॉल करें",
                                            icon = AppIcons.SystemUpdate,
                                            highlighted = true,
                                            accentOverride = palette.answerGreen,
                                            onClick = onOpenDownloadedUpdate
                                        )
                                    }
                                    else -> {
                                        GlassChipButton(
                                            label = "डाउनलोड",
                                            icon = AppIcons.Download,
                                            highlighted = true,
                                            onClick = onStartDirectUpdateDownload
                                        )
                                    }
                                }
                            }

                            if (updateDownloadState is UpdateDownloadState.Downloading) {
                                if (updateDownloadState.progress > 0f) {
                                    LinearProgressIndicator(
                                        progress = { updateDownloadState.progress },
                                        color = palette.accentPrimary,
                                        trackColor = palette.borderSubtle,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        color = palette.accentPrimary,
                                        trackColor = palette.borderSubtle,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                    )
                                }
                            }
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

            // 3. Compact 5-Date Horizontal Scrollable Strip (Centered Active Date)
            item(key = "calendar") {
                HorizontalScrollableDateStrip(
                    selectedDate = selectedDate,
                    recordsByDateAndCategory = recordsByDateAndCategory,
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

            // Transparent AI / Network Sync Error Card with 1-tap retry
            if (!isSyncing && !syncErrorMessage.isNullOrBlank()) {
                item(key = "sync_error_card") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sync_error_card"),
                        shape = RoundedCornerShape(18.dp),
                        color = palette.surfaceCard,
                        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "ऑटो सिंक सूचना",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Bold
                                )
                                Surface(
                                    onClick = onDismissSyncError,
                                    shape = RoundedCornerShape(999.dp),
                                    color = palette.surfaceElevated,
                                    border = BorderStroke(1.dp, palette.borderSubtle),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("dismiss_sync_error_button")
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "बंद करें",
                                            tint = palette.textPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            SelectionContainer {
                                Text(
                                    text = syncErrorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textPrimary
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                GlassChipButton(
                                    label = "पुनः प्रयास करें",
                                    icon = AppIcons.Sync,
                                    highlighted = true,
                                    accentOverride = palette.accentPrimary,
                                    testTag = "retry_auto_sync_button",
                                    onClick = onSyncGeminiChat
                                )
                                if ("SHA-1:" in syncErrorMessage) {
                                    GlassChipButton(
                                        label = "SHA-1 / 256 कॉपी",
                                        icon = AppIcons.ContentCopy,
                                        highlighted = false,
                                        accentOverride = palette.accentRajasthan,
                                        testTag = "copy_sha_fingerprint_button",
                                        onClick = { onCopyErrorFingerprints(syncErrorMessage) }
                                    )
                                }
                                GlassChipButton(
                                    label = "Gemini ऐप में खोलें",
                                    icon = AppIcons.AutoAwesome,
                                    highlighted = false,
                                    accentOverride = palette.accentNational,
                                    testTag = "open_external_gemini_prompt_button",
                                    onClick = onOpenGeminiAppWithPrompt
                                )
                                GlassChipButton(
                                    label = "YouTube लिंक / नोट्स",
                                    icon = AppIcons.ContentCopy,
                                    highlighted = false,
                                    onClick = onOpenPasteModal
                                )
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
                                    val isSundayRajasthanHoliday =
                                        selectedCategory == CurrentAffairCategory.RAJASTHAN &&
                                            SyncAndVersionEngine.isSundayDate(selectedDate)
                                    val todayIst = SyncAndVersionEngine.todayDateIst()
                                    val isWaitingForClassEnd = !isSundayRajasthanHoliday &&
                                        selectedDate == todayIst &&
                                        !SyncAndVersionEngine.isCategoryEligibleToSyncNow(selectedCategory, selectedDate)
                                    val isStaleSnapshotForSelected = !staleSnapshotLatestDate.isNullOrBlank() &&
                                        selectedDate > staleSnapshotLatestDate

                                    Text(
                                        text = when {
                                            isSundayRajasthanHoliday ->
                                                "रविवार ($selectedDate) — राजस्थान करंट अफेयर क्लास नहीं होती"
                                            isWaitingForClassEnd ->
                                                "$selectedDate — ${selectedCategory.labelHi} (${selectedCategory.syncTimeLabelHi})"
                                            else ->
                                                "$selectedDate — अभी कोई प्रश्न-उत्तर सेव नहीं हैं"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = when {
                                            isSundayRajasthanHoliday ->
                                                "रविवार के दिन राजस्थान करंट अफेयर की क्लास का अवकाश रहता है। आप 'राष्ट्रीय एवं अंतर्राष्ट्रीय' टैब में रविवार की रिवीजन / महारिवीजन क्लास देख सकते हैं।"
                                            isWaitingForClassEnd ->
                                                "${selectedCategory.labelHi} की क्लास ${selectedCategory.classTimeLabelHi} चलती है। ${selectedCategory.syncTimeLabelHi} यह ऐप अपने-आप आज की क्लास से प्रश्न-उत्तर तैयार कर देगा।"
                                            isStaleSnapshotForSelected ->
                                                "जुड़ा हुआ पुराना Gemini शेयर लिंक केवल $staleSnapshotLatestDate तक का था। अब नीचे 'अभी ऑटो-सिंक करें' दबाएं या आज की क्लास से प्रश्न तैयार करें।"
                                            else ->
                                                "राष्ट्रीय एवं अंतर्राष्ट्रीय रोज़ सुबह 8:00 AM के बाद और राजस्थान करंट अफेयर रोज़ शाम 7:00 PM के बाद Utkarsh क्लास से अपने-आप Gemini AI द्वारा तैयार होते हैं।"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary,
                                        textAlign = TextAlign.Center
                                    )

                                    if (latestSyncedForCategory != null) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        GlassChipButton(
                                            label = "नवीनतम सेव तारीख देखें: ${latestSyncedForCategory.date}",
                                            icon = AppIcons.CalendarMonth,
                                            highlighted = false,
                                            testTag = "jump_latest_synced_date_button",
                                            onClick = { onJumpToSyncedDate(latestSyncedForCategory.date) }
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        if (isSundayRajasthanHoliday) {
                                            GlassChipButton(
                                                label = "राष्ट्रीय एवं अंतर्राष्ट्रीय देखें",
                                                icon = AppIcons.AutoAwesome,
                                                highlighted = true,
                                                accentOverride = palette.accentNational,
                                                testTag = "sunday_switch_national_button",
                                                onClick = {
                                                    onSelectCategory(CurrentAffairCategory.NATIONAL_INTERNATIONAL)
                                                }
                                            )
                                        } else if (isWaitingForClassEnd && selectedCategory == CurrentAffairCategory.RAJASTHAN) {
                                            GlassChipButton(
                                                label = "राष्ट्रीय करंट अफेयर देखें",
                                                icon = AppIcons.AutoAwesome,
                                                highlighted = true,
                                                accentOverride = palette.accentNational,
                                                testTag = "wait_switch_national_button",
                                                onClick = {
                                                    onSelectCategory(CurrentAffairCategory.NATIONAL_INTERNATIONAL)
                                                }
                                            )
                                        } else {
                                            GlassChipButton(
                                                label = if (isSyncing) "ऑटो-सिंक हो रहा..." else "अभी ऑटो-सिंक करें",
                                                icon = AppIcons.AutoAwesome,
                                                highlighted = true,
                                                accentOverride = palette.accentPrimary,
                                                testTag = "manual_sync_gemini_button",
                                                onClick = onSyncGeminiChat
                                            )
                                        }
                                        GlassChipButton(
                                            label = "YouTube लिंक / नोट्स",
                                            icon = AppIcons.ContentCopy,
                                            highlighted = false,
                                            accentOverride = palette.accentNational,
                                            testTag = "open_paste_gemini_button",
                                            onClick = onOpenPasteModal
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        item(key = "meta_card_${currentRecord.id}") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                DateMetaAndShareCard(
                                    record = currentRecord,
                                    onCopyAllNotes = { onCopyAllNotes(currentRecord) },
                                    onCopyAllAndOpenGemini = { onCopyAllAndOpenGemini(currentRecord) },
                                    onShareWhatsApp = { onShareWhatsApp(currentRecord) },
                                    onResyncDate = onSyncGeminiChat,
                                    isSyncing = isSyncing
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    GlassChipButton(
                                        label = "इस तारीख के नोट्स हटाएं",
                                        onClick = { recordToDelete = currentRecord }
                                    )
                                }
                            }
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InAppYouTubeWebViewDialog(
    initialUrl: String,
    onDismiss: () -> Unit
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var pageTitle by remember { mutableStateOf("YouTube") }
    val context = androidx.compose.ui.platform.LocalContext.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = pageTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            val js = """
                                (function() {
                                    var sel = window.getSelection ? window.getSelection().toString().trim() : '';
                                    if (sel.length > 0) return sel;
                                    var askEls = document.querySelectorAll('ytd-engagement-panel-section-list-renderer, [role="dialog"], .yt-core-attributed-string');
                                    var out = [];
                                    askEls.forEach(function(el) {
                                        var t = (el.innerText || '').trim();
                                        if (t.length > 40) out.push(t);
                                    });
                                    if (out.length > 0) return out[out.length - 1];
                                    return (document.body && document.body.innerText) ? document.body.innerText.trim() : '';
                                })();
                            """.trimIndent()
                            webViewRef?.evaluateJavascript(js) { raw ->
                                val cleaned = raw
                                    ?.removeSurrounding("\"")
                                    ?.replace("\\n", "\n")
                                    ?.replace("\\\"", "\"")
                                    ?.replace("\\\\", "\\")
                                    ?.trim()
                                    .orEmpty()
                                if (cleaned.isNotBlank() && cleaned != "null") {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("YouTube Ask Data", cleaned))
                                    Toast.makeText(context, "YouTube डेटा कॉपी हो गया!", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "कॉपी करने के लिए कोई टेक्स्ट नहीं मिला", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) {
                            Text("कॉपी")
                        }
                        TextButton(onClick = {
                            if (webViewRef?.canGoBack() == true) {
                                webViewRef?.goBack()
                            }
                        }) {
                            Text("पीछे")
                        }
                        TextButton(onClick = { webViewRef?.reload() }) {
                            Text("रीलोड")
                        }
                        TextButton(onClick = onDismiss) {
                            Text("बंद करें")
                        }
                    }
                }
                if (isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    factory = { context ->
                        WebView(context).apply {
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                mediaPlaybackRequiresUserGesture = false
                                loadsImagesAutomatically = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    if (!title.isNullOrBlank()) {
                                        pageTitle = title
                                    }
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    isLoading = true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isLoading = false
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    return false
                                }
                            }
                            webViewRef = this
                            loadUrl(initialUrl)
                        }
                    }
                )
            }
        }
    }
}

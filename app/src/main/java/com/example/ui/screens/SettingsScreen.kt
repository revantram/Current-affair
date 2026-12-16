package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AppBackgroundTheme
import com.example.data.AppFontSize
import com.example.data.CopyHistoryEntry
import com.example.data.CurrentAffairCategory
import com.example.data.DailyGeminiSyncJobService
import com.example.data.PinnedItem
import com.example.data.VersionConfig
import com.example.ui.DataUiState
import com.example.ui.components.GlassChipButton
import com.example.ui.theme.AppIcons
import com.example.ui.theme.AuroraTop
import com.example.ui.theme.LocalAppPalette
import com.example.ui.theme.OceanTop
import com.example.ui.theme.OledBlack
import com.example.ui.theme.SlateBgTop

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    backgroundTheme: AppBackgroundTheme,
    fontSize: AppFontSize,
    pinnedItemsState: DataUiState<List<PinnedItem>>,
    copyHistoryState: DataUiState<List<CopyHistoryEntry>> = DataUiState.Loading,
    versionConfig: VersionConfig,
    isUpdateAvailable: Boolean,
    isCheckingUpdate: Boolean,
    lastBgSyncStatus: String,
    cloudSyncToken: String = "",
    cloudLastSyncStatus: String = "",
    isCloudSyncing: Boolean = false,
    isTriggeringServerSync: Boolean = false,
    onSelectBackground: (AppBackgroundTheme) -> Unit,
    onSelectFontSize: (AppFontSize) -> Unit,
    onCopyPinnedItem: (PinnedItem) -> Unit,
    onUnpinItem: (String) -> Unit,
    onCopyHistoryEntry: (CopyHistoryEntry) -> Unit = {},
    onDeleteCopyHistoryEntry: (String) -> Unit = {},
    onClearCopyHistory: () -> Unit = {},
    onCheckUpdate: () -> Unit,
    onOpenUpdateModal: () -> Unit,
    onOpenAppShareDialog: () -> Unit,
    onQuickCopyIosShareLink: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onSaveCloudSyncToken: (String) -> Unit = {},
    onTriggerCloudSyncNow: () -> Unit = {},
    onTriggerServerSync: () -> Unit = {}
) {
    val palette = LocalAppPalette.current
    val pinnedItems = (pinnedItemsState as? DataUiState.Success)?.data.orEmpty()
    val copyHistoryEntries = (copyHistoryState as? DataUiState.Success)?.data.orEmpty()

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 108.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "settings_heading") {
                Text(
                    text = "सेटिंग्स",
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            // 1. In-App Link Generator & iOS Share (moved from Home header into Settings)
            item(key = "app_share_link") {
                SettingsSectionCard(
                    title = "ऐप लिंक जनरेटर व iOS शेयर",
                    icon = AppIcons.Share,
                    iconTint = palette.accentNational
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.testTag("settings_app_share_card")
                    ) {
                        Text(
                            text = "किसी भी iPhone (iOS) या Android यूज़र को भेजने के लिए सीधे ऐप का वेब लिंक (GitHub Pages) जनरेट व शेयर करें।",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GlassChipButton(
                                label = "लिंक जनरेट / शेयर करें",
                                icon = AppIcons.Share,
                                highlighted = true,
                                accentOverride = palette.accentPrimary,
                                testTag = "settings_open_share_dialog_button",
                                onClick = onOpenAppShareDialog
                            )
                            GlassChipButton(
                                label = "iOS लिंक कॉपी",
                                icon = AppIcons.ContentCopy,
                                highlighted = false,
                                accentOverride = palette.accentNational,
                                testTag = "settings_quick_copy_ios_link",
                                onClick = onQuickCopyIosShareLink
                            )
                        }
                    }
                }
            }

            // 2. 4 Background Themes
            item(key = "background_theme") {
                SettingsSectionCard(
                    title = "बैकग्राउंड और ग्लास थीम",
                    icon = AppIcons.Palette,
                    iconTint = palette.accentNational
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val themes = AppBackgroundTheme.entries
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ThemeSwatchButton(
                                theme = themes[0],
                                swatchColor = OledBlack,
                                selected = backgroundTheme == themes[0],
                                onClick = { onSelectBackground(themes[0]) },
                                modifier = Modifier.weight(1f)
                            )
                            ThemeSwatchButton(
                                theme = themes[1],
                                swatchColor = OceanTop,
                                selected = backgroundTheme == themes[1],
                                onClick = { onSelectBackground(themes[1]) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ThemeSwatchButton(
                                theme = themes[2],
                                swatchColor = AuroraTop,
                                selected = backgroundTheme == themes[2],
                                onClick = { onSelectBackground(themes[2]) },
                                modifier = Modifier.weight(1f)
                            )
                            ThemeSwatchButton(
                                theme = themes[3],
                                swatchColor = SlateBgTop,
                                selected = backgroundTheme == themes[3],
                                onClick = { onSelectBackground(themes[3]) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 3. 3 Font Sizes
            item(key = "font_size") {
                SettingsSectionCard(
                    title = "फ़ॉन्ट साइज़ (पढ़ने के लिए)",
                    icon = AppIcons.FormatSize,
                    iconTint = palette.accentRajasthan
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppFontSize.entries.forEach { option ->
                            val selected = fontSize == option
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (selected) palette.accentPrimary.copy(alpha = 0.20f)
                                        else palette.surfaceElevated
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) palette.accentPrimary else palette.borderSubtle,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onSelectFontSize(option) }
                                    .testTag("font_size_${option.wireValue}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = option.labelHi,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) palette.accentPrimary else palette.textPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // 4. Pinned Collection (महत्वपूर्ण संग्रह — exempt from 5-day auto-delete)
            item(key = "pinned_collection") {
                SettingsSectionCard(
                    title = "महत्वपूर्ण संग्रह (Pinned — 5-दिन डिलीट से सुरक्षित)",
                    icon = AppIcons.Bookmark,
                    iconTint = palette.accentRajasthan
                ) {
                    if (pinnedItems.isEmpty()) {
                        Text(
                            text = "कोई पिन किया हुआ प्रश्न नहीं है। मुख्य मेनू में किसी भी प्रश्न पर 'पिन' दबाएं।",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            pinnedItems.forEach { pin ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.surfaceElevated,
                                    border = BorderStroke(1.dp, palette.borderSubtle)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = "${pin.title} (${pin.date})",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = palette.textPrimary,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "उत्तर: ${pin.answer}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.answerGreen,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            if (pin.detail.isNotBlank()) {
                                                Text(
                                                    text = pin.detail,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = palette.textSecondary,
                                                    maxLines = 3,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            IconButton(
                                                onClick = { onCopyPinnedItem(pin) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(
                                                    imageVector = AppIcons.ContentCopy,
                                                    contentDescription = "कॉपी करें",
                                                    tint = palette.accentPrimary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = { onUnpinItem(pin.id) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Delete,
                                                    contentDescription = "पिन हटाएं",
                                                    tint = palette.textMuted,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4.5 Copy History (5-day auto retention)
            item(key = "copy_history") {
                SettingsSectionCard(
                    title = "कॉपी हिस्ट्री (5-दिन तक सुरक्षित)",
                    icon = AppIcons.Schedule,
                    iconTint = palette.accentPrimary
                ) {
                    if (copyHistoryEntries.isEmpty()) {
                        Text(
                            text = "अभी कोई कॉपी हिस्ट्री नहीं है।",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.testTag("settings_copy_history_list")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "हाल ही में कॉपी किए गए (${copyHistoryEntries.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted
                                )
                                TextButton(
                                    onClick = onClearCopyHistory,
                                    modifier = Modifier.testTag("clear_copy_history_button")
                                ) {
                                    Text(
                                        text = "सभी साफ़ करें",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.accentRajasthan,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            copyHistoryEntries.take(12).forEach { entry ->
                                val catLabel = if (entry.category == CurrentAffairCategory.RAJASTHAN.wireValue) {
                                    "राजस्थान"
                                } else {
                                    "राष्ट्रीय"
                                }
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.surfaceElevated,
                                    border = BorderStroke(1.dp, palette.borderSubtle)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 6.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = "${entry.date} • $catLabel",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.accentPrimary,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = entry.preview,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.textPrimary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(
                                                onClick = { onCopyHistoryEntry(entry) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(
                                                    imageVector = AppIcons.ContentCopy,
                                                    contentDescription = "दोबारा कॉपी करें",
                                                    tint = palette.accentPrimary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = { onDeleteCopyHistoryEntry(entry.id) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "हिस्ट्री हटाएं",
                                                    tint = palette.textMuted,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4.6 Cross-Device Bidirectional Cloud Sync (Android <-> iOS/Web)
            item(key = "cross_device_sync") {
                var tokenDraft by rememberSaveable { mutableStateOf(cloudSyncToken) }
                var showToken by remember { mutableStateOf(false) }
                LaunchedEffect(cloudSyncToken) {
                    if (cloudSyncToken != tokenDraft) {
                        tokenDraft = cloudSyncToken
                    }
                }
                SettingsSectionCard(
                    title = "क्लाउड सिंक (Android ↔ iPhone / वेबसाइट)",
                    icon = AppIcons.Sync,
                    iconTint = palette.accentNational
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.testTag("settings_cross_device_sync_card")
                    ) {
                        Text(
                            text = "Android और iPhone वेबसाइट में अपने-आप एक जैसे प्रश्न, पिन और डिलीट सिंक रखने के लिए GitHub Sync Token डालें (वैकल्पिक — बिना टोकन भी रोज़ का डेटा दोनों जगह अपने-आप आता है)।",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        if (cloudLastSyncStatus.isNotBlank()) {
                            Text(
                                text = cloudLastSyncStatus,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accentPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (cloudSyncToken.isNotBlank()) {
                            Text(
                                text = "✓ GitHub Sync Token सेव है",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.answerGreen,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        OutlinedTextField(
                            value = tokenDraft,
                            onValueChange = { tokenDraft = it },
                            placeholder = { Text("GitHub Fine-grained PAT (Contents: Read & Write)") },
                            singleLine = true,
                            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { showToken = !showToken }) {
                                    Text(
                                        text = if (showToken) "छुपाएं" else "दिखाएं",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.accentPrimary
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = palette.textPrimary,
                                unfocusedTextColor = palette.textPrimary,
                                focusedContainerColor = palette.surfaceElevated,
                                unfocusedContainerColor = palette.surfaceElevated,
                                focusedBorderColor = palette.accentPrimary,
                                unfocusedBorderColor = palette.borderSubtle,
                                focusedPlaceholderColor = palette.textMuted,
                                unfocusedPlaceholderColor = palette.textMuted
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_sync_token_input")
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GlassChipButton(
                                label = "टोकन सेव करें",
                                icon = AppIcons.Check,
                                highlighted = true,
                                accentOverride = palette.accentPrimary,
                                testTag = "save_cloud_sync_token_button",
                                onClick = { onSaveCloudSyncToken(tokenDraft) }
                            )
                            GlassChipButton(
                                label = if (isCloudSyncing) "सिंक हो रहा..." else "अभी दोनों डिवाइस सिंक करें",
                                icon = AppIcons.Sync,
                                highlighted = false,
                                accentOverride = palette.accentNational,
                                testTag = "trigger_cloud_sync_now_button",
                                onClick = onTriggerCloudSyncNow
                            )
                            GlassChipButton(
                                label = if (isTriggeringServerSync) "सर्वर सिंक चालू..." else "सर्वर YouTube सिंक चलाएं",
                                icon = AppIcons.AutoAwesome,
                                highlighted = false,
                                accentOverride = palette.accentRajasthan,
                                testTag = "trigger_server_sync_button",
                                onClick = onTriggerServerSync
                            )
                        }
                    }
                }
            }

            // 4.7 Background Auto-Sync Schedule & OEM Battery Optimization Card
            item(key = "background_auto_sync") {
                val nextWindowLabel = DailyGeminiSyncJobService.formatNextSyncWindowLabelIst()
                SettingsSectionCard(
                    title = "बैकग्राउंड ऑटो-सिंक (8:05 AM व 7:05 PM IST)",
                    icon = AppIcons.Schedule,
                    iconTint = palette.accentPrimary
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.testTag("settings_background_sync_card")
                    ) {
                        Text(
                            text = "अगला तय समय: $nextWindowLabel",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (lastBgSyncStatus.isNotBlank()) {
                                "पिछला बैकग्राउंड प्रयास: $lastBgSyncStatus"
                            } else {
                                "पिछला बैकग्राउंड प्रयास: तय समय होते ही ऐप बंद रहने पर भी प्रश्न अपने-आप तैयार होंगे।"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        Text(
                            text = "नोट: OnePlus, Xiaomi या Realme फ़ोन में बैकग्राउंड सिंक बिना रुके चलाने के लिए बैटरी सेटिंग में 'Allow background activity / Unrestricted' चालू रखें।",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted
                        )
                        GlassChipButton(
                            label = "बैटरी सेटिंग खोलें",
                            icon = AppIcons.Sync,
                            highlighted = true,
                            accentOverride = palette.accentNational,
                            testTag = "open_battery_settings_button",
                            onClick = onOpenBatterySettings
                        )
                    }
                }
            }

            // 5. Automatic In-App Update (Checks automatically on every app open)
            item(key = "app_update") {
                SettingsSectionCard(
                    title = "ऐप ऑटो-अपडेट (बिना पुराना ऐप हटाए)",
                    icon = AppIcons.SystemUpdate,
                    iconTint = palette.accentPrimary
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "वर्तमान वर्ज़न: v${versionConfig.currentVersion}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = if (isUpdateAvailable) {
                                    "नया अपडेट v${versionConfig.latestVersion} उपलब्ध है — 1 क्लिक में डाउनलोड करें।"
                                } else {
                                    "नया अपडेट आते ही ऐप खोलते ही स्क्रीन पर अपने आप डाउनलोड विकल्प दिख जाएगा।"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isUpdateAvailable) palette.answerGreen else palette.textMuted
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        GlassChipButton(
                            label = when {
                                isUpdateAvailable -> "अपडेट डाउनलोड"
                                isCheckingUpdate -> "जांच..."
                                else -> "अपडेट जांचें"
                            },
                            icon = if (isUpdateAvailable) AppIcons.Download else null,
                            highlighted = true,
                            accentOverride = if (isUpdateAvailable) palette.answerGreen else palette.accentPrimary,
                            testTag = "check_update_button",
                            onClick = if (isUpdateAvailable) onOpenUpdateModal else onCheckUpdate
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    iconTint: Color,
    content: @Composable () -> Unit
) {
    val palette = LocalAppPalette.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = palette.surfaceCard,
        shadowElevation = if (palette.isDark) 0.dp else 1.5.dp,
        border = BorderStroke(1.dp, palette.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
            content()
        }
    }
}

@Composable
private fun ThemeSwatchButton(
    theme: AppBackgroundTheme,
    swatchColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    Row(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (selected) palette.accentPrimary.copy(alpha = 0.20f) else palette.surfaceElevated
            )
            .border(
                1.dp,
                if (selected) palette.accentPrimary else palette.borderSubtle,
                RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp)
            .testTag("theme_option_${theme.wireValue}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(swatchColor)
                .border(1.dp, palette.textMuted.copy(alpha = 0.5f), CircleShape)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = theme.displayLabel,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) palette.accentPrimary else palette.textPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

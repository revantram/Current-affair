package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AppBackgroundTheme
import com.example.data.AppFontSize
import com.example.data.CopyHistoryEntry
import com.example.data.PinnedItem
import com.example.data.SyncAndVersionEngine
import com.example.data.SyncCheckSummary
import com.example.data.VersionConfig
import com.example.ui.DataUiState
import com.example.ui.components.GlassChipButton
import com.example.ui.theme.AppIcons
import com.example.ui.theme.AuroraTop
import com.example.ui.theme.LocalAppPalette
import com.example.ui.theme.OceanTop
import com.example.ui.theme.OledBlack
import com.example.ui.theme.SlateBgTop

@Composable
fun SettingsScreen(
    backgroundTheme: AppBackgroundTheme,
    fontSize: AppFontSize,
    pinnedItemsState: DataUiState<List<PinnedItem>>,
    copyHistoryState: DataUiState<List<CopyHistoryEntry>>,
    lastSyncSummary: SyncCheckSummary?,
    versionConfig: VersionConfig,
    isCheckingUpdate: Boolean,
    customGeminiApiKey: String,
    githubRepo: String,
    geminiShareUrl: String,
    onSelectBackground: (AppBackgroundTheme) -> Unit,
    onSelectFontSize: (AppFontSize) -> Unit,
    onCopyPinnedItem: (PinnedItem) -> Unit,
    onUnpinItem: (String) -> Unit,
    onRecopyHistory: (CopyHistoryEntry) -> Unit,
    onSyncCheck: () -> Unit,
    onSyncGeminiChat: () -> Unit,
    onSaveGeminiShareUrl: (String) -> Unit,
    onOpenGeminiShareUrl: (String) -> Unit,
    onSaveCustomGeminiApiKey: (String) -> Unit,
    onSaveGithubRepo: (String) -> Unit,
    onCheckUpdate: () -> Unit
) {
    val palette = LocalAppPalette.current
    val pinnedItems = (pinnedItemsState as? DataUiState.Success)?.data.orEmpty()
    val copyHistory = (copyHistoryState as? DataUiState.Success)?.data.orEmpty()

    var geminiKeyDraft by rememberSaveable(customGeminiApiKey) { mutableStateOf(customGeminiApiKey) }
    var githubRepoDraft by rememberSaveable(githubRepo) { mutableStateOf(githubRepo) }
    var geminiShareUrlDraft by rememberSaveable(geminiShareUrl) { mutableStateOf(geminiShareUrl) }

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

            // 1. 4 Background Themes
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

            // 2. 3 Font Sizes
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

            // 3. Pinned Collection (महत्वपूर्ण संग्रह — exempt from 5-day auto-delete)
            item(key = "pinned_collection") {
                SettingsSectionCard(
                    title = "महत्वपूर्ण संग्रह (Pinned — 5-दिन डिलीट से सुरक्षित)",
                    icon = AppIcons.Bookmark,
                    iconTint = palette.accentRajasthan
                ) {
                    if (pinnedItems.isEmpty()) {
                        Text(
                            text = "कोई पिन किया हुआ प्रश्न नहीं है। मुख्य मेनू में किसी भी प्रश्न पर '☆ पिन करें' दबाएं।",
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
                                                modifier = Modifier.size(36.dp)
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
                                                modifier = Modifier.size(36.dp)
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

            // 4. 5-Day Copy-Paste History
            item(key = "copy_history") {
                SettingsSectionCard(
                    title = "कॉपी-पेस्ट हिस्ट्री (केवल 5 दिन सुरक्षित)",
                    icon = AppIcons.History,
                    iconTint = palette.accentNational
                ) {
                    if (copyHistory.isEmpty()) {
                        Text(
                            text = "पिछले 5 दिनों की कोई कॉपी-पेस्ट हिस्ट्री नहीं है।",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            copyHistory.take(15).forEach { entry ->
                                val countdown = SyncAndVersionEngine.getRemainingDaysLabel(
                                    entry.createdAtMillis
                                )
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.surfaceElevated,
                                    border = BorderStroke(1.dp, palette.borderSubtle)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp)
                                        ) {
                                            Text(
                                                text = "${entry.date} • $countdown",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.accentRajasthan,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = entry.preview,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.textSecondary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        GlassChipButton(
                                            label = "कॉपी",
                                            highlighted = false,
                                            onClick = { onRecopyHistory(entry) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5. Dual-Schedule Auto-Sync Filter Status (8:00 AM + 7:00 PM IST)
            item(key = "sync_rules") {
                SettingsSectionCard(
                    title = "ऑटो-सिंक समय व फ़िल्टर नियम",
                    icon = AppIcons.Sync,
                    iconTint = palette.accentPrimary
                ) {
                    Text(
                        text = "• राष्ट्रीय/अंतर्राष्ट्रीय (@utkarshclasses13): सुबह 6:30 AM क्लास → सुबह 8:00 AM IST ऑटो-सिंक\n• राजस्थान (@utkarshrajasthanexams): शाम क्लास → शाम 7:00 PM IST ऑटो-सिंक\n• लाइव स्ट्रीम, अपकमिंग, रविवार व मैराथन क्लास हमेशा स्किप होंगी\n• सख्त तारीख नियम: जिस दिन नियमित क्लास न हो, वह तारीख खाली रहेगी",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    if (lastSyncSummary != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "अंतिम जांच (${lastSyncSummary.checkedAtIstLabel}): ${lastSyncSummary.statusMessageHi}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentPrimary
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    GlassChipButton(
                        label = "अभी सिंक चेक करें",
                        icon = AppIcons.Sync,
                        highlighted = false,
                        testTag = "settings_sync_now_button",
                        onClick = onSyncCheck
                    )
                }
            }

            // 5.5 Connected Gemini Share Chat Source (7:00 PM Daily Rajasthan + National Sync)
            item(key = "gemini_share_chat_source") {
                val shareFieldColors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    focusedContainerColor = palette.surfaceElevated,
                    unfocusedContainerColor = palette.surfaceElevated,
                    focusedBorderColor = palette.accentNational,
                    unfocusedBorderColor = palette.borderSubtle,
                    focusedPlaceholderColor = palette.textMuted,
                    unfocusedPlaceholderColor = palette.textMuted
                )
                SettingsSectionCard(
                    title = "जुड़ा हुआ Gemini शेयर चैट (शाम 7:00 बजे सिंक)",
                    icon = AppIcons.Link,
                    iconTint = palette.accentNational
                ) {
                    Text(
                        text = "यह ऐप सीधे आपके Gemini शेयर चैट लिंक से राजस्थान और राष्ट्रीय करंट अफेयर्स के प्रश्न-उत्तर निकालकर सही तारीख़ व श्रेणी में सेव करता है। आप Gemini ऐप से सीधे Share → करंट अफेयर करके भी आज के उत्तर तुरंत इम्पोर्ट कर सकते हैं।",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = geminiShareUrlDraft,
                        onValueChange = { geminiShareUrlDraft = it },
                        placeholder = { Text("https://share.gemini.google/...") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = shareFieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_gemini_share_url_input")
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GlassChipButton(
                            label = "सेव व सिंक करें",
                            icon = AppIcons.AutoAwesome,
                            highlighted = true,
                            accentOverride = palette.accentNational,
                            testTag = "settings_save_gemini_share_button",
                            onClick = { onSaveGeminiShareUrl(geminiShareUrlDraft) }
                        )
                        GlassChipButton(
                            label = "अभी लाएं",
                            icon = AppIcons.Sync,
                            highlighted = false,
                            testTag = "settings_sync_gemini_share_button",
                            onClick = onSyncGeminiChat
                        )
                        if (geminiShareUrl.isNotBlank()) {
                            GlassChipButton(
                                label = "चैट खोलें",
                                highlighted = false,
                                onClick = { onOpenGeminiShareUrl(geminiShareUrl) }
                            )
                        }
                    }
                }
            }

            // 6. Optional Gemini API Key Fallback (User-Requested Backup for Direct YouTube Extraction)
            item(key = "gemini_api_settings") {
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    focusedContainerColor = palette.surfaceElevated,
                    unfocusedContainerColor = palette.surfaceElevated,
                    focusedBorderColor = palette.accentNational,
                    unfocusedBorderColor = palette.borderSubtle,
                    focusedPlaceholderColor = palette.textMuted,
                    unfocusedPlaceholderColor = palette.textMuted
                )
                SettingsSectionCard(
                    title = "Google Gemini इंजन (YouTube → प्रश्न)",
                    icon = AppIcons.AutoAwesome,
                    iconTint = palette.accentNational
                ) {
                    Text(
                        text = "डिफ़ॉल्ट रूप से ऐप बिना Key के Firebase AI Logic से चलता है। यदि आप अपना Google AI Studio Gemini API Key जोड़ना चाहें (वैकल्पिक बैकअप), तो नीचे पेस्ट करके सेव करें:",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = geminiKeyDraft,
                        onValueChange = { geminiKeyDraft = it },
                        placeholder = { Text("वैकल्पिक Gemini API Key पेस्ट करें...") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_gemini_key_input")
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GlassChipButton(
                            label = "Key सेव करें",
                            highlighted = true,
                            testTag = "settings_save_gemini_key_button",
                            onClick = { onSaveCustomGeminiApiKey(geminiKeyDraft) }
                        )
                        if (customGeminiApiKey.isNotBlank()) {
                            GlassChipButton(
                                label = "Key हटाएं",
                                highlighted = false,
                                onClick = {
                                    geminiKeyDraft = ""
                                    onSaveCustomGeminiApiKey("")
                                }
                            )
                        }
                    }
                }
            }

            // 7. Automatic In-App GitHub Release Update Checker
            item(key = "app_update") {
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    focusedContainerColor = palette.surfaceElevated,
                    unfocusedContainerColor = palette.surfaceElevated,
                    focusedBorderColor = palette.accentPrimary,
                    unfocusedBorderColor = palette.borderSubtle,
                    focusedPlaceholderColor = palette.textMuted,
                    unfocusedPlaceholderColor = palette.textMuted
                )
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
                                text = "वर्तमान वर्ज़न: v${versionConfig.currentVersion} (${versionConfig.releaseTag})",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (githubRepo.isNotBlank()) {
                                    "जुड़ी रिपॉजिटरी: $githubRepo • नया अपडेट आते ही अपने आप पॉपअप दिखेगा।"
                                } else {
                                    "नया अपडेट अपने आप पाने के लिए नीचे GitHub रिपॉजिटरी (username/repo) सेव करें या GitHub Release APK इंस्टॉल करें।"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        GlassChipButton(
                            label = if (isCheckingUpdate) "जांच..." else "अपडेट जांचें",
                            highlighted = true,
                            testTag = "check_update_button",
                            onClick = onCheckUpdate
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = githubRepoDraft,
                        onValueChange = { githubRepoDraft = it },
                        placeholder = { Text("GitHub रिपॉजिटरी (जैसे username/repo)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_github_repo_input")
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    GlassChipButton(
                        label = "रिपॉजिटरी सेव व चेक करें",
                        highlighted = false,
                        testTag = "settings_save_github_repo_button",
                        onClick = { onSaveGithubRepo(githubRepoDraft) }
                    )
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

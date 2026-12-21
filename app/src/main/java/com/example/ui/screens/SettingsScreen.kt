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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import com.example.data.AppFontSize
import com.example.data.DailyGeminiSyncJobService
import com.example.data.VersionConfig
import com.example.ui.components.BinaryThemeTogglePill
import com.example.ui.components.GlassChipButton
import com.example.ui.theme.AppIcons
import com.example.ui.theme.LocalAppPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    isWhiteTheme: Boolean,
    fontSize: AppFontSize,
    versionConfig: VersionConfig,
    isUpdateAvailable: Boolean,
    isCheckingUpdate: Boolean,
    lastBgSyncStatus: String,
    cloudSyncToken: String = "",
    cloudLastSyncStatus: String = "",
    isCloudSyncing: Boolean = false,
    isTriggeringServerSync: Boolean = false,
    onToggleTheme: () -> Unit,
    onSelectFontSize: (AppFontSize) -> Unit,
    onCheckUpdate: () -> Unit,
    onOpenUpdateModal: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onSaveCloudSyncToken: (String) -> Unit = {},
    onTriggerCloudSyncNow: () -> Unit = {},
    onTriggerServerSync: () -> Unit = {}
) {
    val palette = LocalAppPalette.current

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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "सेटिंग्स",
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    BinaryThemeTogglePill(
                        isWhiteTheme = isWhiteTheme,
                        onToggle = onToggleTheme,
                        testTag = "settings_theme_toggle_button"
                    )
                }
            }

            // 1. 3 Font Sizes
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

            // 2. Cross-Device Bidirectional Cloud Sync (Android <-> iOS/Web)
            if (false) {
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
                            text = "Android और iPhone वेबसाइट में अपने-आप एक जैसे प्रश्न और डिलीट सिंक रखने के लिए GitHub Sync Token डालें (वैकल्पिक — बिना टोकन भी रोज़ का डेटा दोनों जगह अपने-आप आता है)।",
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

            // 3. Background Auto-Sync Schedule & OEM Battery Optimization Card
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

            // 4. Automatic In-App Update (Checks automatically on every app open)
            }
            item(key = "app_update") {
                SettingsSectionCard(
                    title = "डेवलपर ऑप्शन एवं अपडेट",
                    icon = AppIcons.SystemUpdate,
                    iconTint = palette.accentPrimary
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("मुख्य डेवलपर व संचालक:", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                            Text("रेवंतराम भाटी", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("डेवलपर ईमेल (Gmail):", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                            Text("revantrambhati@gmail.com", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = palette.accentPrimary)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("डेवलपर मोबाइल नंबर:", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                            Text("+91 8696663615", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = palette.answerGreen)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("एपीके संस्करण (APK Version):", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                            Text("v${versionConfig.currentVersion}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("क्लाउड डेटाबेस:", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                            Text("● Firebase Firestore कनेक्टेड", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = palette.answerGreen)
                        }
                        if (isUpdateAvailable) {
                            Text(
                                text = "नया अपडेट v${versionConfig.latestVersion} उपलब्ध है — 1 क्लिक में डाउनलोड करें।",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.answerGreen
                            )
                        }
                        GlassChipButton(
                            label = when {
                                isUpdateAvailable -> "नया अपडेट v${versionConfig.latestVersion} डाउनलोड करें"
                                isCheckingUpdate -> "अपडेट की जांच हो रही है..."
                                else -> "अपडेट की जांच करें (Check for Updates)"
                            },
                            icon = if (isUpdateAvailable) AppIcons.Download else AppIcons.SystemUpdate,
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

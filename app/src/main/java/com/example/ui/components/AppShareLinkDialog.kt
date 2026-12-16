package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.GeneratedAppShareLink
import com.example.ui.SharePlatformTarget
import com.example.ui.theme.AppIcons
import com.example.ui.theme.LocalAppPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppShareLinkDialog(
    selectedTarget: SharePlatformTarget,
    includeTodayQa: Boolean,
    isGenerating: Boolean,
    generatedLink: GeneratedAppShareLink?,
    customIosShareUrl: String,
    onSelectTarget: (SharePlatformTarget) -> Unit,
    onToggleIncludeTodayQa: () -> Unit,
    onRegenerateLink: () -> Unit,
    onSaveCustomIosUrl: (String) -> Unit,
    onCopyLinkOnly: (String) -> Unit,
    onShareFullInvite: (String) -> Unit,
    onOpenPagesSetup: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val palette = LocalAppPalette.current
    var showCustomUrlEditor by rememberSaveable { mutableStateOf(false) }
    var customUrlDraft by rememberSaveable(customIosShareUrl) { mutableStateOf(customIosShareUrl) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(24.dp),
            color = palette.surfaceCard.copy(alpha = 1f),
            border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.accentPrimary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Share,
                                contentDescription = "ऐप लिंक शेयर करें",
                                tint = palette.accentPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "ऐप लिंक जनरेटर",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "iPhone (iOS) व Android के लिए तुरंत लिंक बनाएं",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("close_app_share_dialog_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "बंद करें",
                            tint = palette.textMuted
                        )
                    }
                }

                // Target Platform Selector (iOS vs Android)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.surfaceElevated)
                        .border(1.dp, palette.borderSubtle, RoundedCornerShape(14.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SharePlatformTarget.entries.forEach { target ->
                        val active = target == selectedTarget
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(
                                    if (active) palette.accentPrimary.copy(alpha = 0.22f)
                                    else palette.surfaceElevated
                                )
                                .border(
                                    1.dp,
                                    if (active) palette.accentPrimary else palette.borderSubtle.copy(alpha = 0f),
                                    RoundedCornerShape(11.dp)
                                )
                                .clickable { onSelectTarget(target) }
                                .testTag("share_target_${target.wireValue}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (target == SharePlatformTarget.IOS) AppIcons.Link else AppIcons.Smartphone,
                                    contentDescription = null,
                                    tint = if (active) palette.accentPrimary else palette.textMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = target.labelHi,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (active) palette.accentPrimary else palette.textPrimary,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                // Platform explanation note
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (selectedTarget == SharePlatformTarget.IOS) {
                        palette.accentNational.copy(alpha = 0.12f)
                    } else {
                        palette.accentPrimary.copy(alpha = 0.12f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (selectedTarget == SharePlatformTarget.IOS) {
                            palette.accentNational.copy(alpha = 0.35f)
                        } else {
                            palette.accentPrimary.copy(alpha = 0.35f)
                        }
                    )
                ) {
                    Text(
                        text = if (selectedTarget == SharePlatformTarget.IOS) {
                            "iPhone / iPad में .apk फ़ाइल नहीं चलती — इसलिए यह करंट अफेयर वेब ऐप लिंक (iOS PWA) तैयार किया गया है जिसे Safari में खोलकर 'Add to Home Screen' से ऐप की तरह चलाया जा सकता है।"
                        } else {
                            "Android यूज़र के लिए सीधा लेटेस्ट APK डाउनलोड लिंक तैयार किया गया है।"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textPrimary,
                        modifier = Modifier.padding(12.dp)
                    )
                }

                // Generated Link Preview Card
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = when {
                                    isGenerating -> "लिंक जनरेट हो रहा है..."
                                    generatedLink != null -> "✓ लिंक तैयार है (${generatedLink.versionLabel})"
                                    else -> "लिंक बनाने के लिए नीचे दबाएं"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (generatedLink != null && !isGenerating) {
                                    palette.answerGreen
                                } else {
                                    palette.accentPrimary
                                },
                                fontWeight = FontWeight.Bold
                            )
                            if (generatedLink != null && !isGenerating) {
                                Text(
                                    text = generatedLink.generatedAtLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted
                                )
                            }
                        }

                        if (isGenerating) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(vertical = 8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.accentPrimary
                                )
                                Text(
                                    text = "लेटेस्ट वर्ज़न व शेयर लिंक जांचा जा रहा है...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                        } else if (generatedLink != null) {
                            SelectionContainer {
                                Text(
                                    text = generatedLink.primaryUrl,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.accentPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("generated_share_url_text")
                                )
                            }
                            if (generatedLink.fallbackUrl.isNotBlank() &&
                                generatedLink.fallbackUrl != generatedLink.primaryUrl
                            ) {
                                Text(
                                    text = "ऐप पेज: ${generatedLink.fallbackUrl}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (selectedTarget == SharePlatformTarget.IOS && generatedLink.includesTodayDigest) {
                                Text(
                                    text = "✓ आज के प्रश्न सीधे वेब लिंक में जुड़ चुके हैं — लिंक खोलते ही iOS में दिखेंगे",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.answerGreen,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (selectedTarget == SharePlatformTarget.IOS && !generatedLink.isPrimaryUrlLive) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.accentRajasthan.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, palette.accentRajasthan.copy(alpha = 0.40f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "⚠️ यह लिंक अभी 404 दिखा रहा है क्योंकि GitHub Pages चालू/पुश नहीं हुआ है।",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.accentRajasthan,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "1) AI Studio से नया कोड GitHub पर Push करें\n2) नीचे बटन दबाकर Settings → Pages → Source में 'GitHub Actions' या 'Deploy from branch (main / docs)' चुनें।",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textPrimary
                                        )
                                        if (generatedLink.pagesSetupUrl.isNotBlank()) {
                                            GlassChipButton(
                                                label = "GitHub Pages सेटिंग खोलें",
                                                icon = AppIcons.Link,
                                                highlighted = true,
                                                accentOverride = palette.accentRajasthan,
                                                testTag = "open_github_pages_setup_button",
                                                onClick = { onOpenPagesSetup(generatedLink.pagesSetupUrl) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Helpful Options Row
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassChipButton(
                        label = if (includeTodayQa) "आज के प्रश्न लिंक में शामिल ✓" else "आज के प्रश्न लिंक में जोड़ें",
                        icon = AppIcons.Description,
                        highlighted = includeTodayQa,
                        accentOverride = palette.answerGreen,
                        testTag = "share_include_today_toggle",
                        onClick = onToggleIncludeTodayQa
                    )
                    if (selectedTarget == SharePlatformTarget.IOS) {
                        GlassChipButton(
                            label = if (customIosShareUrl.isNotBlank()) "कस्टम iOS लिंक ✓" else "कस्टम iOS लिंक",
                            icon = AppIcons.Link,
                            highlighted = showCustomUrlEditor || customIosShareUrl.isNotBlank(),
                            accentOverride = palette.accentRajasthan,
                            testTag = "toggle_custom_ios_url",
                            onClick = { showCustomUrlEditor = !showCustomUrlEditor }
                        )
                    }
                }

                // Optional Custom iOS / Web App URL editor (e.g., App Store / TestFlight / Web URL)
                AnimatedVisibility(visible = showCustomUrlEditor && selectedTarget == SharePlatformTarget.IOS) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = customUrlDraft,
                            onValueChange = { customUrlDraft = it },
                            label = { Text("कस्टम वेब / App Store / GitHub Pages लिंक (वैकल्पिक)") },
                            placeholder = { Text("https://revantram.github.io/Current-affair/") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = palette.textPrimary,
                                unfocusedTextColor = palette.textPrimary,
                                focusedContainerColor = palette.surfaceElevated,
                                unfocusedContainerColor = palette.surfaceElevated,
                                focusedBorderColor = palette.accentPrimary,
                                unfocusedBorderColor = palette.borderSubtle
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("custom_ios_url_input")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            if (customIosShareUrl.isNotBlank()) {
                                TextButton(
                                    onClick = {
                                        customUrlDraft = ""
                                        onSaveCustomIosUrl("")
                                        showCustomUrlEditor = false
                                    }
                                ) {
                                    Text("डिफ़ॉल्ट रखें")
                                }
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            GlassChipButton(
                                label = "सेव व लिंक बनाएं",
                                highlighted = true,
                                accentOverride = palette.accentPrimary,
                                testTag = "save_custom_ios_url_button",
                                onClick = {
                                    onSaveCustomIosUrl(customUrlDraft)
                                    showCustomUrlEditor = false
                                }
                            )
                        }
                    }
                }

                // Primary Actions: Regenerate, Copy Link, Share to WhatsApp / Apps
                val activeUrl = generatedLink?.primaryUrl.orEmpty()
                val activeShareMsg = generatedLink?.shareMessage.orEmpty()

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onRegenerateLink,
                        enabled = !isGenerating,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("regenerate_share_link_button")
                    ) {
                        Icon(
                            imageVector = AppIcons.Sync,
                            contentDescription = "नया लिंक बनाएं",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "नया लिंक बनाएं",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    OutlinedButton(
                        onClick = { if (activeUrl.isNotBlank()) onCopyLinkOnly(activeUrl) },
                        enabled = !isGenerating && activeUrl.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("copy_generated_share_link_button")
                    ) {
                        Icon(
                            imageVector = AppIcons.ContentCopy,
                            contentDescription = "लिंक कॉपी करें",
                            tint = palette.accentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "लिंक कॉपी करें",
                            color = palette.accentPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Button(
                    onClick = { if (activeShareMsg.isNotBlank()) onShareFullInvite(activeShareMsg) },
                    enabled = !isGenerating && activeShareMsg.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentPrimary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("share_generated_link_button")
                ) {
                    Icon(
                        imageVector = AppIcons.Share,
                        contentDescription = "iOS यूज़र को शेयर करें",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (selectedTarget == SharePlatformTarget.IOS) {
                            "iOS यूज़र को WhatsApp / शेयर करें"
                        } else {
                            "Android यूज़र को WhatsApp / शेयर करें"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

package com.example.ui.components

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.CurrentAffairCategory
import com.example.data.GeminiShareSyncEngine
import com.example.data.SyncAndVersionEngine
import com.example.data.VersionConfig
import com.example.ui.UpdateDownloadState
import com.example.ui.theme.AppIcons
import com.example.ui.theme.LocalAppPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ManualPasteDialog(
    selectedDate: String,
    selectedCategory: CurrentAffairCategory,
    defaultGeminiShareUrl: String,
    onDismiss: () -> Unit,
    onSave: (sourceUrl: String, notesText: String) -> Unit
) {
    val palette = LocalAppPalette.current
    val clipboardManager = LocalClipboardManager.current
    var sourceUrl by rememberSaveable { mutableStateOf("") }
    var notesText by rememberSaveable { mutableStateOf("") }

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
            border = BorderStroke(1.dp, palette.borderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "YouTube लिंक या नोट्स पेस्ट करें",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "YouTube क्लास लिंक डालें — Gemini AI अपने-आप सभी प्रश्न-उत्तर निकालकर ($selectedDate) में सेव कर देगा",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selectedCategory == CurrentAffairCategory.RAJASTHAN) {
                                palette.accentRajasthan
                            } else {
                                palette.accentNational
                            }
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "बंद करें",
                            tint = palette.textMuted
                        )
                    }
                }

                // 1-Tap Clipboard Paste helper so users never have to long-press fields
                GlassChipButton(
                    label = "क्लिपबोर्ड से तुरंत पेस्ट करें",
                    icon = AppIcons.ContentCopy,
                    highlighted = true,
                    accentOverride = palette.accentNational,
                    testTag = "paste_from_clipboard_button",
                    onClick = {
                        val clipText = clipboardManager.getText()?.text?.trim().orEmpty()
                        if (clipText.isNotBlank()) {
                            val detectedYt = SyncAndVersionEngine.extractYouTubeWatchUrl(clipText)
                            val detectedGemini = GeminiShareSyncEngine.extractGeminiShareUrl(clipText)
                            val hasQa = GeminiShareSyncEngine.hasMeaningfulCurrentAffairsText(clipText)
                            when {
                                detectedYt != null && !hasQa -> sourceUrl = detectedYt
                                detectedGemini != null && !hasQa -> sourceUrl = detectedGemini
                                else -> notesText = clipText
                            }
                        }
                    }
                )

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

                OutlinedTextField(
                    value = sourceUrl,
                    onValueChange = { sourceUrl = it },
                    placeholder = { Text("YouTube क्लास लिंक (https://youtu.be/...) या Gemini शेयर लिंक") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("paste_video_url_input")
                )

                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    placeholder = {
                        Text("या Google Gemini से कॉपी किए गए आज के राजस्थान व राष्ट्रीय करंट अफेयर प्रश्न-उत्तर यहाँ पेस्ट करें (YouTube लिंक डाला है तो इसे खाली छोड़ें)...")
                    },
                    minLines = 6,
                    maxLines = 12,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("paste_notes_input")
                )

                val isDirectYouTubeMode = SyncAndVersionEngine.isYouTubeUrl(sourceUrl) && notesText.isBlank()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("paste_cancel_button")
                    ) {
                        Text("रद्द करें", color = palette.textMuted)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { onSave(sourceUrl, notesText) },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accentPrimary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.testTag("paste_save_button")
                    ) {
                        Text(
                            text = if (isDirectYouTubeMode) {
                                "Gemini AI से प्रश्न बनाएं"
                            } else {
                                "सेव व कॉपी-तैयार बनाएं"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/**
 * In-app interactive Google Gemini Share Chat importer.
 * Loads the connected Gemini share link directly with persistent cookies and lets the user
 * extract all Rajasthan & National Current Affairs Q&As into copyable cards in 1 tap.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GeminiLiveImportDialog(
    shareUrl: String,
    onImportExtractedText: (rawText: String, sourceUrl: String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalAppPalette.current
    val scope = rememberCoroutineScope()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isLoadingPage by remember { mutableStateOf(true) }
    var detectedQaReady by remember { mutableStateOf(false) }
    var detectedCharCount by remember { mutableStateOf(0) }
    var isImporting by remember { mutableStateOf(false) }

    // Poll rendered DOM text every 1.8s so the user sees instantly when Q&As are ready
    LaunchedEffect(webViewRef) {
        while (true) {
            delay(1800L)
            val wv = webViewRef ?: continue
            val raw = GeminiShareSyncEngine.evalGeminiDomText(wv)
            val cleaned = GeminiShareSyncEngine.stripGeminiChromeLines(raw)
            detectedCharCount = cleaned.length
            detectedQaReady = GeminiShareSyncEngine.hasMeaningfulCurrentAffairsText(cleaned)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
                webViewRef = null
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .padding(horizontal = 10.dp, vertical = 14.dp),
            shape = RoundedCornerShape(24.dp),
            color = palette.surfaceCard.copy(alpha = 1f),
            border = BorderStroke(1.dp, palette.borderSubtle)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Google Gemini चैट लाइव इम्पोर्ट",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                detectedQaReady -> "प्रश्न-उत्तर मिल गए — नीचे इम्पोर्ट बटन दबाएं"
                                isLoadingPage -> "Gemini चैट लोड हो रहा है..."
                                else -> "यदि लॉगिन/अनुमति दिखे तो पूरी करें, फिर इम्पोर्ट दबाएं"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (detectedQaReady) palette.answerGreen else palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = {
                            isLoadingPage = true
                            webViewRef?.reload()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "रीलोड करें",
                            tint = palette.textPrimary
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "बंद करें",
                            tint = palette.textMuted
                        )
                    }
                }

                // Live WebView rendering the connected Gemini Share chat
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                runCatching {
                                    CookieManager.getInstance().setAcceptCookie(true)
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                }
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    cacheMode = WebSettings.LOAD_DEFAULT
                                    userAgentString =
                                        "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        isLoadingPage = false
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        runCatching { view?.destroy() }
                                        webViewRef = null
                                        return true
                                    }
                                }
                                webViewRef = this
                                loadUrl(shareUrl)
                            }
                        }
                    )

                    if (isLoadingPage) {
                        CircularProgressIndicator(
                            color = palette.accentPrimary,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                }

                // Bottom 1-tap Import CTA
                Surface(
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Button(
                            onClick = {
                                val wv = webViewRef ?: return@Button
                                isImporting = true
                                scope.launch {
                                    val raw = GeminiShareSyncEngine.evalGeminiDomText(wv)
                                    isImporting = false
                                    onImportExtractedText(raw, shareUrl)
                                }
                            },
                            enabled = !isImporting,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (detectedQaReady) palette.answerGreen else palette.accentPrimary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("live_gemini_import_button")
                        ) {
                            if (isImporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "प्रश्न निकाले जा रहे हैं...",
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
                                    text = if (detectedQaReady) {
                                        "इस चैट से सभी प्रश्न इम्पोर्ट करें ✓"
                                    } else {
                                        "इस पेज से प्रश्न इम्पोर्ट करें (${detectedCharCount} अक्षर)"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CleanUpdateDialog(
    versionConfig: VersionConfig,
    downloadState: UpdateDownloadState,
    onDownloadClick: () -> Unit,
    onOpenDownloadedClick: () -> Unit,
    onOpenInBrowserClick: () -> Unit,
    onLaterClick: () -> Unit
) {
    val palette = LocalAppPalette.current
    Dialog(onDismissRequest = onLaterClick) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = palette.surfaceCard.copy(alpha = 1f),
            border = BorderStroke(1.dp, palette.borderSubtle)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = versionConfig.releaseTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.accentPrimary.copy(alpha = if (palette.isDark) 0.16f else 0.12f),
                        border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = "v${versionConfig.latestVersion}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "क्या नया है:",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))

                versionConfig.changelog.take(4).forEach { bullet ->
                    Text(
                        text = "• $bullet",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                when (downloadState) {
                    is UpdateDownloadState.Downloading -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.surfaceElevated,
                            border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "अपडेट डाउनलोड हो रहा है...",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${downloadState.percent}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.accentPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (downloadState.progress > 0f) {
                                    LinearProgressIndicator(
                                        progress = { downloadState.progress },
                                        color = palette.accentPrimary,
                                        trackColor = palette.borderSubtle,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(7.dp)
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        color = palette.accentPrimary,
                                        trackColor = palette.borderSubtle,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(7.dp)
                                    )
                                }
                                Text(
                                    text = downloadState.sizeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted
                                )
                            }
                        }
                    }

                    is UpdateDownloadState.ReadyToInstall -> {
                        Button(
                            onClick = onOpenDownloadedClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .testTag("update_install_button"),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.answerGreen,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(
                                imageVector = AppIcons.SystemUpdate,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "अभी अपडेट / इंस्टॉल करें ✓",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "डाउनलोड पूरा हो गया — ऊपर बटन दबाते ही सीधे 'Update / Install' स्क्रीन खुल जाएगी।",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary
                        )
                    }

                    is UpdateDownloadState.Failed -> {
                        Text(
                            text = downloadState.reasonHi,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        Button(
                            onClick = onDownloadClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .testTag("update_download_button"),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentPrimary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(
                                imageVector = AppIcons.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "फिर से डाउनलोड करें",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    UpdateDownloadState.Idle -> {
                        Button(
                            onClick = onDownloadClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .testTag("update_download_button"),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentPrimary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(
                                imageVector = AppIcons.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "1-क्लिक डाउनलोड व अपडेट करें",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (versionConfig.downloadUrl.isNotBlank() && downloadState !is UpdateDownloadState.Downloading) {
                    Spacer(modifier = Modifier.height(4.dp))
                    TextButton(
                        onClick = onOpenInBrowserClick,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .testTag("update_open_browser_button")
                    ) {
                        Text(
                            text = "या ब्राउज़र (Chrome) से डाउनलोड करें",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accentPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                TextButton(
                    onClick = onLaterClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .testTag("update_later_button")
                ) {
                    Text(
                        text = if (downloadState is UpdateDownloadState.Downloading) "बैकग्राउंड में डाउनलोड चलने दें" else "बाद में",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textMuted
                    )
                }
            }
        }
    }
}

package com.example

import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.CurrentAffairCategory
import com.example.data.CurrentAffairsRepository
import com.example.data.LocalPreferencesStore
import com.example.data.SyncAndVersionEngine
import com.example.ui.BottomNavTab
import com.example.ui.CurrentAffairsViewModel
import com.example.ui.UpdateDownloadState
import com.example.ui.components.CleanUpdateDialog
import com.example.ui.components.GeminiLiveImportDialog
import com.example.ui.components.LiquidGlassBottomNavBar
import com.example.ui.components.ManualPasteDialog
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.CurrentAffairTheme
import com.example.ui.theme.LocalAppPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainActivity : ComponentActivity() {
    private val _incomingSharedText = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        captureSharedIntent(intent)
        enableEdgeToEdge()

        setContent {
            val sharedText by _incomingSharedText.asStateFlow().collectAsStateWithLifecycle()
            CurrentAffairShell(
                incomingSharedText = sharedText,
                onConsumeSharedText = { _incomingSharedText.value = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureSharedIntent(intent)
    }

    private fun captureSharedIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!shared.isNullOrBlank()) {
                _incomingSharedText.value = shared
            }
        }
    }
}

@Composable
private fun CurrentAffairShell(
    incomingSharedText: String? = null,
    onConsumeSharedText: () -> Unit = {}
) {
    val context = LocalContext.current

    val viewModel: CurrentAffairsViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                CurrentAffairsViewModel(
                    appContext = app.applicationContext,
                    repository = CurrentAffairsRepository(app),
                    localPrefs = LocalPreferencesStore(app),
                    versionConfig = SyncAndVersionEngine.loadBundledVersionConfig(app)
                )
            }
        }
    )

    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val selectedDate by viewModel.selectedDate.collectAsStateWithLifecycle()
    val backgroundTheme by viewModel.backgroundTheme.collectAsStateWithLifecycle()
    val fontSize by viewModel.fontSize.collectAsStateWithLifecycle()
    val showPasteModal by viewModel.showPasteModal.collectAsStateWithLifecycle()
    val showLiveGeminiBrowser by viewModel.showLiveGeminiBrowser.collectAsStateWithLifecycle()
    val interactiveImportHint by viewModel.interactiveImportHint.collectAsStateWithLifecycle()
    val showUpdateModal by viewModel.showUpdateModal.collectAsStateWithLifecycle()
    val availableUpdateConfig by viewModel.availableUpdateConfig.collectAsStateWithLifecycle()
    val isUpdateAvailable by viewModel.isUpdateAvailable.collectAsStateWithLifecycle()
    val isCheckingUpdate by viewModel.isCheckingUpdate.collectAsStateWithLifecycle()
    val updateDownloadState by viewModel.updateDownloadState.collectAsStateWithLifecycle()
    val geminiShareUrl by viewModel.geminiShareUrl.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val syncProgressLabel by viewModel.syncProgressLabel.collectAsStateWithLifecycle()

    val recordsState by viewModel.dailyRecordsState.collectAsStateWithLifecycle()
    val pinnedItemsState by viewModel.pinnedItemsState.collectAsStateWithLifecycle()
    val copyHistoryState by viewModel.copyHistoryState.collectAsStateWithLifecycle()

    LaunchedEffect(incomingSharedText) {
        if (!incomingSharedText.isNullOrBlank()) {
            onConsumeSharedText()
            viewModel.handleSharedIncomingText(incomingSharedText)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.checkForAppUpdates(manual = false)
        viewModel.runAutomaticScheduleSync()
    }

    // Handle back navigation cleanly from Settings to Home
    BackHandler(enabled = activeTab == BottomNavTab.SETTINGS) {
        viewModel.selectTab(BottomNavTab.HOME)
    }

    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            delay(2600L)
            viewModel.clearToast()
        }
    }

    CurrentAffairTheme(
        backgroundTheme = backgroundTheme,
        fontSize = fontSize
    ) {
        val palette = LocalAppPalette.current

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.backgroundBrush)
        ) {
            when (activeTab) {
                BottomNavTab.HOME -> {
                    HomeScreen(
                        selectedCategory = selectedCategory,
                        selectedDate = selectedDate,
                        recordsState = recordsState,
                        pinnedItemsState = pinnedItemsState,
                        isSyncing = isSyncing,
                        syncProgressLabel = syncProgressLabel,
                        interactiveImportHint = interactiveImportHint,
                        isUpdateAvailable = isUpdateAvailable,
                        availableUpdateVersion = availableUpdateConfig.latestVersion,
                        updateDownloadState = updateDownloadState,
                        onSelectCategory = viewModel::selectCategory,
                        onSyncGeminiChat = { viewModel.syncFromGeminiShareLink(manual = true) },
                        onOpenLiveGeminiBrowser = viewModel::openLiveGeminiBrowser,
                        onCancelSync = { viewModel.cancelActiveSync(showFeedback = true) },
                        onOpenUpdateModal = viewModel::openUpdateModal,
                        onStartDirectUpdateDownload = {
                            viewModel.startInAppUpdateDownload { uri ->
                                val readyName = (viewModel.updateDownloadState.value as? UpdateDownloadState.ReadyToInstall)?.fileName
                                openDownloadedUpdateLocation(
                                    context = context,
                                    fileName = readyName,
                                    fallbackUrl = availableUpdateConfig.downloadUrl,
                                    onFeedback = viewModel::showToast
                                )
                            }
                        },
                        onOpenDownloadedUpdate = {
                            val readyName = (updateDownloadState as? UpdateDownloadState.ReadyToInstall)?.fileName
                            openDownloadedUpdateLocation(
                                context = context,
                                fileName = readyName,
                                fallbackUrl = availableUpdateConfig.downloadUrl,
                                onFeedback = viewModel::showToast
                            )
                        },
                        onSelectDate = viewModel::selectDateAndFocusMonth,
                        onJumpToSyncedDate = viewModel::selectDateAndFocusMonth,
                        onCopyAllNotes = { rec ->
                            val export = SyncAndVersionEngine.formatFullExport(
                                rec.date, rec.videoUrl, rec.items
                            )
                            copyToClipboard(context, export)
                            viewModel.logCopyAction(
                                text = export,
                                date = rec.date,
                                category = rec.categoryEnum(),
                                toastMsg = "सभी ${rec.items.size} प्रश्न-उत्तर कॉपी हो गए"
                            )
                        },
                        onCopySingleItem = { item, rec ->
                            val formatted = SyncAndVersionEngine.formatSingleItemExport(
                                title = item.title,
                                question = item.question,
                                answer = item.answer,
                                detail = item.detail,
                                videoUrl = rec.videoUrl
                            )
                            copyToClipboard(context, formatted)
                            viewModel.logCopyAction(
                                text = formatted,
                                date = rec.date,
                                category = rec.categoryEnum(),
                                toastMsg = "प्रश्न व क्लास लिंक कॉपी हो गया"
                            )
                        },
                        onShareWhatsApp = { rec ->
                            val export = SyncAndVersionEngine.formatFullExport(
                                rec.date, rec.videoUrl, rec.items
                            )
                            copyToClipboard(context, export)
                            viewModel.logCopyAction(
                                text = export,
                                date = rec.date,
                                category = rec.categoryEnum(),
                                toastMsg = "WhatsApp के लिए कॉपी हो गया"
                            )
                            shareTextToWhatsAppOrChooser(context, export)
                        },
                        onTogglePin = { item, rec ->
                            viewModel.togglePin(item, rec.date, rec.categoryEnum(), rec.videoUrl)
                        }
                    )
                }

                BottomNavTab.SETTINGS -> {
                    SettingsScreen(
                        backgroundTheme = backgroundTheme,
                        fontSize = fontSize,
                        pinnedItemsState = pinnedItemsState,
                        copyHistoryState = copyHistoryState,
                        versionConfig = availableUpdateConfig,
                        isUpdateAvailable = isUpdateAvailable,
                        isCheckingUpdate = isCheckingUpdate,
                        onSelectBackground = viewModel::setBackgroundTheme,
                        onSelectFontSize = viewModel::setFontSize,
                        onCopyPinnedItem = { pin ->
                            val formatted = SyncAndVersionEngine.formatSingleItemExport(
                                title = pin.title,
                                question = pin.question,
                                answer = pin.answer,
                                detail = pin.detail,
                                videoUrl = pin.videoUrl
                            )
                            copyToClipboard(context, formatted)
                            viewModel.logCopyAction(
                                text = formatted,
                                date = pin.date,
                                category = CurrentAffairCategory.fromWire(pin.category),
                                toastMsg = "पिन किया प्रश्न व क्लास लिंक कॉपी हो गया"
                            )
                        },
                        onUnpinItem = viewModel::unpinById,
                        onRecopyHistory = { entry ->
                            copyToClipboard(context, entry.fullText)
                            viewModel.logCopyAction(
                                text = entry.fullText,
                                date = entry.date,
                                category = CurrentAffairCategory.fromWire(entry.category),
                                toastMsg = "दोबारा कॉपी हो गया"
                            )
                        },
                        onCheckUpdate = { viewModel.checkForAppUpdates(manual = true) },
                        onOpenUpdateModal = viewModel::openUpdateModal
                    )
                }
            }

            // Balanced Liquid Glass Floating Bottom Navigation Bar (Only 2 Tabs)
            LiquidGlassBottomNavBar(
                activeTab = activeTab,
                onSelectTab = viewModel::selectTab,
                modifier = Modifier.align(Alignment.BottomCenter)
            )

            // Floating Top Toast Pill
            AnimatedVisibility(
                visible = toastMessage != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp, start = 20.dp, end = 20.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.45f)),
                    shadowElevation = 10.dp
                ) {
                    Text(
                        text = toastMessage.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }

            // Manual Gemini Notes / Link Paste Modal
            if (showPasteModal) {
                ManualPasteDialog(
                    selectedDate = selectedDate,
                    selectedCategory = selectedCategory,
                    defaultGeminiShareUrl = geminiShareUrl,
                    onDismiss = viewModel::closePasteModal,
                    onSave = { url, notes ->
                        if (notes.isNotBlank()) {
                            copyToClipboard(context, notes)
                        }
                        viewModel.saveManualEntry(url, notes)
                    }
                )
            }

            // In-App Live Google Gemini Share Chat Importer
            if (showLiveGeminiBrowser) {
                GeminiLiveImportDialog(
                    shareUrl = geminiShareUrl,
                    onImportExtractedText = { rawText, url ->
                        viewModel.importExtractedGeminiChatText(rawText, url)
                    },
                    onDismiss = viewModel::closeLiveGeminiBrowser
                )
            }

            // Clean Premium Auto-Update Popup with Live In-App Download Progress Bar
            if (showUpdateModal) {
                CleanUpdateDialog(
                    versionConfig = availableUpdateConfig,
                    downloadState = updateDownloadState,
                    onDownloadClick = {
                        viewModel.startInAppUpdateDownload { _ ->
                            val readyName = (viewModel.updateDownloadState.value as? UpdateDownloadState.ReadyToInstall)?.fileName
                            openDownloadedUpdateLocation(
                                context = context,
                                fileName = readyName,
                                fallbackUrl = availableUpdateConfig.downloadUrl,
                                onFeedback = viewModel::showToast
                            )
                        }
                    },
                    onOpenDownloadedClick = {
                        val readyName = (updateDownloadState as? UpdateDownloadState.ReadyToInstall)?.fileName
                        openDownloadedUpdateLocation(
                            context = context,
                            fileName = readyName,
                            fallbackUrl = availableUpdateConfig.downloadUrl,
                            onFeedback = viewModel::showToast
                        )
                    },
                    onOpenInBrowserClick = {
                        val url = availableUpdateConfig.downloadUrl.trim()
                        if (url.isNotBlank()) {
                            openExternalUrl(context, url)
                        } else {
                            viewModel.showToast("डाउनलोड लिंक उपलब्ध नहीं है")
                        }
                    },
                    onLaterClick = {
                        viewModel.closeUpdateModal()
                        viewModel.resetUpdateDownloadState()
                    }
                )
            }
        }
    }
}

/**
 * Hands off the completed APK update to the system Downloads / Files screen (or browser fallback)
 * without using the restricted REQUEST_INSTALL_PACKAGES permission, so tapping the downloaded APK
 * in Downloads launches Android's Package Installer cleanly on every Android version.
 */
private fun openDownloadedUpdateLocation(
    context: Context,
    fileName: String?,
    fallbackUrl: String,
    onFeedback: (String) -> Unit
) {
    val label = fileName?.takeIf { it.isNotBlank() } ?: "करंट अफेयर APK"

    // 1. Open system Downloads screen where the freshly downloaded APK appears at the very top
    val downloadsIntent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(downloadsIntent) }.isSuccess) {
        onFeedback("डाउनलोड्स खुला — ऊपर वाली $label फ़ाइल पर टैप कर Update दबाएं")
        return
    }

    // 2. Fallback: Open Downloads folder directly in system Files / DocumentsUI
    val docsDownloadIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(
            Uri.parse("content://com.android.externalstorage.documents/document/primary:Download"),
            "vnd.android.document/directory"
        )
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(docsDownloadIntent) }.isSuccess) {
        onFeedback("Download फ़ोल्डर खुला — $label पर टैप कर Update दबाएं")
        return
    }

    // 3. Universal fallback: Open the direct release APK URL in the system browser (Chrome)
    if (fallbackUrl.isNotBlank()) {
        openExternalUrl(context, fallbackUrl)
        onFeedback("ब्राउज़र में अपडेट खोला गया है")
    } else {
        onFeedback("फ़ोन के Files/Downloads फ़ोल्डर में $label खोलकर अपडेट करें")
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("करंट अफेयर", text))
}

private fun openExternalUrl(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        context.startActivity(intent)
    } catch (_: Exception) {
        // Gracefully ignore if no browser handles the URL
    }
}

private fun shareTextToWhatsAppOrChooser(context: Context, text: String) {
    val waIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        setPackage("com.whatsapp")
        putExtra(Intent.EXTRA_TEXT, text)
    }
    try {
        context.startActivity(waIntent)
    } catch (_: Exception) {
        sharePlainTextChooser(context, text, "WhatsApp या ऐप चुनें")
    }
}

private fun sharePlainTextChooser(context: Context, text: String, title: String) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    try {
        context.startActivity(Intent.createChooser(sendIntent, title))
    } catch (_: Exception) {
        // Clipboard already holds the formatted text
    }
}

package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.example.data.GeminiShareSyncEngine
import com.example.data.LocalPreferencesStore
import com.example.data.SyncAndVersionEngine
import com.example.ui.BottomNavTab
import com.example.ui.CurrentAffairsViewModel
import com.example.ui.SharePlatformTarget
import com.example.ui.UpdateDownloadState
import com.example.ui.components.AppShareLinkDialog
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
        configureAppCheck(this, intent)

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
    val syncErrorMessage by viewModel.syncErrorMessage.collectAsStateWithLifecycle()
    val staleSnapshotLatestDate by viewModel.staleSnapshotLatestDate.collectAsStateWithLifecycle()
    val showAppShareDialog by viewModel.showAppShareDialog.collectAsStateWithLifecycle()
    val shareTarget by viewModel.shareTarget.collectAsStateWithLifecycle()
    val includeTodayQaInShare by viewModel.includeTodayQaInShare.collectAsStateWithLifecycle()
    val isGeneratingShareLink by viewModel.isGeneratingShareLink.collectAsStateWithLifecycle()
    val generatedShareLink by viewModel.generatedShareLink.collectAsStateWithLifecycle()
    val customIosShareUrl by viewModel.customIosShareUrl.collectAsStateWithLifecycle()
    val lastBgSyncStatus by viewModel.lastBgSyncStatus.collectAsStateWithLifecycle()
    val cloudSyncToken by viewModel.cloudSyncToken.collectAsStateWithLifecycle()
    val cloudLastSyncStatus by viewModel.cloudLastSyncStatus.collectAsStateWithLifecycle()
    val isCloudSyncing by viewModel.isCloudSyncing.collectAsStateWithLifecycle()
    val isTriggeringServerSync by viewModel.isTriggeringServerSync.collectAsStateWithLifecycle()

    val recordsState by viewModel.dailyRecordsState.collectAsStateWithLifecycle()
    val pinnedItemsState by viewModel.pinnedItemsState.collectAsStateWithLifecycle()
    val copyHistoryState by viewModel.copyHistoryState.collectAsStateWithLifecycle()

    var pendingInstallUri by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(incomingSharedText) {
        if (!incomingSharedText.isNullOrBlank()) {
            onConsumeSharedText()
            viewModel.handleSharedIncomingText(incomingSharedText)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val pending = pendingInstallUri
        if (pending != null) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()) {
                pendingInstallUri = null
                launchDirectApkInstall(
                    context = context,
                    apkUri = pending,
                    fallbackUrl = availableUpdateConfig.downloadUrl,
                    onNeedPermission = { pendingInstallUri = it },
                    onFeedback = viewModel::showToast
                )
            }
        }
        viewModel.checkForAppUpdates(manual = false)
        viewModel.runAutomaticScheduleSync()
        viewModel.syncCloudNow(manual = false)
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
                        syncErrorMessage = syncErrorMessage,
                        interactiveImportHint = interactiveImportHint,
                        staleSnapshotLatestDate = staleSnapshotLatestDate,
                        isUpdateAvailable = isUpdateAvailable,
                        availableUpdateVersion = availableUpdateConfig.latestVersion,
                        updateDownloadState = updateDownloadState,
                        onSelectCategory = viewModel::selectCategory,
                        onSyncGeminiChat = {
                            viewModel.syncTodayAutomatically(
                                manual = true,
                                targetDate = selectedDate
                            )
                        },
                        onDismissSyncError = viewModel::clearSyncError,
                        onOpenGeminiAppWithPrompt = {
                            val promptBundle = viewModel.buildBackupGeminiPromptForClipboard()
                            copyToClipboard(context, promptBundle)
                            viewModel.showToast("क्लास लिंक और प्रॉम्प्ट कॉपी हो गया — Gemini में पेस्ट करें")
                            openGeminiAppOrWeb(context)
                        },
                        onOpenLiveGeminiBrowser = viewModel::openLiveGeminiBrowser,
                        onOpenPasteModal = viewModel::openPasteModal,
                        onCancelSync = { viewModel.cancelActiveSync(showFeedback = true) },
                        onOpenUpdateModal = viewModel::openUpdateModal,
                        onStartDirectUpdateDownload = {
                            viewModel.startInAppUpdateDownload { uri ->
                                launchDirectApkInstall(
                                    context = context,
                                    apkUri = uri,
                                    fallbackUrl = availableUpdateConfig.downloadUrl,
                                    onNeedPermission = { pendingInstallUri = it },
                                    onFeedback = viewModel::showToast
                                )
                            }
                        },
                        onOpenDownloadedUpdate = {
                            val readyUri = (updateDownloadState as? UpdateDownloadState.ReadyToInstall)?.fileUri
                            launchDirectApkInstall(
                                context = context,
                                apkUri = readyUri,
                                fallbackUrl = availableUpdateConfig.downloadUrl,
                                onNeedPermission = { pendingInstallUri = it },
                                onFeedback = viewModel::showToast
                            )
                        },
                        onCopyErrorFingerprints = { errorMsg ->
                            val extracted = extractFingerprintsForClipboard(errorMsg)
                            copyToClipboard(context, extracted)
                            viewModel.showToast("SHA-1 व SHA-256 कॉपी हो गए — Firebase में पेस्ट करें")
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
                        onCopyAllAndOpenGemini = { rec ->
                            val export = SyncAndVersionEngine.formatFullExport(
                                rec.date, rec.videoUrl, rec.items
                            )
                            copyToClipboard(context, export)
                            viewModel.logCopyAction(
                                text = export,
                                date = rec.date,
                                category = rec.categoryEnum(),
                                toastMsg = "पूरा डेटा कॉपी हो गया — Gemini चैट में पेस्ट करें ✓"
                            )
                            openGeminiShareChatUrl(
                                context = context,
                                shareUrl = GeminiShareSyncEngine.GEMINI_REFINE_CHAT_URL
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
                        },
                        onDeleteRecord = { rec ->
                            viewModel.deleteDailyRecord(rec)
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
                        lastBgSyncStatus = lastBgSyncStatus,
                        cloudSyncToken = cloudSyncToken,
                        cloudLastSyncStatus = cloudLastSyncStatus,
                        isCloudSyncing = isCloudSyncing,
                        isTriggeringServerSync = isTriggeringServerSync,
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
                        onCopyHistoryEntry = { entry ->
                            copyToClipboard(context, entry.fullText)
                            viewModel.showToast("हिस्ट्री से दोबारा कॉपी हो गया ✓")
                        },
                        onDeleteCopyHistoryEntry = viewModel::deleteCopyHistoryEntry,
                        onClearCopyHistory = viewModel::clearAllCopyHistory,
                        onCheckUpdate = { viewModel.checkForAppUpdates(manual = true) },
                        onOpenUpdateModal = viewModel::openUpdateModal,
                        onOpenAppShareDialog = { viewModel.openAppShareDialog(SharePlatformTarget.IOS) },
                        onQuickCopyIosShareLink = {
                            val url = viewModel.quickIosShareUrlNow()
                            copyToClipboard(context, url)
                            viewModel.showToast("iOS वेब लिंक कॉपी हो गया ✓")
                        },
                        onOpenBatterySettings = {
                            val intent = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            ).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            if (runCatching { context.startActivity(intent) }.isFailure) {
                                viewModel.showToast("फ़ोन की Settings > Apps > करंट अफेयर > Battery खोलें")
                            }
                        },
                        onSaveCloudSyncToken = viewModel::saveCloudSyncToken,
                        onTriggerCloudSyncNow = { viewModel.syncCloudNow(manual = true) },
                        onTriggerServerSync = viewModel::triggerServerWebSync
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
                        viewModel.startInAppUpdateDownload { uri ->
                            launchDirectApkInstall(
                                context = context,
                                apkUri = uri,
                                fallbackUrl = availableUpdateConfig.downloadUrl,
                                onNeedPermission = { pendingInstallUri = it },
                                onFeedback = viewModel::showToast
                            )
                        }
                    },
                    onOpenDownloadedClick = {
                        val readyUri = (updateDownloadState as? UpdateDownloadState.ReadyToInstall)?.fileUri
                        launchDirectApkInstall(
                            context = context,
                            apkUri = readyUri,
                            fallbackUrl = availableUpdateConfig.downloadUrl,
                            onNeedPermission = { pendingInstallUri = it },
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

            // In-App iOS & Android App Link Generator Dialog
            if (showAppShareDialog) {
                AppShareLinkDialog(
                    selectedTarget = shareTarget,
                    includeTodayQa = includeTodayQaInShare,
                    isGenerating = isGeneratingShareLink,
                    generatedLink = generatedShareLink,
                    customIosShareUrl = customIosShareUrl,
                    onSelectTarget = viewModel::selectShareTarget,
                    onToggleIncludeTodayQa = viewModel::toggleIncludeTodayQaInShare,
                    onRegenerateLink = { viewModel.generateAppShareLink() },
                    onSaveCustomIosUrl = viewModel::saveCustomIosShareUrl,
                    onCopyLinkOnly = { url ->
                        copyToClipboard(context, url)
                        viewModel.showToast("शेयर लिंक कॉपी हो गया ✓")
                    },
                    onShareFullInvite = { fullMessage ->
                        copyToClipboard(context, fullMessage)
                        sharePlainTextChooser(context, fullMessage, "iOS / Android ऐप लिंक शेयर करें")
                    },
                    onOpenPagesSetup = { pagesUrl ->
                        openExternalUrl(context, pagesUrl)
                    },
                    onDismiss = viewModel::closeAppShareDialog
                )
            }
        }
    }
}

/**
 * Launches Android's native "Update / Install" PackageInstaller dialog directly over the app
 * right after the APK finishes downloading. On Android 8+ first-time use, prompts the user
 * once to toggle "Allow from this source" and automatically resumes installation on return.
 */
private fun launchDirectApkInstall(
    context: Context,
    apkUri: Uri?,
    fallbackUrl: String,
    onNeedPermission: (Uri) -> Unit,
    onFeedback: (String) -> Unit
) {
    if (apkUri == null) {
        if (fallbackUrl.isNotBlank()) {
            openExternalUrl(context, fallbackUrl)
            onFeedback("ब्राउज़र में अपडेट खोला गया है")
        } else {
            onFeedback("अपडेट फ़ाइल तैयार नहीं है, कृपया फिर से डाउनलोड करें")
        }
        return
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        !context.packageManager.canRequestPackageInstalls()
    ) {
        onNeedPermission(apkUri)
        onFeedback("सीधे अपडेट के लिए बस एक बार 'Allow from this source' चालू करें")
        val settingsIntent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(settingsIntent) }.isSuccess) return
    }

    val installIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(apkUri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(installIntent) }.isSuccess) {
        return
    }

    // Fallback: open direct APK URL in system browser
    if (fallbackUrl.isNotBlank()) {
        openExternalUrl(context, fallbackUrl)
        onFeedback("ब्राउज़र में अपडेट खोला गया है")
    } else {
        onFeedback("इंस्टॉलर खुल नहीं सका, कृपया फिर से प्रयास करें")
    }
}

private fun extractFingerprintsForClipboard(errorMsg: String): String {
    val sha1 = Regex("SHA-1:\\s*([0-9A-Fa-f:]{59})").find(errorMsg)?.groupValues?.getOrNull(1)
    val sha256 = Regex("SHA-256:\\s*([0-9A-Fa-f:]{95})").find(errorMsg)?.groupValues?.getOrNull(1)
    return listOfNotNull(
        sha1?.let { "SHA-1: $it" },
        sha256?.let { "SHA-256: $it" }
    ).joinToString("\n").ifBlank { errorMsg }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("करंट अफेयर", text))
}

private fun openExternalUrl(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        // Gracefully ignore if no browser handles the URL
    }
}

private fun openGeminiShareChatUrl(context: Context, shareUrl: String) {
    val geminiIntent = Intent(Intent.ACTION_VIEW, Uri.parse(shareUrl)).apply {
        setPackage("com.google.android.apps.bard")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(geminiIntent) }.isSuccess) return
    openExternalUrl(context, shareUrl)
}

private fun openGeminiAppOrWeb(context: Context) {
    val geminiLaunch = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.bard")
    if (geminiLaunch != null) {
        geminiLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(geminiLaunch) }.isSuccess) return
    }
    openExternalUrl(context, "https://gemini.google.com/app")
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

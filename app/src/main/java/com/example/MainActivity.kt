package com.example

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
import com.example.ai.CurrentAffairsAiService
import com.example.ai.configureAppCheck
import com.example.data.CurrentAffairCategory
import com.example.data.CurrentAffairsRepository
import com.example.data.LocalPreferencesStore
import com.example.data.SyncAndVersionEngine
import com.example.ui.BottomNavTab
import com.example.ui.CurrentAffairsViewModel
import com.example.ui.components.CleanUpdateDialog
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

        // STEP 1: Configure Firebase App Check with launch intent before any UI or AI calls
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
                    aiService = CurrentAffairsAiService(),
                    versionConfig = SyncAndVersionEngine.loadBundledVersionConfig(app)
                )
            }
        }
    )

    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val selectedDate by viewModel.selectedDate.collectAsStateWithLifecycle()
    val calYear by viewModel.calYear.collectAsStateWithLifecycle()
    val calMonth by viewModel.calMonth.collectAsStateWithLifecycle()
    val backgroundTheme by viewModel.backgroundTheme.collectAsStateWithLifecycle()
    val fontSize by viewModel.fontSize.collectAsStateWithLifecycle()
    val showPasteModal by viewModel.showPasteModal.collectAsStateWithLifecycle()
    val pasteModalInitialUrl by viewModel.pasteModalInitialUrl.collectAsStateWithLifecycle()
    val showUpdateModal by viewModel.showUpdateModal.collectAsStateWithLifecycle()
    val availableUpdateConfig by viewModel.availableUpdateConfig.collectAsStateWithLifecycle()
    val isUpdateAvailable by viewModel.isUpdateAvailable.collectAsStateWithLifecycle()
    val isCheckingUpdate by viewModel.isCheckingUpdate.collectAsStateWithLifecycle()
    val customGeminiApiKey by viewModel.customGeminiApiKey.collectAsStateWithLifecycle()
    val githubRepo by viewModel.githubRepo.collectAsStateWithLifecycle()
    val geminiShareUrl by viewModel.geminiShareUrl.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()
    val lastSyncSummary by viewModel.lastSyncSummary.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val syncProgressLabel by viewModel.syncProgressLabel.collectAsStateWithLifecycle()
    val discoveredClasses by viewModel.discoveredClasses.collectAsStateWithLifecycle()
    val aiFormatState by viewModel.aiFormatState.collectAsStateWithLifecycle()
    val directExtractState by viewModel.directExtractState.collectAsStateWithLifecycle()
    val aiRevisionState by viewModel.aiRevisionState.collectAsStateWithLifecycle()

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
                        calYear = calYear,
                        calMonth = calMonth,
                        recordsState = recordsState,
                        pinnedItemsState = pinnedItemsState,
                        isSyncing = isSyncing,
                        syncProgressLabel = syncProgressLabel,
                        isUpdateAvailable = isUpdateAvailable,
                        availableUpdateVersion = availableUpdateConfig.latestVersion,
                        discoveredClass = discoveredClasses[selectedCategory],
                        directExtractState = directExtractState,
                        aiRevisionState = aiRevisionState,
                        onSelectCategory = viewModel::selectCategory,
                        onSyncCheck = { viewModel.runDailySyncCheck(manual = true) },
                        onSyncGeminiChat = { viewModel.syncFromGeminiShareLink(manual = true) },
                        onCancelSync = { viewModel.cancelActiveSync(showFeedback = true) },
                        onOpenUpdateModal = viewModel::openUpdateModal,
                        onOpenSettings = { viewModel.selectTab(BottomNavTab.SETTINGS) },
                        onOpenPasteModal = viewModel::openPasteModal,
                        onExtractYouTubeDirect = { url, dateOverride ->
                            viewModel.extractAndSaveFromYouTubeUrl(url, dateOverride)
                        },
                        onPrevMonth = { viewModel.changeMonth(-1) },
                        onNextMonth = { viewModel.changeMonth(1) },
                        onSelectDate = viewModel::selectDate,
                        onJumpToSyncedDate = viewModel::selectDateAndFocusMonth,
                        onOpenVideoUrl = { url -> openExternalUrl(context, url) },
                        onCopyRawUrl = { url, date, cat ->
                            copyToClipboard(context, url)
                            viewModel.logCopyAction(
                                text = url,
                                date = date,
                                category = cat,
                                toastMsg = "क्लास लिंक कॉपी हो गया"
                            )
                        },
                        onCopyLink = { rec ->
                            copyToClipboard(context, rec.videoUrl)
                            viewModel.logCopyAction(
                                text = rec.videoUrl,
                                date = rec.date,
                                category = rec.categoryEnum(),
                                toastMsg = "लिंक कॉपी हो गया (5 दिन तक सुरक्षित)"
                            )
                        },
                        onCopyAllNotes = { rec ->
                            val export = SyncAndVersionEngine.formatFullExport(
                                rec.date, rec.videoUrl, rec.items
                            )
                            copyToClipboard(context, export)
                            viewModel.logCopyAction(
                                text = export,
                                date = rec.date,
                                category = rec.categoryEnum(),
                                toastMsg = "सभी प्रश्न और लिंक कॉपी हो गए"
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
                        onCopyGoogleDocs = { rec ->
                            val export = SyncAndVersionEngine.formatFullExport(
                                rec.date, rec.videoUrl, rec.items
                            )
                            copyToClipboard(context, export)
                            viewModel.logCopyAction(
                                text = export,
                                date = rec.date,
                                category = rec.categoryEnum(),
                                toastMsg = "Google Docs के लिए कॉपी हो गया"
                            )
                            sharePlainTextChooser(context, export, "Google Docs में भेजें")
                        },
                        onCopyMeriTaiyari = { rec ->
                            val export = SyncAndVersionEngine.formatFullExport(
                                rec.date, rec.videoUrl, rec.items
                            )
                            copyToClipboard(context, export)
                            viewModel.logCopyAction(
                                text = export,
                                date = rec.date,
                                category = rec.categoryEnum(),
                                toastMsg = "Meri Taiyari के लिए डेटा कॉपी हो गया"
                            )
                        },
                        onTogglePin = { item, rec ->
                            viewModel.togglePin(item, rec.date, rec.categoryEnum(), rec.videoUrl)
                        },
                        onGenerateAiRevision = { rec ->
                            viewModel.generateQuickRevisionWithGemini(rec)
                        },
                        onReExtractRecord = { rec ->
                            viewModel.reExtractRecord(rec)
                        },
                        onCopyAiRevision = { summaryText ->
                            copyToClipboard(context, summaryText)
                            viewModel.logCopyAction(
                                text = summaryText,
                                date = selectedDate,
                                category = selectedCategory,
                                toastMsg = "Gemini रिविजन कैप्सूल कॉपी हो गया"
                            )
                        },
                        onDismissAiRevision = viewModel::dismissRevisionCard
                    )
                }

                BottomNavTab.SETTINGS -> {
                    SettingsScreen(
                        backgroundTheme = backgroundTheme,
                        fontSize = fontSize,
                        pinnedItemsState = pinnedItemsState,
                        copyHistoryState = copyHistoryState,
                        lastSyncSummary = lastSyncSummary,
                        versionConfig = availableUpdateConfig,
                        isCheckingUpdate = isCheckingUpdate,
                        customGeminiApiKey = customGeminiApiKey,
                        githubRepo = githubRepo,
                        geminiShareUrl = geminiShareUrl,
                        onSelectBackground = viewModel::setBackgroundTheme,
                        onSelectFontSize = viewModel::setFontSize,
                        onCopyPinnedItem = { pin ->
                            val formatted = "${pin.title}\nप्रश्न: ${pin.question}\nउत्तर: ${pin.answer}\nविवरण: ${pin.detail}"
                            copyToClipboard(context, formatted)
                            viewModel.logCopyAction(
                                text = formatted,
                                date = pin.date,
                                category = CurrentAffairCategory.fromWire(pin.category),
                                toastMsg = "पिन किया प्रश्न कॉपी हो गया"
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
                        onSyncCheck = { viewModel.runDailySyncCheck(manual = true) },
                        onSyncGeminiChat = { viewModel.syncFromGeminiShareLink(manual = true) },
                        onSaveGeminiShareUrl = viewModel::saveGeminiShareUrl,
                        onOpenGeminiShareUrl = { url -> openExternalUrl(context, url) },
                        onSaveCustomGeminiApiKey = viewModel::saveCustomGeminiApiKey,
                        onSaveGithubRepo = viewModel::saveGithubRepo,
                        onCheckUpdate = { viewModel.checkForAppUpdates(manual = true) }
                    )
                }
            }

            // Balanced iOS Liquid Glass Floating Bottom Navigation Bar (Only 2 Tabs)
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

            // Manual "+ लिंक पेस्ट करें" + Gemini 4-Line Formatter Modal
            if (showPasteModal) {
                ManualPasteDialog(
                    selectedDate = selectedDate,
                    selectedCategory = selectedCategory,
                    initialVideoUrl = pasteModalInitialUrl,
                    aiFormatState = aiFormatState,
                    onFormatWithGemini = viewModel::formatRawNotesWithGemini,
                    onExtractFromYouTube = viewModel::extractNotesFromYouTubeInModal,
                    onConsumeAiFormatted = viewModel::clearAiFormatState,
                    onDismiss = viewModel::closePasteModal,
                    onSave = { url, notes ->
                        copyToClipboard(context, "$url\n\n$notes")
                        viewModel.saveManualEntry(url, notes)
                    }
                )
            }

            // Clean Premium Auto-Update Popup
            if (showUpdateModal) {
                CleanUpdateDialog(
                    versionConfig = availableUpdateConfig,
                    onDownloadClick = {
                        viewModel.closeUpdateModal()
                        viewModel.showToast("नया अपडेट (v${availableUpdateConfig.latestVersion}) डाउनलोड शुरू हो गया है...")
                        if (availableUpdateConfig.downloadUrl.isNotBlank()) {
                            openExternalUrl(context, availableUpdateConfig.downloadUrl)
                        }
                    },
                    onLaterClick = viewModel::closeUpdateModal
                )
            }
        }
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

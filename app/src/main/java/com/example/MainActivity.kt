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
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.CurrentAffairsAiService
import com.example.ai.configureAppCheck
import com.example.data.AppBackgroundTheme
import com.example.data.AppFontSize
import com.example.data.CurrentAffairCategory
import com.example.data.CurrentAffairsRepository
import com.example.data.LocalPreferencesStore
import com.example.data.SyncAndVersionEngine
import com.example.ui.BottomNavTab
import com.example.ui.CurrentAffairsViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.authStateFlow
import com.example.ui.auth.signOutGoogle
import com.example.ui.components.CleanUpdateDialog
import com.example.ui.components.LiquidGlassBottomNavBar
import com.example.ui.components.ManualPasteDialog
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.CurrentAffairTheme
import com.example.ui.theme.LocalAppPalette
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI or Firebase calls
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            CurrentAffairRootApp()
        }
    }
}

@Composable
private fun CurrentAffairRootApp() {
    val context = LocalContext.current
    val localPrefs = remember(context) { LocalPreferencesStore(context.applicationContext) }
    val localBg by localPrefs.backgroundTheme.collectAsStateWithLifecycle(initialValue = AppBackgroundTheme.OLED)
    val localFont by localPrefs.fontSize.collectAsStateWithLifecycle(initialValue = AppFontSize.MEDIUM)

    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        CurrentAffairTheme(backgroundTheme = localBg, fontSize = localFont) {
            AuthScreen(onAuthSuccess = { /* AuthStateListener updates currentUser reactively */ })
        }
    } else {
        key(user.uid) {
            AuthenticatedCurrentAffairShell(user = user)
        }
    }
}

@Composable
private fun AuthenticatedCurrentAffairShell(user: FirebaseUser) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: CurrentAffairsViewModel = viewModel(
        key = user.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                CurrentAffairsViewModel(
                    repository = CurrentAffairsRepository(db),
                    localPrefs = LocalPreferencesStore(app),
                    aiService = CurrentAffairsAiService(),
                    versionConfig = SyncAndVersionEngine.loadBundledVersionConfig(app),
                    currentUserId = user.uid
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
    val showUpdateModal by viewModel.showUpdateModal.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()
    val lastSyncSummary by viewModel.lastSyncSummary.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val aiFormatState by viewModel.aiFormatState.collectAsStateWithLifecycle()
    val aiRevisionState by viewModel.aiRevisionState.collectAsStateWithLifecycle()

    val recordsState by viewModel.dailyRecordsState.collectAsStateWithLifecycle()
    val pinnedItemsState by viewModel.pinnedItemsState.collectAsStateWithLifecycle()
    val copyHistoryState by viewModel.copyHistoryState.collectAsStateWithLifecycle()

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
        val displayName = user.displayName.orEmpty().ifBlank { "अभ्यर्थी" }
        val email = user.email.orEmpty()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.backgroundBrush)
        ) {
            when (activeTab) {
                BottomNavTab.HOME -> {
                    HomeScreen(
                        userDisplayName = displayName,
                        selectedCategory = selectedCategory,
                        selectedDate = selectedDate,
                        calYear = calYear,
                        calMonth = calMonth,
                        recordsState = recordsState,
                        pinnedItemsState = pinnedItemsState,
                        isSyncing = isSyncing,
                        aiRevisionState = aiRevisionState,
                        onOpenSettings = { viewModel.selectTab(BottomNavTab.SETTINGS) },
                        onSelectCategory = viewModel::selectCategory,
                        onSyncCheck = { viewModel.runDailySyncCheck(manual = true) },
                        onOpenPasteModal = viewModel::openPasteModal,
                        onPrevMonth = { viewModel.changeMonth(-1) },
                        onNextMonth = { viewModel.changeMonth(1) },
                        onSelectDate = viewModel::selectDate,
                        onOpenVideoUrl = { url -> openExternalUrl(context, url) },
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
                        userDisplayName = displayName,
                        userEmail = email,
                        backgroundTheme = backgroundTheme,
                        fontSize = fontSize,
                        pinnedItemsState = pinnedItemsState,
                        copyHistoryState = copyHistoryState,
                        lastSyncSummary = lastSyncSummary,
                        versionConfig = viewModel.appVersionConfig,
                        onSignOut = {
                            signOutGoogle(
                                credentialManager = credentialManager,
                                scope = scope
                            )
                        },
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
                        onCheckUpdate = viewModel::openUpdateModal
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
                    aiFormatState = aiFormatState,
                    onFormatWithGemini = viewModel::formatRawNotesWithGemini,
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
                    versionConfig = viewModel.appVersionConfig,
                    onDownloadClick = {
                        viewModel.closeUpdateModal()
                        viewModel.showToast("नया अपडेट (v${viewModel.appVersionConfig.latestVersion}) डाउनलोड शुरू हो गया है...")
                        if (viewModel.appVersionConfig.downloadUrl.isNotBlank()) {
                            openExternalUrl(context, viewModel.appVersionConfig.downloadUrl)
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

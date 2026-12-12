package com.example.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.CurrentAffairsAiService
import com.example.data.AppBackgroundTheme
import com.example.data.AppFontSize
import com.example.data.CopyHistoryEntry
import com.example.data.CurrentAffairCategory
import com.example.data.CurrentAffairsRepository
import com.example.data.DailyRecord
import com.example.data.FIVE_DAYS_MILLIS
import com.example.data.GeminiShareSyncEngine
import com.example.data.LocalPreferencesStore
import com.example.data.PinnedItem
import com.example.data.QaItem
import com.example.data.SeedData
import com.example.data.SyncAndVersionEngine
import com.example.data.SyncCheckSummary
import com.example.data.VersionConfig
import com.example.data.YouTubeVideoContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "CurrentAffairsVM"

enum class BottomNavTab { HOME, SETTINGS }

sealed interface DataUiState<out T> {
    data object Loading : DataUiState<Nothing>
    data class Success<T>(val data: T) : DataUiState<T>
    data class Error(val message: String) : DataUiState<Nothing>
}

sealed interface AiFormatState {
    data object Idle : AiFormatState
    data object Loading : AiFormatState
    data class Success(val formattedText: String, val itemCount: Int) : AiFormatState
    data class Error(val message: String) : AiFormatState
}

sealed interface AiRevisionState {
    data object Idle : AiRevisionState
    data object Loading : AiRevisionState
    data class Streaming(val text: String) : AiRevisionState
    data class Success(val text: String) : AiRevisionState
    data class Error(val message: String) : AiRevisionState
}

data class DiscoveredClassInfo(
    val date: String,
    val category: CurrentAffairCategory,
    val title: String,
    val videoUrl: String,
    val errorMessage: String? = null
)

class CurrentAffairsViewModel(
    private val appContext: Context,
    private val repository: CurrentAffairsRepository,
    private val localPrefs: LocalPreferencesStore,
    private val aiService: CurrentAffairsAiService,
    private val versionConfig: VersionConfig
) : ViewModel() {

    private val initialTodayIst = SyncAndVersionEngine.todayDateIst()
    private val initialYearMonth = SyncAndVersionEngine.todayYearMonthIst()

    private val _activeTab = MutableStateFlow(BottomNavTab.HOME)
    val activeTab: StateFlow<BottomNavTab> = _activeTab.asStateFlow()

    private val _selectedCategory = MutableStateFlow(CurrentAffairCategory.RAJASTHAN)
    val selectedCategory: StateFlow<CurrentAffairCategory> = _selectedCategory.asStateFlow()

    private val _selectedDate = MutableStateFlow(initialTodayIst)
    val selectedDate: StateFlow<String> = _selectedDate.asStateFlow()

    private val _calYear = MutableStateFlow(initialYearMonth.first)
    val calYear: StateFlow<Int> = _calYear.asStateFlow()

    // 1-indexed month (1..12)
    private val _calMonth = MutableStateFlow(initialYearMonth.second)
    val calMonth: StateFlow<Int> = _calMonth.asStateFlow()

    private val _backgroundTheme = MutableStateFlow(AppBackgroundTheme.OLED)
    val backgroundTheme: StateFlow<AppBackgroundTheme> = _backgroundTheme.asStateFlow()

    private val _fontSize = MutableStateFlow(AppFontSize.MEDIUM)
    val fontSize: StateFlow<AppFontSize> = _fontSize.asStateFlow()

    private val _showPasteModal = MutableStateFlow(false)
    val showPasteModal: StateFlow<Boolean> = _showPasteModal.asStateFlow()

    private val _pasteModalInitialUrl = MutableStateFlow("")
    val pasteModalInitialUrl: StateFlow<String> = _pasteModalInitialUrl.asStateFlow()

    private val _showUpdateModal = MutableStateFlow(
        versionConfig.latestVersion != versionConfig.currentVersion
    )
    val showUpdateModal: StateFlow<Boolean> = _showUpdateModal.asStateFlow()

    private val _availableUpdateConfig = MutableStateFlow(versionConfig)
    val availableUpdateConfig: StateFlow<VersionConfig> = _availableUpdateConfig.asStateFlow()

    private val _isUpdateAvailable = MutableStateFlow(
        versionConfig.latestVersion != versionConfig.currentVersion
    )
    val isUpdateAvailable: StateFlow<Boolean> = _isUpdateAvailable.asStateFlow()

    private val _isCheckingUpdate = MutableStateFlow(false)
    val isCheckingUpdate: StateFlow<Boolean> = _isCheckingUpdate.asStateFlow()

    private val _customGeminiApiKey = MutableStateFlow("")
    val customGeminiApiKey: StateFlow<String> = _customGeminiApiKey.asStateFlow()

    private val _githubRepo = MutableStateFlow(versionConfig.githubRepo)
    val githubRepo: StateFlow<String> = _githubRepo.asStateFlow()

    private val _geminiShareUrl = MutableStateFlow(GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL)
    val geminiShareUrl: StateFlow<String> = _geminiShareUrl.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _lastSyncSummary = MutableStateFlow<SyncCheckSummary?>(null)
    val lastSyncSummary: StateFlow<SyncCheckSummary?> = _lastSyncSummary.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _syncProgressLabel = MutableStateFlow<String?>(null)
    val syncProgressLabel: StateFlow<String?> = _syncProgressLabel.asStateFlow()

    private val _discoveredClasses =
        MutableStateFlow<Map<CurrentAffairCategory, DiscoveredClassInfo>>(emptyMap())
    val discoveredClasses: StateFlow<Map<CurrentAffairCategory, DiscoveredClassInfo>> =
        _discoveredClasses.asStateFlow()

    private val _aiFormatState = MutableStateFlow<AiFormatState>(AiFormatState.Idle)
    val aiFormatState: StateFlow<AiFormatState> = _aiFormatState.asStateFlow()

    private val _directExtractState = MutableStateFlow<AiFormatState>(AiFormatState.Idle)
    val directExtractState: StateFlow<AiFormatState> = _directExtractState.asStateFlow()

    private val _aiRevisionState = MutableStateFlow<AiRevisionState>(AiRevisionState.Idle)
    val aiRevisionState: StateFlow<AiRevisionState> = _aiRevisionState.asStateFlow()

    val dailyRecordsState: StateFlow<DataUiState<List<DailyRecord>>> =
        repository.observeDailyRecords()
            .map<List<DailyRecord>, DataUiState<List<DailyRecord>>> { records ->
                cleanupExpiredRecordsAsync(records)
                DataUiState.Success(records)
            }
            .catch { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Error observing daily records", error)
                emit(DataUiState.Error(error.message ?: "डेटा लोड करने में समस्या आई"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = DataUiState.Loading
            )

    val pinnedItemsState: StateFlow<DataUiState<List<PinnedItem>>> =
        repository.observePinnedItems()
            .map<List<PinnedItem>, DataUiState<List<PinnedItem>>> { DataUiState.Success(it) }
            .catch { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Error observing pinned items", error)
                emit(DataUiState.Error(error.message ?: "पिन संग्रह लोड नहीं हो सका"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = DataUiState.Loading
            )

    val copyHistoryState: StateFlow<DataUiState<List<CopyHistoryEntry>>> =
        repository.observeCopyHistory()
            .map<List<CopyHistoryEntry>, DataUiState<List<CopyHistoryEntry>>> { entries ->
                cleanupExpiredHistoryAsync(entries)
                DataUiState.Success(entries)
            }
            .catch { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Error observing copy history", error)
                emit(DataUiState.Error(error.message ?: "हिस्ट्री लोड नहीं हो सकी"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = DataUiState.Loading
            )

    private val cleanedIds = mutableSetOf<String>()
    private val completedAutoSyncKeys = mutableSetOf<String>()
    private var lastAutoGeminiShareSyncKey: String? = null
    private var activeSyncJob: Job? = null
    private var lastAutoUpdateCheckMillis: Long = 0L

    init {
        viewModelScope.launch {
            localPrefs.backgroundTheme.collect { _backgroundTheme.value = it }
        }
        viewModelScope.launch {
            localPrefs.fontSize.collect { _fontSize.value = it }
        }
        viewModelScope.launch {
            localPrefs.customGeminiApiKey.collect { _customGeminiApiKey.value = it }
        }
        viewModelScope.launch {
            localPrefs.githubRepo.collect { savedRepo ->
                if (savedRepo.isNotBlank()) {
                    _githubRepo.value = savedRepo
                }
            }
        }
        viewModelScope.launch {
            localPrefs.geminiShareUrl.collect { savedUrl ->
                _geminiShareUrl.value = savedUrl
            }
        }
        viewModelScope.launch {
            repository.seedInitial10DecIfMissing()
            // Wait briefly for stored preferences (optional API key / repo / Gemini share link) before initial sync
            val savedKey = localPrefs.customGeminiApiKey.first()
            _customGeminiApiKey.value = savedKey
            val savedRepo = localPrefs.githubRepo.first()
            if (savedRepo.isNotBlank()) _githubRepo.value = savedRepo
            val savedShareUrl = localPrefs.geminiShareUrl.first()
            _geminiShareUrl.value = savedShareUrl

            // Run update check and schedule sync in parallel on launch
            checkForAppUpdates(manual = false)
            runAutomaticScheduleSync()
        }
    }

    private fun cleanupExpiredRecordsAsync(records: List<DailyRecord>) {
        val now = System.currentTimeMillis()
        val expired = records.filter { rec ->
            (now - rec.createdAtMillis > FIVE_DAYS_MILLIS) && rec.id !in cleanedIds
        }
        if (expired.isNotEmpty()) {
            viewModelScope.launch {
                expired.forEach { rec ->
                    cleanedIds.add(rec.id)
                    repository.deleteDailyRecord(rec.id)
                }
            }
        }
    }

    private fun cleanupExpiredHistoryAsync(entries: List<CopyHistoryEntry>) {
        val now = System.currentTimeMillis()
        val expired = entries.filter { item ->
            (now - item.createdAtMillis > FIVE_DAYS_MILLIS) && item.id !in cleanedIds
        }
        if (expired.isNotEmpty()) {
            viewModelScope.launch {
                expired.forEach { entry ->
                    cleanedIds.add(entry.id)
                    repository.deleteCopyHistory(entry.id)
                }
            }
        }
    }

    fun selectTab(tab: BottomNavTab) {
        _activeTab.value = tab
    }

    fun selectCategory(category: CurrentAffairCategory) {
        _selectedCategory.value = category
        _aiRevisionState.value = AiRevisionState.Idle
        _directExtractState.value = AiFormatState.Idle
    }

    fun selectDate(dateStr: String) {
        _selectedDate.value = dateStr
        _aiRevisionState.value = AiRevisionState.Idle
        _directExtractState.value = AiFormatState.Idle
    }

    fun selectDateAndFocusMonth(dateStr: String) {
        selectDate(dateStr)
        val parts = dateStr.split("-")
        if (parts.size == 3) {
            val y = parts[0].toIntOrNull()
            val m = parts[1].toIntOrNull()
            if (y != null && m != null && m in 1..12) {
                _calYear.value = y
                _calMonth.value = m
            }
        }
    }

    fun changeMonth(delta: Int) {
        var newMonth = _calMonth.value + delta
        var newYear = _calYear.value
        if (newMonth < 1) {
            newMonth = 12
            newYear--
        } else if (newMonth > 12) {
            newMonth = 1
            newYear++
        }
        _calMonth.value = newMonth
        _calYear.value = newYear
    }

    fun openPasteModal(initialUrl: String = "") {
        _aiFormatState.value = AiFormatState.Idle
        _pasteModalInitialUrl.value = initialUrl
        _showPasteModal.value = true
    }

    fun closePasteModal() {
        _showPasteModal.value = false
    }

    fun openUpdateModal() {
        _showUpdateModal.value = true
    }

    fun checkForAppUpdates(manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!manual && (now - lastAutoUpdateCheckMillis) < 120_000L) {
            return
        }
        viewModelScope.launch {
            val savedRepo = localPrefs.githubRepo.first()
            if (savedRepo.isNotBlank()) _githubRepo.value = savedRepo
            val repo = _githubRepo.value.ifBlank { versionConfig.githubRepo }
            if (repo.isBlank()) {
                if (manual) {
                    if (_availableUpdateConfig.value.latestVersion != _availableUpdateConfig.value.currentVersion) {
                        _isUpdateAvailable.value = true
                        _showUpdateModal.value = true
                    } else {
                        showToast("ऑटो-अपडेट के लिए नीचे अपनी GitHub रिपॉजिटरी (username/repo) सेव करें")
                    }
                }
                return@launch
            }
            lastAutoUpdateCheckMillis = now
            if (manual) _isCheckingUpdate.value = true
            try {
                val remoteUpdate = SyncAndVersionEngine.checkGitHubReleaseUpdate(
                    githubRepo = repo,
                    installedConfig = versionConfig
                )
                if (remoteUpdate != null) {
                    val wasAlreadyDetected = _isUpdateAvailable.value &&
                        _availableUpdateConfig.value.releaseTag == remoteUpdate.releaseTag
                    _availableUpdateConfig.value = remoteUpdate
                    _isUpdateAvailable.value = true
                    if (manual || !wasAlreadyDetected) {
                        _showUpdateModal.value = true
                    }
                } else {
                    _isUpdateAvailable.value = false
                    if (manual) {
                        showToast("आपका ऐप नवीनतम वर्ज़न (${versionConfig.releaseTag}) पर है")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed", e)
                if (manual) {
                    showToast("अपडेट जांचने में समस्या आई, इंटरनेट जांचें")
                }
            } finally {
                _isCheckingUpdate.value = false
            }
        }
    }

    fun saveCustomGeminiApiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        _customGeminiApiKey.value = trimmed
        viewModelScope.launch {
            localPrefs.saveCustomGeminiApiKey(trimmed)
            if (trimmed.isNotBlank()) {
                showToast("Gemini API Key सेव हो गई — अब ऑटो-सिंक चलाया जा रहा है")
                completedAutoSyncKeys.clear()
                runAutomaticScheduleSync()
            } else {
                showToast("कस्टम Gemini API Key हटाई गई (डिफ़ॉल्ट Firebase AI सक्रिय)")
            }
        }
    }

    fun saveGithubRepo(repo: String) {
        val cleaned = repo.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trim('/')
        _githubRepo.value = cleaned
        viewModelScope.launch {
            localPrefs.saveGithubRepo(cleaned)
            if (cleaned.isNotBlank()) {
                showToast("GitHub रिपॉजिटरी सेव हुई — अपडेट जांचा जा रहा है...")
                checkForAppUpdates(manual = true)
            } else {
                showToast("GitHub रिपॉजिटरी साफ़ की गई")
            }
        }
    }

    fun saveGeminiShareUrl(url: String) {
        val cleaned = GeminiShareSyncEngine.extractGeminiShareUrl(url) ?: url.trim()
        _geminiShareUrl.value = cleaned
        viewModelScope.launch {
            localPrefs.saveGeminiShareUrl(cleaned)
            lastAutoGeminiShareSyncKey = null
            if (GeminiShareSyncEngine.isGeminiShareUrl(cleaned)) {
                showToast("Gemini चैट लिंक सेव हुआ — प्रश्न सिंक हो रहे हैं...")
                syncFromGeminiShareLink(manual = true)
            } else if (cleaned.isBlank()) {
                showToast("डिफ़ॉल्ट Gemini चैट लिंक पुनः सेट किया गया")
            } else {
                showToast("कृपया मान्य https://share.gemini.google/... लिंक डालें")
            }
        }
    }

    fun syncFromGeminiShareLink(manual: Boolean = true) {
        val shareUrl = _geminiShareUrl.value.trim()
        if (!GeminiShareSyncEngine.isGeminiShareUrl(shareUrl)) {
            if (manual) {
                showToast("सेटिंग्स में मान्य Gemini शेयर लिंक सेव करें")
            }
            return
        }
        if (manual) {
            cancelActiveSync(showFeedback = false)
        }
        activeSyncJob = viewModelScope.launch {
            _isSyncing.value = true
            _syncProgressLabel.value = "जुड़े हुए Gemini चैट से राजस्थान व राष्ट्रीय प्रश्न लाए जा रहे हैं..."
            try {
                val importedCount = syncFromGeminiShareInternal(shareUrl = shareUrl, showFeedback = manual)
                if (importedCount > 0) {
                    val today = SyncAndVersionEngine.todayDateIst()
                    val after7Pm = SyncAndVersionEngine.isAfterScheduledSyncTimeIst(CurrentAffairCategory.RAJASTHAN)
                    lastAutoGeminiShareSyncKey = "${today}_${if (after7Pm) "after7pm" else "before7pm"}_$shareUrl"
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                _isSyncing.value = false
                _syncProgressLabel.value = null
            }
        }
    }

    private suspend fun syncFromGeminiShareInternal(
        shareUrl: String,
        showFeedback: Boolean
    ): Int {
        return try {
            val rawText = GeminiShareSyncEngine.extractTextFromGeminiShareUrl(
                context = appContext,
                shareUrl = shareUrl,
                timeoutMs = 16_000L,
                allowWebViewFallback = showFeedback
            )
            if (rawText.isBlank()) return 0
            saveParsedGeminiChatText(
                rawText = rawText,
                sourceUrl = shareUrl,
                showFeedback = showFeedback
            )
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Gemini Share sync timed out for $shareUrl", e)
            if (showFeedback) {
                showToast("Gemini चैट लोड होने में समय समाप्त हो गया। कृपया पुनः प्रयास करें।")
            }
            0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gemini Share sync failed for $shareUrl", e)
            if (showFeedback) {
                showToast(e.message ?: "Gemini चैट से प्रश्न पढ़ने में समस्या आई")
            }
            0
        }
    }

    private suspend fun saveParsedGeminiChatText(
        rawText: String,
        sourceUrl: String,
        showFeedback: Boolean
    ): Int {
        val today = SyncAndVersionEngine.todayDateIst()
        val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
            rawText = rawText,
            fallbackDate = today
        )
        if (batches.isEmpty()) {
            if (showFeedback) {
                showToast("Gemini चैट में अभी प्रश्न-उत्तर नहीं मिले। नया शेयर लिंक या टेक्स्ट पेस्ट करें।")
            }
            return 0
        }

        var totalQuestions = 0
        var latestForActiveCategory: String? = null
        val savedCategoryLabels = mutableSetOf<String>()

        for (batch in batches) {
            val saveRes = repository.saveDailyRecord(
                date = batch.date,
                category = batch.category,
                videoId = "gemini_share_${batch.date}_${batch.category.wireValue}",
                videoUrl = sourceUrl,
                items = batch.items
            )
            if (saveRes.isSuccess) {
                totalQuestions += batch.items.size
                savedCategoryLabels.add(batch.category.labelHi)
                _discoveredClasses.value = _discoveredClasses.value - batch.category
                if (batch.category == _selectedCategory.value) {
                    if (latestForActiveCategory == null || batch.date > latestForActiveCategory) {
                        latestForActiveCategory = batch.date
                    }
                }
                val exportText = SyncAndVersionEngine.formatFullExport(batch.date, sourceUrl, batch.items)
                repository.addCopyHistory(
                    date = batch.date,
                    category = batch.category,
                    fullText = exportText
                )
            }
        }

        if (totalQuestions > 0) {
            val targetDate = latestForActiveCategory ?: batches.first().date
            selectDateAndFocusMonth(targetDate)
            _lastSyncSummary.value = SyncCheckSummary(
                category = _selectedCategory.value,
                targetDate = targetDate,
                checkedAtIstLabel = SyncAndVersionEngine.currentIstTimeLabel(),
                isAfterScheduledTimeIst = SyncAndVersionEngine.isAfterScheduledSyncTimeIst(CurrentAffairCategory.RAJASTHAN),
                skippedCount = 0,
                matchedCandidates = emptyList(),
                statusMessageHi = "Gemini चैट सिंक सफल: ${savedCategoryLabels.joinToString(" + ")} ($totalQuestions प्रश्न)"
            )
            if (showFeedback) {
                showToast("Gemini चैट से $totalQuestions प्रश्न (${savedCategoryLabels.joinToString(" + ")}) सेव हो गए")
            }
        }
        return totalQuestions
    }

    /**
     * Handles incoming Android Share (`ACTION_SEND` text/plain) directly from the Google Gemini app
     * or YouTube app so 1 tap imports either a Gemini share link, YouTube URL, or full Q&A text.
     */
    fun handleSharedIncomingText(sharedText: String) {
        val trimmed = sharedText.trim()
        if (trimmed.isBlank()) return
        _activeTab.value = BottomNavTab.HOME

        val geminiUrl = GeminiShareSyncEngine.extractGeminiShareUrl(trimmed)
        if (geminiUrl != null && trimmed.length <= 260) {
            saveGeminiShareUrl(geminiUrl)
            return
        }

        if (SyncAndVersionEngine.isYouTubeUrl(trimmed) && trimmed.length <= 260) {
            extractAndSaveFromYouTubeUrl(trimmed)
            return
        }

        // Direct Q&A text shared from the Gemini app -> parse & split Rajasthan + National immediately
        cancelActiveSync(showFeedback = false)
        activeSyncJob = viewModelScope.launch {
            _isSyncing.value = true
            _syncProgressLabel.value = "शेयर किए गए Gemini नोट्स सेव किए जा रहे हैं..."
            try {
                val count = saveParsedGeminiChatText(
                    rawText = trimmed,
                    sourceUrl = _geminiShareUrl.value.ifBlank { GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL },
                    showFeedback = true
                )
                if (count == 0) {
                    openPasteModal("")
                }
            } finally {
                _isSyncing.value = false
                _syncProgressLabel.value = null
            }
        }
    }

    fun closeUpdateModal() {
        _showUpdateModal.value = false
    }

    fun showToast(message: String) {
        _toastMessage.value = message
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun setBackgroundTheme(theme: AppBackgroundTheme) {
        _backgroundTheme.value = theme
        viewModelScope.launch {
            localPrefs.saveBackgroundTheme(theme)
        }
    }

    fun setFontSize(fontSize: AppFontSize) {
        _fontSize.value = fontSize
        viewModelScope.launch {
            localPrefs.saveFontSize(fontSize)
        }
    }

    fun cancelActiveSync(showFeedback: Boolean = true) {
        val hadActive = activeSyncJob?.isActive == true
        activeSyncJob?.cancel()
        activeSyncJob = null
        _isSyncing.value = false
        _syncProgressLabel.value = null
        if (hadActive && showFeedback) {
            showToast("सिंक रोका गया")
        }
    }

    /**
     * Automatically checks both daily schedules when the app opens or resumes:
     * - National & International (@utkarshclasses13): 8:00 AM IST (after 6:30 AM morning class)
     * - Rajasthan (@utkarshrajasthanexams): 7:00 PM IST (after evening class)
     * Strictly skips live/upcoming/marathon/Sunday classes, leaves holiday dates empty,
     * and processes at most 1 latest unsaved class per category with bounded timeouts so it
     * completes fast (~15-35s) instead of hanging.
     */
    fun runAutomaticScheduleSync() {
        if (activeSyncJob?.isActive == true) return
        activeSyncJob = viewModelScope.launch {
            try {
                val today = SyncAndVersionEngine.todayDateIst()
                val recent5Days = SyncAndVersionEngine.recentDatesIst(days = 5)

                // Step 1: Sync directly from the user's connected Gemini Share Chat (7:00 PM IST daily source)
                val shareUrl = _geminiShareUrl.value.trim()
                val after7Pm = SyncAndVersionEngine.isAfterScheduledSyncTimeIst(CurrentAffairCategory.RAJASTHAN)
                val shareSyncKey = "${today}_${if (after7Pm) "after7pm" else "before7pm"}_$shareUrl"
                if (GeminiShareSyncEngine.isGeminiShareUrl(shareUrl) && lastAutoGeminiShareSyncKey != shareSyncKey) {
                    _isSyncing.value = true
                    _syncProgressLabel.value = "Gemini शेयर चैट से आज के राजस्थान व राष्ट्रीय प्रश्न जांचे जा रहे हैं..."
                    val imported = syncFromGeminiShareInternal(shareUrl = shareUrl, showFeedback = false)
                    lastAutoGeminiShareSyncKey = shareSyncKey
                    if (imported > 0) {
                        showToast("Gemini चैट से $imported करंट अफेयर प्रश्न ऑटो-अपडेट हो गए")
                    }
                }

                val existingRecords = repository.observeDailyRecords().first()

                val currentCat = _selectedCategory.value
                val categoriesToCheck = listOf(currentCat) + CurrentAffairCategory.entries.filter { it != currentCat }

                for (category in categoriesToCheck) {
                    currentCoroutineContext().ensureActive()
                    val savedDatesForCategory = existingRecords
                        .filter {
                            it.categoryEnum() == category &&
                                it.items.isNotEmpty() &&
                                !CurrentAffairsAiService.containsPromoJunk(it.items)
                        }
                        .map { it.date }
                        .toSet()

                    val afterScheduled = SyncAndVersionEngine.isAfterScheduledSyncTimeIst(category)
                    val allowedDates = recent5Days.filter { date ->
                        if (date == today) afterScheduled else true
                    }.toSet()

                    if (allowedDates.isEmpty()) continue

                    val syncKey = "${today}_${category.wireValue}_${if (afterScheduled) "after" else "before"}"
                    if (syncKey in completedAutoSyncKeys && today in savedDatesForCategory) continue
                    if (syncKey in completedAutoSyncKeys && savedDatesForCategory.isNotEmpty()) continue

                    _isSyncing.value = true
                    _syncProgressLabel.value = "${category.channelHandle} से नियमित क्लास खोजी जा रही है..."

                    val discoveryResult = withTimeoutOrNull(20_000L) {
                        SyncAndVersionEngine.discoverCompletedDailyClasses(
                            category = category,
                            allowedDates = allowedDates,
                            maxWatchChecks = 8
                        )
                    } ?: (emptyList<com.example.data.VideoFeedCandidate>() to 0)
                    val (discovered, skipped) = discoveryResult

                    _lastSyncSummary.value = SyncCheckSummary(
                        category = category,
                        targetDate = today,
                        checkedAtIstLabel = SyncAndVersionEngine.currentIstTimeLabel(),
                        isAfterScheduledTimeIst = afterScheduled,
                        skippedCount = skipped,
                        matchedCandidates = discovered,
                        statusMessageHi = if (discovered.isNotEmpty()) {
                            "${category.channelHandle}: ${discovered.size} नियमित क्लास मिली ($skipped स्किप)"
                        } else {
                            "${category.channelHandle}: अभी कोई नई नियमित दैनिक क्लास नहीं मिली"
                        }
                    )

                    val latestUnsaved = discovered
                        .filter { it.publishedDateIst !in savedDatesForCategory }
                        .maxByOrNull { it.publishedDateIst }

                    if (latestUnsaved != null) {
                        _syncProgressLabel.value = "${category.labelHi} (${latestUnsaved.publishedDateIst}): YouTube लिंक सीधे Gemini में भेजा जा रहा है..."
                        val resultError = extractAndSaveInternal(
                            videoUrl = latestUnsaved.videoUrl,
                            date = latestUnsaved.publishedDateIst,
                            category = category,
                            showErrorToast = false,
                            videoTitleHint = latestUnsaved.title
                        )
                        if (resultError == null) {
                            _discoveredClasses.value = _discoveredClasses.value - category
                            completedAutoSyncKeys.add(syncKey)
                        } else {
                            _discoveredClasses.value = _discoveredClasses.value + (
                                category to DiscoveredClassInfo(
                                    date = latestUnsaved.publishedDateIst,
                                    category = category,
                                    title = latestUnsaved.title,
                                    videoUrl = latestUnsaved.videoUrl,
                                    errorMessage = resultError
                                )
                            )
                        }
                    } else {
                        completedAutoSyncKeys.add(syncKey)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Scheduled auto-sync timed out cleanly", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Scheduled auto-sync encountered an error", e)
            } finally {
                _isSyncing.value = false
                _syncProgressLabel.value = null
            }
        }
    }

    fun runDailySyncCheck(manual: Boolean) {
        if (manual) {
            cancelActiveSync(showFeedback = false)
        }
        val targetDate = _selectedDate.value
        val targetCategory = _selectedCategory.value
        activeSyncJob = viewModelScope.launch {
            if (manual) {
                _isSyncing.value = true
                _directExtractState.value = AiFormatState.Idle
                _syncProgressLabel.value = "${targetCategory.channelHandle} पर $targetDate की नियमित क्लास खोजी जा रही है..."
            }
            try {
                val recent5Days = SyncAndVersionEngine.recentDatesIst(days = 5)
                val searchDates = (recent5Days + targetDate).toSet()
                val discoveryResult = withTimeoutOrNull(20_000L) {
                    SyncAndVersionEngine.discoverCompletedDailyClasses(
                        category = targetCategory,
                        allowedDates = searchDates,
                        maxWatchChecks = 10
                    )
                } ?: (emptyList<com.example.data.VideoFeedCandidate>() to 0)
                val (discoveredAll, skipped) = discoveryResult

                val exactMatch = discoveredAll.firstOrNull { it.publishedDateIst == targetDate }
                val summary = SyncCheckSummary(
                    category = targetCategory,
                    targetDate = targetDate,
                    checkedAtIstLabel = SyncAndVersionEngine.currentIstTimeLabel(),
                    isAfterScheduledTimeIst = SyncAndVersionEngine.isAfterScheduledSyncTimeIst(targetCategory),
                    skippedCount = skipped,
                    matchedCandidates = if (exactMatch != null) listOf(exactMatch) else discoveredAll,
                    statusMessageHi = when {
                        exactMatch != null ->
                            "${targetCategory.channelHandle}: $targetDate की नियमित क्लास मिली ($skipped स्किप)"
                        discoveredAll.isNotEmpty() ->
                            "$targetDate को कोई नियमित क्लास नहीं मिली (${discoveredAll.first().publishedDateIst} की क्लास उपलब्ध)"
                        else ->
                            "$targetDate को कोई नियमित दैनिक करंट अफेयर क्लास नहीं मिली — तारीख खाली रखी गई है"
                    }
                )
                _lastSyncSummary.value = summary

                if (manual) {
                    val existingRecords = repository.observeDailyRecords().first()
                    val savedDates = existingRecords
                        .filter {
                            it.categoryEnum() == targetCategory &&
                                it.items.isNotEmpty() &&
                                !CurrentAffairsAiService.containsPromoJunk(it.items)
                        }
                        .map { it.date }
                        .toSet()

                    if (exactMatch != null && targetDate !in savedDates) {
                        _syncProgressLabel.value = "क्लास मिली — YouTube लिंक सीधे Gemini में भेजा जा रहा है..."
                        val err = extractAndSaveInternal(
                            videoUrl = exactMatch.videoUrl,
                            date = targetDate,
                            category = targetCategory,
                            showErrorToast = true,
                            videoTitleHint = exactMatch.title
                        )
                        if (err == null) {
                            _discoveredClasses.value = _discoveredClasses.value - targetCategory
                            showToast("${targetCategory.labelHi} ($targetDate) सिंक होकर सेव हो गया")
                        } else {
                            _discoveredClasses.value = _discoveredClasses.value + (
                                targetCategory to DiscoveredClassInfo(
                                    date = targetDate,
                                    category = targetCategory,
                                    title = exactMatch.title,
                                    videoUrl = exactMatch.videoUrl,
                                    errorMessage = err
                                )
                            )
                            showToast(err)
                        }
                    } else if (targetDate in savedDates) {
                        showToast("$targetDate का डेटा पहले से उपलब्ध है")
                    } else {
                        val latestRecent = discoveredAll
                            .filter { it.publishedDateIst !in savedDates }
                            .maxByOrNull { it.publishedDateIst }
                        if (latestRecent != null) {
                            _syncProgressLabel.value = "${latestRecent.publishedDateIst} की क्लास सीधे Gemini में भेजी जा रही है..."
                            val err = extractAndSaveInternal(
                                videoUrl = latestRecent.videoUrl,
                                date = latestRecent.publishedDateIst,
                                category = targetCategory,
                                showErrorToast = false,
                                videoTitleHint = latestRecent.title
                            )
                            if (err == null) {
                                _discoveredClasses.value = _discoveredClasses.value - targetCategory
                                showToast("${latestRecent.publishedDateIst} की क्लास सेव हुई ($targetDate खाली है)")
                            } else {
                                _discoveredClasses.value = _discoveredClasses.value + (
                                    targetCategory to DiscoveredClassInfo(
                                        date = latestRecent.publishedDateIst,
                                        category = targetCategory,
                                        title = latestRecent.title,
                                        videoUrl = latestRecent.videoUrl,
                                        errorMessage = err
                                    )
                                )
                                showToast(err)
                            }
                        } else {
                            showToast(summary.statusMessageHi)
                        }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                if (manual) {
                    showToast("सिंक जांच में समय समाप्त हो गया। कृपया पुनः प्रयास करें।")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Daily sync check failed safely", e)
                if (manual) {
                    showToast("सिंक जांच में त्रुटि आई, कृपया पुनः प्रयास करें")
                }
            } finally {
                _isSyncing.value = false
                _syncProgressLabel.value = null
            }
        }
    }

    /**
     * Passes the normalized YouTube link DIRECTLY to Google Gemini (no YouTube transcript fetching)
     * and saves the generated 4-line Hindi Q&As straight into the app.
     * Returns null on success, or a user-facing Hindi error message on failure.
     */
    private suspend fun extractAndSaveInternal(
        videoUrl: String,
        date: String,
        category: CurrentAffairCategory,
        showErrorToast: Boolean,
        videoTitleHint: String = ""
    ): String? {
        return try {
            val videoId = SyncAndVersionEngine.extractYouTubeVideoId(videoUrl)
            val watchUrl = SyncAndVersionEngine.normalizeYouTubeWatchUrl(videoUrl)
            val directContext = YouTubeVideoContext(
                videoId = videoId.ifBlank { videoUrl.take(64) },
                watchUrl = watchUrl,
                originalUrl = videoUrl,
                title = videoTitleHint
            )
            val parsedItems = aiService.extractFourLineNotesFromYouTube(
                videoContext = directContext,
                date = date,
                category = category,
                optionalUserApiKey = _customGeminiApiKey.value,
                onProgress = { stepMsg ->
                    _syncProgressLabel.value = "${category.labelHi} ($date): $stepMsg"
                }
            )
            if (parsedItems.isEmpty()) {
                val msg = "इस YouTube वीडियो से कोई प्रश्न प्राप्त नहीं हुआ।"
                if (showErrorToast) {
                    _directExtractState.value = AiFormatState.Error(msg)
                }
                return msg
            }
            val saveRes = repository.saveDailyRecord(
                date = date,
                category = category,
                videoId = directContext.videoId,
                videoUrl = watchUrl,
                items = parsedItems
            )
            if (saveRes.isSuccess) {
                val exportText = SyncAndVersionEngine.formatFullExport(date, videoUrl, parsedItems)
                repository.addCopyHistory(
                    date = date,
                    category = category,
                    fullText = exportText
                )
                _directExtractState.value = AiFormatState.Idle
                null
            } else {
                val msg = "डेटा सेव करने में त्रुटि हुई।"
                if (showErrorToast) {
                    _directExtractState.value = AiFormatState.Error(msg)
                }
                msg
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "Auto extraction timed out for $videoUrl", e)
            val friendly = CurrentAffairsAiService.toFriendlyHindiError(e)
            if (showErrorToast) {
                _directExtractState.value = AiFormatState.Error(friendly)
            }
            friendly
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Auto extraction failed for $videoUrl", e)
            val friendly = CurrentAffairsAiService.toFriendlyHindiError(e)
            if (showErrorToast) {
                _directExtractState.value = AiFormatState.Error(friendly)
            }
            friendly
        }
    }

    fun saveManualEntry(videoUrl: String, rawNotesText: String) {
        val trimmedUrl = videoUrl.trim()
        val trimmedNotes = rawNotesText.trim()
        if (trimmedUrl.isBlank() || trimmedNotes.isBlank()) {
            showToast("कृपया लिंक और प्रश्न विवरण भरें")
            return
        }
        val items = SyncAndVersionEngine.parseFourLineBlocks(trimmedNotes)
        if (items.isEmpty()) {
            showToast("कृपया कम से कम 1 प्रश्न दर्ज करें")
            return
        }
        val date = _selectedDate.value
        val category = _selectedCategory.value
        val videoId = SyncAndVersionEngine.extractYouTubeVideoId(trimmedUrl)
            .ifBlank { trimmedUrl.take(64) }

        viewModelScope.launch {
            val res = repository.saveDailyRecord(
                date = date,
                category = category,
                videoId = videoId,
                videoUrl = trimmedUrl,
                items = items
            )
            if (res.isSuccess) {
                repository.addCopyHistory(
                    date = date,
                    category = category,
                    fullText = "$trimmedUrl\n\n$trimmedNotes"
                )
                _showPasteModal.value = false
                showToast("डेटा कॉपी करके तारीख में सेव किया गया")
            } else {
                showToast("सेव करने में त्रुटि हुई, पुनः प्रयास करें")
            }
        }
    }

    fun togglePin(item: QaItem, date: String, category: CurrentAffairCategory, videoUrl: String) {
        val currentPins = (pinnedItemsState.value as? DataUiState.Success)?.data.orEmpty()
        val existing = currentPins.firstOrNull { it.itemId == item.id || it.id == item.id }
        viewModelScope.launch {
            if (existing != null) {
                val res = repository.unpinItem(existing.id)
                if (res.isSuccess) showToast("महत्वपूर्ण संग्रह से हटाया गया")
            } else {
                val res = repository.pinItem(item, date, category, videoUrl)
                if (res.isSuccess) showToast("पिन किया गया (5-दिन डिलीट से सुरक्षित)")
            }
        }
    }

    fun unpinById(pinDocId: String) {
        viewModelScope.launch {
            val res = repository.unpinItem(pinDocId)
            if (res.isSuccess) showToast("महत्वपूर्ण संग्रह से हटाया गया")
        }
    }

    fun logCopyAction(
        text: String,
        date: String,
        category: CurrentAffairCategory,
        toastMsg: String
    ) {
        showToast(toastMsg)
        viewModelScope.launch {
            repository.addCopyHistory(
                date = date,
                category = category,
                fullText = text
            )
        }
    }

    fun formatRawNotesWithGemini(rawInput: String) {
        if (rawInput.isBlank()) {
            _aiFormatState.value = AiFormatState.Error("कृपया पहले कच्चे नोट्स, समाचार या विषय लिखें।")
            return
        }
        viewModelScope.launch {
            _aiFormatState.value = AiFormatState.Loading
            try {
                val parsedItems = aiService.formatNotesToFourLinePattern(
                    rawInput = rawInput,
                    date = _selectedDate.value,
                    category = _selectedCategory.value,
                    optionalUserApiKey = _customGeminiApiKey.value
                )
                if (parsedItems.isEmpty()) {
                    _aiFormatState.value = AiFormatState.Error("कोई वैध प्रश्न नहीं बन सका। थोड़ा और विवरण दें।")
                } else {
                    val formatted = SyncAndVersionEngine.formatPatternText(parsedItems)
                    _aiFormatState.value = AiFormatState.Success(formatted, parsedItems.size)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Gemini 4-line formatting timed out", e)
                _aiFormatState.value = AiFormatState.Error("समय समाप्त हो गया। कृपया पुनः प्रयास करें।")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini 4-line formatting failed", e)
                _aiFormatState.value = AiFormatState.Error(
                    e.localizedMessage ?: "Gemini नोट्स बनाने में त्रुटि आई।"
                )
            }
        }
    }

    fun extractNotesFromYouTubeInModal(videoUrl: String) {
        val trimmedUrl = videoUrl.trim()
        if (!SyncAndVersionEngine.isYouTubeUrl(trimmedUrl)) {
            _aiFormatState.value = AiFormatState.Error("कृपया सही YouTube वीडियो लिंक पेस्ट करें।")
            return
        }
        val date = _selectedDate.value
        val category = _selectedCategory.value
        viewModelScope.launch {
            _aiFormatState.value = AiFormatState.Loading
            try {
                val videoId = SyncAndVersionEngine.extractYouTubeVideoId(trimmedUrl)
                val watchUrl = SyncAndVersionEngine.normalizeYouTubeWatchUrl(trimmedUrl)
                val directContext = YouTubeVideoContext(
                    videoId = videoId.ifBlank { trimmedUrl.take(64) },
                    watchUrl = watchUrl,
                    originalUrl = trimmedUrl
                )
                val parsedItems = aiService.extractFourLineNotesFromYouTube(
                    videoContext = directContext,
                    date = date,
                    category = category,
                    optionalUserApiKey = _customGeminiApiKey.value
                )
                if (parsedItems.isEmpty()) {
                    _aiFormatState.value = AiFormatState.Error(
                        "इस वीडियो से प्रश्न नहीं निकाले जा सके। आप कच्चे नोट्स पेस्ट करके भी Gemini 4-लाइन बना सकते हैं।"
                    )
                } else {
                    val formatted = SyncAndVersionEngine.formatPatternText(parsedItems)
                    // Paste directly into the app record so user gets immediate access too
                    val saveRes = repository.saveDailyRecord(
                        date = date,
                        category = category,
                        videoId = directContext.videoId,
                        videoUrl = watchUrl,
                        items = parsedItems
                    )
                    if (saveRes.isSuccess) {
                        val exportText = SyncAndVersionEngine.formatFullExport(date, watchUrl, parsedItems)
                        repository.addCopyHistory(date = date, category = category, fullText = exportText)
                        _showPasteModal.value = false
                        _aiFormatState.value = AiFormatState.Idle
                        showToast("Gemini ने ${parsedItems.size} प्रश्न निकालकर सीधे ऐप में सेव कर दिए")
                    } else {
                        _aiFormatState.value = AiFormatState.Success(formatted, parsedItems.size)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.e(TAG, "YouTube Gemini extraction timed out", e)
                _aiFormatState.value = AiFormatState.Error("वीडियो विश्लेषण का समय समाप्त हो गया। पुनः प्रयास करें।")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "YouTube Gemini extraction failed", e)
                _aiFormatState.value = AiFormatState.Error(
                    CurrentAffairsAiService.toFriendlyHindiError(e)
                )
            }
        }
    }

    fun extractAndSaveFromYouTubeUrl(videoUrl: String, targetDateOverride: String? = null) {
        val trimmedUrl = videoUrl.trim()
        if (!SyncAndVersionEngine.isYouTubeUrl(trimmedUrl)) {
            showToast("कृपया सही YouTube लिंक दर्ज करें")
            return
        }
        cancelActiveSync(showFeedback = false)
        val date = targetDateOverride?.takeIf { it.isNotBlank() } ?: _selectedDate.value
        val category = _selectedCategory.value
        val titleHint = _discoveredClasses.value[category]?.title.orEmpty()
        viewModelScope.launch {
            _directExtractState.value = AiFormatState.Loading
            val err = extractAndSaveInternal(
                videoUrl = trimmedUrl,
                date = date,
                category = category,
                showErrorToast = true,
                videoTitleHint = titleHint
            )
            if (err == null) {
                _discoveredClasses.value = _discoveredClasses.value - category
                selectDateAndFocusMonth(date)
                showToast("YouTube क्लास के प्रश्न और लिंक ($date) सेव हो गए")
            } else {
                val prev = _discoveredClasses.value[category]
                if (prev != null) {
                    _discoveredClasses.value = _discoveredClasses.value + (
                        category to prev.copy(errorMessage = err)
                    )
                }
                showToast(err)
            }
        }
    }

    fun reExtractRecord(record: DailyRecord) {
        val url = record.videoUrl.trim()
        if (GeminiShareSyncEngine.isGeminiShareUrl(url)) {
            syncFromGeminiShareLink(manual = true)
            return
        }
        if (!SyncAndVersionEngine.isYouTubeUrl(url)) {
            showToast("इस तारीख में मान्य YouTube या Gemini लिंक नहीं है")
            return
        }
        cancelActiveSync(showFeedback = false)
        val category = record.categoryEnum()
        activeSyncJob = viewModelScope.launch {
            _isSyncing.value = true
            _directExtractState.value = AiFormatState.Loading
            _syncProgressLabel.value = "${category.labelHi} (${record.date}): नए करंट अफेयर्स प्रश्न निकाले जा रहे हैं..."
            try {
                val err = extractAndSaveInternal(
                    videoUrl = url,
                    date = record.date,
                    category = category,
                    showErrorToast = true
                )
                if (err == null) {
                    showToast("${record.date} के प्रश्न अपडेट हो गए")
                } else {
                    showToast(err)
                }
            } finally {
                _isSyncing.value = false
                _syncProgressLabel.value = null
            }
        }
    }

    fun clearAiFormatState() {
        _aiFormatState.value = AiFormatState.Idle
    }

    fun generateQuickRevisionWithGemini(record: DailyRecord) {
        if (record.items.isEmpty()) return
        viewModelScope.launch {
            _aiRevisionState.value = AiRevisionState.Loading
            try {
                val fullText = aiService.streamQuickRevision(
                    date = record.date,
                    category = record.categoryEnum(),
                    items = record.items,
                    onChunk = { partial ->
                        _aiRevisionState.value = AiRevisionState.Streaming(partial)
                    }
                )
                if (fullText.isNotBlank()) {
                    _aiRevisionState.value = AiRevisionState.Success(fullText)
                } else {
                    _aiRevisionState.value = AiRevisionState.Error("खाली उत्तर प्राप्त हुआ।")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Gemini revision timed out", e)
                _aiRevisionState.value = AiRevisionState.Error("रिविजन तैयार करने में समय समाप्त हो गया।")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini revision failed", e)
                _aiRevisionState.value = AiRevisionState.Error(
                    e.localizedMessage ?: "रिविजन तैयार नहीं हो सका।"
                )
            }
        }
    }

    fun dismissRevisionCard() {
        _aiRevisionState.value = AiRevisionState.Idle
    }
}

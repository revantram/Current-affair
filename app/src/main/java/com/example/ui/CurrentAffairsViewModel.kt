package com.example.ui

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
import com.example.data.LocalPreferencesStore
import com.example.data.PinnedItem
import com.example.data.QaItem
import com.example.data.SeedData
import com.example.data.SyncAndVersionEngine
import com.example.data.SyncCheckSummary
import com.example.data.VersionConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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

class CurrentAffairsViewModel(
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

    val appVersionConfig: VersionConfig = versionConfig

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _lastSyncSummary = MutableStateFlow<SyncCheckSummary?>(null)
    val lastSyncSummary: StateFlow<SyncCheckSummary?> = _lastSyncSummary.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _syncProgressLabel = MutableStateFlow<String?>(null)
    val syncProgressLabel: StateFlow<String?> = _syncProgressLabel.asStateFlow()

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
    private val attemptedAutoSyncKeys = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            localPrefs.backgroundTheme.collect { _backgroundTheme.value = it }
        }
        viewModelScope.launch {
            localPrefs.fontSize.collect { _fontSize.value = it }
        }
        viewModelScope.launch {
            repository.seedInitial10DecIfMissing()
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
        if (versionConfig.latestVersion != versionConfig.currentVersion) {
            _showUpdateModal.value = true
        } else {
            showToast("आपका ऐप नवीनतम वर्ज़न (v${versionConfig.currentVersion}) पर है")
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

    /**
     * Automatically checks both daily schedules when the app opens or resumes:
     * - National & International (@utkarshclasses13): 8:00 AM IST (after 6:30 AM morning class)
     * - Rajasthan (@utkarshrajasthanexams): 7:00 PM IST (after evening class)
     * Strictly skips live/upcoming/marathon/Sunday classes and leaves holidays empty.
     */
    fun runAutomaticScheduleSync() {
        viewModelScope.launch {
            try {
                val today = SyncAndVersionEngine.todayDateIst()
                val existingRecords = repository.observeDailyRecords().first()

                val categoriesToCheck = listOf(
                    CurrentAffairCategory.NATIONAL_INTERNATIONAL,
                    CurrentAffairCategory.RAJASTHAN
                )

                for (category in categoriesToCheck) {
                    val key = "${today}_${category.wireValue}"
                    if (key in attemptedAutoSyncKeys) continue
                    val alreadySaved = existingRecords.any {
                        it.date == today && it.categoryEnum() == category && it.items.isNotEmpty()
                    }
                    if (alreadySaved) {
                        attemptedAutoSyncKeys.add(key)
                        continue
                    }
                    if (!SyncAndVersionEngine.isAfterScheduledSyncTimeIst(category)) {
                        continue
                    }

                    attemptedAutoSyncKeys.add(key)
                    _isSyncing.value = true
                    _syncProgressLabel.value = "${category.channelHandle} से आज ($today) की क्लास खोजी जा रही है..."

                    val summary = SyncAndVersionEngine.runSmartDailySyncCheck(
                        targetDate = today,
                        category = category,
                        manual = false
                    )
                    _lastSyncSummary.value = summary

                    val matched = summary.matchedCandidates.firstOrNull()
                    if (matched != null) {
                        _syncProgressLabel.value = "${category.labelHi}: Gemini 4-लाइन नोट्स तैयार कर रहा है..."
                        extractAndSaveInternal(
                            videoUrl = matched.videoUrl,
                            date = today,
                            category = category,
                            showErrorToast = false
                        )
                    }
                }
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
        viewModelScope.launch {
            val targetDate = _selectedDate.value
            val targetCategory = _selectedCategory.value
            if (manual) {
                _isSyncing.value = true
                _syncProgressLabel.value = "${targetCategory.channelHandle} पर $targetDate की नियमित क्लास खोजी जा रही है..."
            }
            try {
                val summary = SyncAndVersionEngine.runSmartDailySyncCheck(
                    targetDate = targetDate,
                    category = targetCategory,
                    manual = manual
                )
                _lastSyncSummary.value = summary

                if (manual) {
                    val existingRecords = (dailyRecordsState.value as? DataUiState.Success)?.data.orEmpty()
                    val alreadyHasRecord = existingRecords.any {
                        it.date == targetDate && it.categoryEnum() == targetCategory && it.items.isNotEmpty()
                    }
                    val matchedCandidate = summary.matchedCandidates.firstOrNull()

                    if (!alreadyHasRecord && matchedCandidate != null) {
                        _syncProgressLabel.value = "क्लास मिली — Gemini 4-लाइन नोट्स बना रहा है..."
                        val saved = extractAndSaveInternal(
                            videoUrl = matchedCandidate.videoUrl,
                            date = targetDate,
                            category = targetCategory,
                            showErrorToast = true
                        )
                        if (saved) {
                            showToast("${targetCategory.labelHi} ($targetDate) सिंक होकर सेव हो गया")
                        }
                    } else if (alreadyHasRecord) {
                        showToast("$targetDate का डेटा पहले से उपलब्ध है")
                    } else {
                        // Strict Same-Date Rule: Never copy another day's class or marathon class
                        showToast(summary.statusMessageHi)
                    }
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

    private suspend fun extractAndSaveInternal(
        videoUrl: String,
        date: String,
        category: CurrentAffairCategory,
        showErrorToast: Boolean
    ): Boolean {
        return try {
            val videoContext = SyncAndVersionEngine.fetchYouTubeVideoContext(videoUrl)
            val parsedItems = aiService.extractFourLineNotesFromYouTube(
                videoContext = videoContext,
                date = date,
                category = category
            )
            if (parsedItems.isEmpty()) {
                if (showErrorToast) {
                    _directExtractState.value = AiFormatState.Error(
                        "इस YouTube वीडियो से कोई प्रश्न प्राप्त नहीं हुआ।"
                    )
                }
                return false
            }
            val saveRes = repository.saveDailyRecord(
                date = date,
                category = category,
                videoId = videoContext.videoId,
                videoUrl = videoUrl,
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
                true
            } else {
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Auto extraction failed for $videoUrl", e)
            if (showErrorToast) {
                _directExtractState.value = AiFormatState.Error(
                    e.localizedMessage ?: "YouTube वीडियो से प्रश्न निकालने में त्रुटि आई।"
                )
            }
            false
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
                    category = _selectedCategory.value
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
                val videoContext = SyncAndVersionEngine.fetchYouTubeVideoContext(trimmedUrl)
                val parsedItems = aiService.extractFourLineNotesFromYouTube(
                    videoContext = videoContext,
                    date = date,
                    category = category
                )
                if (parsedItems.isEmpty()) {
                    _aiFormatState.value = AiFormatState.Error(
                        "इस वीडियो से प्रश्न नहीं निकाले जा सके। आप कच्चे नोट्स पेस्ट करके भी Gemini 4-लाइन बना सकते हैं।"
                    )
                } else {
                    val formatted = SyncAndVersionEngine.formatPatternText(parsedItems)
                    _aiFormatState.value = AiFormatState.Success(formatted, parsedItems.size)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "YouTube Gemini extraction timed out", e)
                _aiFormatState.value = AiFormatState.Error("वीडियो विश्लेषण का समय समाप्त हो गया। पुनः प्रयास करें।")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "YouTube Gemini extraction failed", e)
                _aiFormatState.value = AiFormatState.Error(
                    e.localizedMessage ?: "YouTube वीडियो से प्रश्न निकालने में त्रुटि आई।"
                )
            }
        }
    }

    fun extractAndSaveFromYouTubeUrl(videoUrl: String) {
        val trimmedUrl = videoUrl.trim()
        if (!SyncAndVersionEngine.isYouTubeUrl(trimmedUrl)) {
            showToast("कृपया सही YouTube लिंक दर्ज करें")
            return
        }
        val date = _selectedDate.value
        val category = _selectedCategory.value
        viewModelScope.launch {
            _directExtractState.value = AiFormatState.Loading
            val ok = extractAndSaveInternal(
                videoUrl = trimmedUrl,
                date = date,
                category = category,
                showErrorToast = true
            )
            if (ok) {
                showToast("YouTube क्लास के प्रश्न और लिंक सेव हो गए")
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

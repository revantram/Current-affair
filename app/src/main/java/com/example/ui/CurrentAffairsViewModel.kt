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
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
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
    private val versionConfig: VersionConfig,
    private val currentUserId: String
) : ViewModel() {

    private val _activeTab = MutableStateFlow(BottomNavTab.HOME)
    val activeTab: StateFlow<BottomNavTab> = _activeTab.asStateFlow()

    private val _selectedCategory = MutableStateFlow(CurrentAffairCategory.RAJASTHAN)
    val selectedCategory: StateFlow<CurrentAffairCategory> = _selectedCategory.asStateFlow()

    private val _selectedDate = MutableStateFlow(SeedData.SEED_DATE)
    val selectedDate: StateFlow<String> = _selectedDate.asStateFlow()

    private val _calYear = MutableStateFlow(2026)
    val calYear: StateFlow<Int> = _calYear.asStateFlow()

    // 1-indexed month (12 = December)
    private val _calMonth = MutableStateFlow(12)
    val calMonth: StateFlow<Int> = _calMonth.asStateFlow()

    private val _backgroundTheme = MutableStateFlow(AppBackgroundTheme.OLED)
    val backgroundTheme: StateFlow<AppBackgroundTheme> = _backgroundTheme.asStateFlow()

    private val _fontSize = MutableStateFlow(AppFontSize.MEDIUM)
    val fontSize: StateFlow<AppFontSize> = _fontSize.asStateFlow()

    private val _showPasteModal = MutableStateFlow(false)
    val showPasteModal: StateFlow<Boolean> = _showPasteModal.asStateFlow()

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

    private val _aiFormatState = MutableStateFlow<AiFormatState>(AiFormatState.Idle)
    val aiFormatState: StateFlow<AiFormatState> = _aiFormatState.asStateFlow()

    private val _aiRevisionState = MutableStateFlow<AiRevisionState>(AiRevisionState.Idle)
    val aiRevisionState: StateFlow<AiRevisionState> = _aiRevisionState.asStateFlow()

    val dailyRecordsState: StateFlow<DataUiState<List<DailyRecord>>> =
        repository.observeDailyRecords(currentUserId)
            .map<List<DailyRecord>, DataUiState<List<DailyRecord>>> { records ->
                cleanupExpiredRecordsAsync(records)
                DataUiState.Success(records)
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing daily records", rootError)
                emit(DataUiState.Error(rootError.message ?: "डेटा लोड करने में समस्या आई"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = DataUiState.Loading
            )

    val pinnedItemsState: StateFlow<DataUiState<List<PinnedItem>>> =
        repository.observePinnedItems(currentUserId)
            .map<List<PinnedItem>, DataUiState<List<PinnedItem>>> { DataUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing pinned items", rootError)
                emit(DataUiState.Error(rootError.message ?: "पिन संग्रह लोड नहीं हो सका"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = DataUiState.Loading
            )

    val copyHistoryState: StateFlow<DataUiState<List<CopyHistoryEntry>>> =
        repository.observeCopyHistory(currentUserId)
            .map<List<CopyHistoryEntry>, DataUiState<List<CopyHistoryEntry>>> { entries ->
                cleanupExpiredHistoryAsync(entries)
                DataUiState.Success(entries)
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing copy history", rootError)
                emit(DataUiState.Error(rootError.message ?: "हिस्ट्री लोड नहीं हो सकी"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = DataUiState.Loading
            )

    private var cleanedIds = mutableSetOf<String>()

    init {
        // Observe local theme/font preferences immediately
        viewModelScope.launch {
            localPrefs.backgroundTheme.collect { _backgroundTheme.value = it }
        }
        viewModelScope.launch {
            localPrefs.fontSize.collect { _fontSize.value = it }
        }
        // Sync cloud preferences
        viewModelScope.launch {
            repository.observePreferences(currentUserId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Error observing preferences", firestoreError ?: error)
                }
                .collect { prefs ->
                    if (prefs != null) {
                        val theme = prefs.themeEnum()
                        val font = prefs.fontEnum()
                        _backgroundTheme.value = theme
                        _fontSize.value = font
                        localPrefs.saveBackgroundTheme(theme)
                        localPrefs.saveFontSize(font)
                    }
                }
        }
        // Seed initial 10 December 2026 Rajasthan Current Affairs class if missing
        viewModelScope.launch {
            repository.seedInitial10DecIfMissing(currentUserId)
        }
        // Run background 7:00 PM IST daily sync check if past 7 PM
        runDailySyncCheck(manual = false)
    }

    private fun cleanupExpiredRecordsAsync(records: List<DailyRecord>) {
        val now = System.currentTimeMillis()
        val expired = records.filter { rec ->
            val createdMs = rec.createdAt?.toDate()?.time
            createdMs != null && (now - createdMs > FIVE_DAYS_MILLIS) && rec.id !in cleanedIds
        }
        if (expired.isNotEmpty()) {
            viewModelScope.launch {
                expired.forEach { rec ->
                    cleanedIds.add(rec.id)
                    repository.deleteDailyRecord(currentUserId, rec.id)
                }
            }
        }
    }

    private fun cleanupExpiredHistoryAsync(entries: List<CopyHistoryEntry>) {
        val now = System.currentTimeMillis()
        val expired = entries.filter { item ->
            val createdMs = item.createdAt?.toDate()?.time
            createdMs != null && (now - createdMs > FIVE_DAYS_MILLIS) && item.id !in cleanedIds
        }
        if (expired.isNotEmpty()) {
            viewModelScope.launch {
                expired.forEach { entry ->
                    cleanedIds.add(entry.id)
                    repository.deleteCopyHistory(currentUserId, entry.id)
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
    }

    fun selectDate(dateStr: String) {
        _selectedDate.value = dateStr
        _aiRevisionState.value = AiRevisionState.Idle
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

    fun openPasteModal() {
        _aiFormatState.value = AiFormatState.Idle
        _showPasteModal.value = true
    }

    fun closePasteModal() {
        _showPasteModal.value = false
    }

    fun openUpdateModal() {
        _showUpdateModal.value = true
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
            repository.savePreferences(
                userId = currentUserId,
                backgroundTheme = theme,
                fontSize = _fontSize.value
            )
        }
    }

    fun setFontSize(fontSize: AppFontSize) {
        _fontSize.value = fontSize
        viewModelScope.launch {
            localPrefs.saveFontSize(fontSize)
            repository.savePreferences(
                userId = currentUserId,
                backgroundTheme = _backgroundTheme.value,
                fontSize = fontSize
            )
        }
    }

    fun runDailySyncCheck(manual: Boolean) {
        viewModelScope.launch {
            if (manual) _isSyncing.value = true
            try {
                val summary = SyncAndVersionEngine.runSmartDailySyncCheck(
                    targetDate = _selectedDate.value,
                    manual = manual
                )
                _lastSyncSummary.value = summary
                if (manual) {
                    showToast(summary.statusMessageHi)
                }
            } finally {
                _isSyncing.value = false
            }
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

        viewModelScope.launch {
            val res = repository.saveDailyRecord(
                userId = currentUserId,
                date = date,
                category = category,
                videoId = videoId,
                videoUrl = trimmedUrl,
                items = items
            )
            if (res.isSuccess) {
                repository.addCopyHistory(
                    userId = currentUserId,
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
                val res = repository.unpinItem(currentUserId, existing.id)
                if (res.isSuccess) showToast("महत्वपूर्ण संग्रह से हटाया गया")
            } else {
                val res = repository.pinItem(currentUserId, item, date, category, videoUrl)
                if (res.isSuccess) showToast("पिन किया गया (5-दिन डिलीट से सुरक्षित)")
            }
        }
    }

    fun unpinById(pinDocId: String) {
        viewModelScope.launch {
            val res = repository.unpinItem(currentUserId, pinDocId)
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
                userId = currentUserId,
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

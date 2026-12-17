package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppBackgroundTheme
import com.example.data.AppFontSize
import com.example.data.AutoSyncCategoryResult
import com.example.data.CopyHistoryEntry
import com.example.data.CurrentAffairCategory
import com.example.data.CurrentAffairsAiEngine
import com.example.data.CurrentAffairsRepository
import com.example.data.DailyGeminiSyncJobService
import com.example.data.DailyRecord
import com.example.data.FIVE_DAYS_MILLIS
import com.example.data.GeminiFetchResult
import com.example.data.GeminiShareSyncEngine
import com.example.data.LocalPreferencesStore
import com.example.data.PinnedItem
import com.example.data.QaItem
import com.example.data.SyncAndVersionEngine
import com.example.data.SyncCheckSummary
import com.example.data.VersionConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

private const val TAG = "CurrentAffairsVM"
private const val DEFAULT_GITHUB_REPO = "revantram/Current-affair"

enum class BottomNavTab { HOME, SETTINGS }

enum class SharePlatformTarget(val wireValue: String, val labelHi: String) {
    IOS("ios", "iOS / iPhone"),
    ANDROID("android", "Android APK")
}

data class GeneratedAppShareLink(
    val target: SharePlatformTarget,
    val primaryUrl: String,
    val fallbackUrl: String,
    val shareMessage: String,
    val versionLabel: String,
    val generatedAtLabel: String,
    val includesTodayDigest: Boolean,
    val isPrimaryUrlLive: Boolean = true,
    val pagesSetupUrl: String = ""
)

sealed interface DataUiState<out T> {
    data object Loading : DataUiState<Nothing>
    data class Success<T>(val data: T) : DataUiState<T>
    data class Error(val message: String) : DataUiState<Nothing>
}

sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState
    data class Downloading(
        val progress: Float,
        val percent: Int,
        val sizeLabel: String
    ) : UpdateDownloadState
    data class ReadyToInstall(
        val fileUri: Uri?,
        val fileName: String
    ) : UpdateDownloadState
    data class Failed(val reasonHi: String) : UpdateDownloadState
}

class CurrentAffairsViewModel(
    private val appContext: Context,
    private val repository: CurrentAffairsRepository,
    private val localPrefs: LocalPreferencesStore,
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

    private val _showLiveGeminiBrowser = MutableStateFlow(false)
    val showLiveGeminiBrowser: StateFlow<Boolean> = _showLiveGeminiBrowser.asStateFlow()

    private val _interactiveImportHint = MutableStateFlow<String?>(null)
    val interactiveImportHint: StateFlow<String?> = _interactiveImportHint.asStateFlow()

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

    private val _updateDownloadState = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val updateDownloadState: StateFlow<UpdateDownloadState> = _updateDownloadState.asStateFlow()

    private val _githubRepo = MutableStateFlow(versionConfig.githubRepo.ifBlank { DEFAULT_GITHUB_REPO })
    val githubRepo: StateFlow<String> = _githubRepo.asStateFlow()

    private val _geminiShareUrl = MutableStateFlow(GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL)
    val geminiShareUrl: StateFlow<String> = _geminiShareUrl.asStateFlow()

    private val _customIosShareUrl = MutableStateFlow("")
    val customIosShareUrl: StateFlow<String> = _customIosShareUrl.asStateFlow()

    private val _showAppShareDialog = MutableStateFlow(false)
    val showAppShareDialog: StateFlow<Boolean> = _showAppShareDialog.asStateFlow()

    private val _shareTarget = MutableStateFlow(SharePlatformTarget.IOS)
    val shareTarget: StateFlow<SharePlatformTarget> = _shareTarget.asStateFlow()

    private val _includeTodayQaInShare = MutableStateFlow(true)
    val includeTodayQaInShare: StateFlow<Boolean> = _includeTodayQaInShare.asStateFlow()

    private val _isGeneratingShareLink = MutableStateFlow(false)
    val isGeneratingShareLink: StateFlow<Boolean> = _isGeneratingShareLink.asStateFlow()

    private val _generatedShareLink = MutableStateFlow<GeneratedAppShareLink?>(null)
    val generatedShareLink: StateFlow<GeneratedAppShareLink?> = _generatedShareLink.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _lastSyncSummary = MutableStateFlow<SyncCheckSummary?>(null)
    val lastSyncSummary: StateFlow<SyncCheckSummary?> = _lastSyncSummary.asStateFlow()

    private val _lastBgSyncStatus = MutableStateFlow("")
    val lastBgSyncStatus: StateFlow<String> = _lastBgSyncStatus.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _syncProgressLabel = MutableStateFlow<String?>(null)
    val syncProgressLabel: StateFlow<String?> = _syncProgressLabel.asStateFlow()

    private val _syncErrorsByCategory = MutableStateFlow<Map<CurrentAffairCategory, String>>(emptyMap())

    /**
     * Non-null when an imported Gemini share link only contained older dates (e.g. "2026-12-12")
     * and did NOT yet have today's date.
     */
    private val _staleSnapshotLatestDate = MutableStateFlow<String?>(null)
    val staleSnapshotLatestDate: StateFlow<String?> = _staleSnapshotLatestDate.asStateFlow()

    private val _cloudSyncToken = MutableStateFlow("")
    val cloudSyncToken: StateFlow<String> = _cloudSyncToken.asStateFlow()

    private val _cloudLastSyncStatus = MutableStateFlow("")
    val cloudLastSyncStatus: StateFlow<String> = _cloudLastSyncStatus.asStateFlow()

    private val _isCloudSyncing = MutableStateFlow(false)
    val isCloudSyncing: StateFlow<Boolean> = _isCloudSyncing.asStateFlow()

    private val _isTriggeringServerSync = MutableStateFlow(false)
    val isTriggeringServerSync: StateFlow<Boolean> = _isTriggeringServerSync.asStateFlow()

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

    val syncErrorMessage: StateFlow<String?> = combine(
        _syncErrorsByCategory,
        _selectedCategory,
        dailyRecordsState,
        _selectedDate
    ) { errorsMap, category, recordsUiState, selectedDateStr ->
        val err = errorsMap[category] ?: return@combine null
        val records = (recordsUiState as? DataUiState.Success)?.data.orEmpty()
        val hasItemsForSelected = records.any {
            it.date == selectedDateStr &&
                it.categoryEnum() == category &&
                SyncAndVersionEngine.isValidCurrentAffairsItems(it.items)
        }
        if (hasItemsForSelected) null else err
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = null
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
    private var lastAutoSyncAttemptMillis: Long = 0L
    private var lastKnownTodayIst: String = initialTodayIst
    private var activeSyncJob: Job? = null
    private var autoScheduleCheckJob: Job? = null
    private var activeDownloadJob: Job? = null
    private var lastAutoUpdateCheckMillis: Long = 0L
    private var lastFailedVideoUrl: String = ""
    private var lastFailedCategory: CurrentAffairCategory? = null
    private var lastFailedIsRevision: Boolean = false
    private var cloudPushJob: Job? = null
    private var localTombstones: MutableMap<String, Long> = mutableMapOf()
    private var localPinTombstones: MutableMap<String, Long> = mutableMapOf()
    private var lastCloudSettingsAppliedAt: Long = 0L
    private var lastAutoCloudSyncMillis: Long = 0L

    init {
        DailyGeminiSyncJobService.scheduleNextSync(appContext)
        viewModelScope.launch {
            localPrefs.backgroundTheme.collect { _backgroundTheme.value = it }
        }
        viewModelScope.launch {
            localPrefs.fontSize.collect { _fontSize.value = it }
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
            localPrefs.customIosShareUrl.collect { savedCustomIos ->
                _customIosShareUrl.value = savedCustomIos
            }
        }
        viewModelScope.launch {
            localPrefs.lastBgSyncStatus.collect { status ->
                _lastBgSyncStatus.value = status
            }
        }
        viewModelScope.launch {
            localPrefs.cloudSyncToken.collect { token ->
                _cloudSyncToken.value = token
            }
        }
        viewModelScope.launch {
            localPrefs.cloudLastSyncStatus.collect { status ->
                _cloudLastSyncStatus.value = status
            }
        }
        viewModelScope.launch {
            repository.purgeCorruptedRecords()
            repository.seedInitial10DecIfMissing()
            val savedRepo = localPrefs.githubRepo.first()
            if (savedRepo.isNotBlank()) _githubRepo.value = savedRepo
            val savedShareUrl = localPrefs.geminiShareUrl.first()
            _geminiShareUrl.value = savedShareUrl
            _customIosShareUrl.value = localPrefs.customIosShareUrl.first()
            _cloudSyncToken.value = localPrefs.cloudSyncToken.first()
            localTombstones = SyncAndVersionEngine
                .parseTombstonesJson(localPrefs.cloudDeletedTombstonesJson.first())
                .toMutableMap()
            localPinTombstones = SyncAndVersionEngine
                .parseTombstonesJson(localPrefs.cloudDeletedPinsJson.first())
                .toMutableMap()
            lastCloudSettingsAppliedAt = localPrefs.cloudSettingsUpdatedAt.first()

            checkForAppUpdates(manual = false)
            runAutomaticScheduleSync()
            syncCloudNow(manual = false)
        }
        startScheduledSyncWatcher()
    }

    /**
     * Watches for the two daily IST sync windows (8:00 AM for National & International,
     * 7:00 PM for Rajasthan) while the app is open, and retries every 10 minutes if any
     * currently eligible category for today is still missing.
     */
    private fun startScheduledSyncWatcher() {
        viewModelScope.launch {
            while (isActive) {
                val hasEligibleMissing = hasTodayMissingEligibleCategory()
                val delayMs = if (hasEligibleMissing) {
                    10L * 60L * 1000L
                } else {
                    DailyGeminiSyncJobService.computeMillisUntilNextSyncWindowIst()
                        .coerceIn(30_000L, 60L * 60L * 1000L)
                }
                delay(delayMs)
                runAutomaticScheduleSync()
            }
        }
    }

    private fun hasTodayMissingEligibleCategory(today: String = SyncAndVersionEngine.todayDateIst()): Boolean {
        val records = (dailyRecordsState.value as? DataUiState.Success)?.data.orEmpty()
        val catsForToday = records
            .filter { it.date == today && SyncAndVersionEngine.isValidCurrentAffairsItems(it.items) }
            .map { it.categoryEnum() }
            .toSet()
        val eligibleNow = listOf(
            CurrentAffairCategory.NATIONAL_INTERNATIONAL,
            CurrentAffairCategory.RAJASTHAN
        ).filter { SyncAndVersionEngine.isCategoryEligibleToSyncNow(it, today) }
        return eligibleNow.any { it !in catsForToday }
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
    }

    fun selectDate(dateStr: String) {
        _selectedDate.value = dateStr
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

    fun openPasteModal() {
        _showPasteModal.value = true
    }

    fun closePasteModal() {
        _showPasteModal.value = false
    }

    fun openLiveGeminiBrowser() {
        _showLiveGeminiBrowser.value = true
    }

    fun closeLiveGeminiBrowser() {
        _showLiveGeminiBrowser.value = false
    }

    fun openUpdateModal() {
        _showUpdateModal.value = true
    }

    fun closeUpdateModal() {
        _showUpdateModal.value = false
    }

    fun openAppShareDialog(initialTarget: SharePlatformTarget = SharePlatformTarget.IOS) {
        _shareTarget.value = initialTarget
        _showAppShareDialog.value = true
        generateAppShareLink(target = initialTarget)
    }

    fun closeAppShareDialog() {
        _showAppShareDialog.value = false
    }

    fun selectShareTarget(target: SharePlatformTarget) {
        _shareTarget.value = target
        generateAppShareLink(target = target)
    }

    fun toggleIncludeTodayQaInShare() {
        val next = !_includeTodayQaInShare.value
        _includeTodayQaInShare.value = next
        generateAppShareLink(includeTodayQa = next)
    }

    fun saveCustomIosShareUrl(url: String) {
        val cleaned = url.trim().let { raw ->
            when {
                raw.isBlank() -> ""
                raw.startsWith("http://", ignoreCase = true) ||
                    raw.startsWith("https://", ignoreCase = true) -> raw
                else -> "https://$raw"
            }
        }
        _customIosShareUrl.value = cleaned
        viewModelScope.launch {
            localPrefs.saveCustomIosShareUrl(cleaned)
            showToast(
                if (cleaned.isBlank()) "डिफ़ॉल्ट iOS वेब लिंक चालू किया गया"
                else "कस्टम iOS लिंक सेव हो गया ✓"
            )
            generateAppShareLink(target = SharePlatformTarget.IOS)
        }
    }

    fun quickIosShareUrlNow(): String {
        val custom = _customIosShareUrl.value.trim()
        if (custom.startsWith("http://", ignoreCase = true) ||
            custom.startsWith("https://", ignoreCase = true)
        ) {
            return custom
        }
        val repo = _githubRepo.value
            .ifBlank { versionConfig.githubRepo }
            .ifBlank { DEFAULT_GITHUB_REPO }
        return SyncAndVersionEngine.buildGitHubPagesWebAppUrl(repo)
    }

    fun generateAppShareLink(
        target: SharePlatformTarget = _shareTarget.value,
        includeTodayQa: Boolean = _includeTodayQaInShare.value
    ) {
        viewModelScope.launch {
            _isGeneratingShareLink.value = true
            try {
                val repo = _githubRepo.value
                    .ifBlank { versionConfig.githubRepo }
                    .ifBlank { DEFAULT_GITHUB_REPO }

                val latestCfg = runCatching {
                    SyncAndVersionEngine.checkGitHubReleaseUpdate(
                        githubRepo = repo,
                        installedConfig = versionConfig
                    )
                }.getOrNull() ?: _availableUpdateConfig.value

                if (latestCfg.latestVersion != _availableUpdateConfig.value.latestVersion ||
                    latestCfg.downloadUrl.isNotBlank()
                ) {
                    _availableUpdateConfig.value = latestCfg
                }

                val releasePageUrl = if (latestCfg.releaseTag.isNotBlank()) {
                    "https://github.com/$repo/releases/tag/${latestCfg.releaseTag}"
                } else {
                    "https://github.com/$repo/releases/latest"
                }

                val records = (dailyRecordsState.value as? DataUiState.Success)?.data.orEmpty()
                val activeDate = _selectedDate.value.ifBlank { SyncAndVersionEngine.todayDateIst() }
                val activeCat = _selectedCategory.value
                val dayRecords = records
                    .filter { it.date == activeDate && it.items.isNotEmpty() }
                    .sortedByDescending { it.categoryEnum() == activeCat }
                val shareRecords = buildList {
                    addAll(dayRecords)
                    records
                        .filter { it.date != activeDate && it.items.isNotEmpty() }
                        .sortedWith(
                            compareByDescending<DailyRecord> { it.date }
                                .thenByDescending { it.categoryEnum() == activeCat }
                        )
                        .forEach { add(it) }
                }.take(4)
                val todayRec = shareRecords.firstOrNull()

                val baseIosUrl = quickIosShareUrlNow().substringBefore("#")
                val iosPayloadFragment = if (target == SharePlatformTarget.IOS && includeTodayQa && shareRecords.isNotEmpty()) {
                    SyncAndVersionEngine.buildShareableWebPayloadFragment(
                        records = shareRecords,
                        maxEncodedLength = 4500
                    )
                } else {
                    ""
                }

                val primaryUrl = when (target) {
                    SharePlatformTarget.IOS -> baseIosUrl + iosPayloadFragment
                    SharePlatformTarget.ANDROID -> latestCfg.downloadUrl.trim().ifBlank { releasePageUrl }
                }
                val fallbackUrl = releasePageUrl

                val digestBlock = if (includeTodayQa && todayRec != null) {
                    val previewLines = todayRec.items.take(5).mapIndexed { idx, qa ->
                        "${idx + 1}. ${qa.title}\nप्रश्न: ${qa.question}\nउत्तर: ${qa.answer}"
                    }.joinToString("\n\n")
                    "\n\n📌 आज के प्रमुख प्रश्न (${todayRec.date} • ${todayRec.categoryEnum().labelHi}):\n$previewLines"
                } else {
                    ""
                }

                val versionTag = "v${latestCfg.latestVersion.ifBlank { versionConfig.currentVersion }}"
                val shareMessage = when (target) {
                    SharePlatformTarget.IOS -> buildString {
                        append("📲 *करंट अफेयर — iPhone (iOS) वेब ऐप*\n")
                        append("iPhone / iPad में Safari ब्राउज़र में खोलें ('Add to Home Screen' से ऐप जैसा आइकन जोड़ें):\n")
                        append(primaryUrl)
                        append("\n\nAndroid APK व रिलीज़ ($versionTag):\n")
                        append(fallbackUrl)
                        append(digestBlock)
                    }
                    SharePlatformTarget.ANDROID -> buildString {
                        append("📲 *करंट अफेयर Android ऐप ($versionTag)*\n")
                        append("सीधे डाउनलोड व इंस्टॉल लिंक:\n")
                        append(primaryUrl)
                        if (primaryUrl != fallbackUrl) {
                            append("\n\nसभी वर्ज़न पेज:\n")
                            append(fallbackUrl)
                        }
                        append(digestBlock)
                    }
                }

                val isLive = if (target == SharePlatformTarget.IOS) {
                    SyncAndVersionEngine.isUrlLive(baseIosUrl)
                } else {
                    true
                }

                _generatedShareLink.value = GeneratedAppShareLink(
                    target = target,
                    primaryUrl = primaryUrl,
                    fallbackUrl = fallbackUrl,
                    shareMessage = shareMessage,
                    versionLabel = versionTag,
                    generatedAtLabel = SyncAndVersionEngine.currentIstTimeLabel(),
                    includesTodayDigest = includeTodayQa && todayRec != null,
                    isPrimaryUrlLive = isLive,
                    pagesSetupUrl = "https://github.com/$repo/settings/pages"
                )
            } finally {
                _isGeneratingShareLink.value = false
            }
        }
    }

    fun checkForAppUpdates(manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!manual && (now - lastAutoUpdateCheckMillis) < 90_000L) {
            return
        }
        viewModelScope.launch {
            val savedRepo = localPrefs.githubRepo.first()
            if (savedRepo.isNotBlank()) _githubRepo.value = savedRepo
            val repo = _githubRepo.value
                .ifBlank { versionConfig.githubRepo }
                .ifBlank { DEFAULT_GITHUB_REPO }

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

    private val updateDownloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Streams the latest Release APK directly into app-private cache via OkHttp with live
     * byte-level progress (%) and generates a secure FileProvider URI so Android's native
     * "Update / Install" popup opens immediately when download reaches 100%.
     */
    fun startInAppUpdateDownload(onDownloadCompleteOpen: (Uri?) -> Unit) {
        val cfg = _availableUpdateConfig.value
        val downloadUrl = cfg.downloadUrl.trim()
        if (downloadUrl.isBlank()) {
            _updateDownloadState.value = UpdateDownloadState.Failed("डाउनलोड लिंक उपलब्ध नहीं है।")
            return
        }
        if (_updateDownloadState.value is UpdateDownloadState.Downloading) return

        val safeTag = cfg.releaseTag.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val fileName = "CurrentAffair-$safeTag.apk"

        _updateDownloadState.value = UpdateDownloadState.Downloading(
            progress = 0f,
            percent = 0,
            sizeLabel = "डाउनलोड शुरू हो रहा है..."
        )
        showToast("नया अपडेट v${cfg.latestVersion} डाउनलोड हो रहा है...")

        activeDownloadJob?.cancel()
        activeDownloadJob = viewModelScope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
                    updatesDir.listFiles()?.forEach { old ->
                        if (old.isFile && old.name != fileName) {
                            runCatching { old.delete() }
                        }
                    }
                    val targetFile = File(updatesDir, fileName)
                    val tempFile = File(updatesDir, "$fileName.part")
                    if (tempFile.exists()) tempFile.delete()

                    val request = Request.Builder()
                        .url(downloadUrl)
                        .header("User-Agent", "CurrentAffairApp-Android/2.0")
                        .build()

                    updateDownloadClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw IllegalStateException("HTTP ${response.code}")
                        }
                        val body = response.body ?: throw IllegalStateException("Empty response")
                        val totalBytes = body.contentLength()
                        var downloadedBytes = 0L
                        var lastUiEmit = 0L

                        body.byteStream().use { input ->
                            FileOutputStream(tempFile).use { output ->
                                val buffer = ByteArray(16 * 1024)
                                while (isActive) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    downloadedBytes += read

                                    val now = System.currentTimeMillis()
                                    if (now - lastUiEmit >= 120L) {
                                        lastUiEmit = now
                                        val pct = if (totalBytes > 0L) {
                                            ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                        } else {
                                            0
                                        }
                                        val prog = if (totalBytes > 0L) {
                                            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.99f)
                                        } else {
                                            0f
                                        }
                                        val soFarMb = String.format(Locale.US, "%.1f", downloadedBytes / (1024f * 1024f))
                                        val totalMb = if (totalBytes > 0L) {
                                            String.format(Locale.US, "%.1f", totalBytes / (1024f * 1024f))
                                        } else {
                                            "..."
                                        }
                                        _updateDownloadState.value = UpdateDownloadState.Downloading(
                                            progress = prog,
                                            percent = pct,
                                            sizeLabel = "$soFarMb MB / $totalMb MB ($pct%)"
                                        )
                                    }
                                }
                                output.flush()
                            }
                        }
                    }

                    if (!tempFile.exists() || tempFile.length() < 500_000L) {
                        tempFile.delete()
                        throw IllegalStateException("APK फ़ाइल अधूरी है")
                    }
                    if (targetFile.exists()) targetFile.delete()
                    if (!tempFile.renameTo(targetFile)) {
                        tempFile.copyTo(targetFile, overwrite = true)
                        tempFile.delete()
                    }
                    targetFile
                }

                val apkUri = FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.fileprovider",
                    apkFile
                )
                _updateDownloadState.value = UpdateDownloadState.ReadyToInstall(apkUri, fileName)
                showToast("डाउनलोड पूरा ✓ — अपडेट इंस्टॉलर खुल रहा है...")
                onDownloadCompleteOpen(apkUri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Direct APK download error", e)
                _updateDownloadState.value = UpdateDownloadState.Failed(
                    "डाउनलोड विफल हुआ (${e.message ?: "नेटवर्क त्रुटि"})। फिर से प्रयास करें या ब्राउज़र से डाउनलोड करें।"
                )
            }
        }
    }

    fun resetUpdateDownloadState() {
        if (_updateDownloadState.value !is UpdateDownloadState.Downloading) {
            _updateDownloadState.value = UpdateDownloadState.Idle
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
        _geminiShareUrl.value = cleaned.ifBlank { GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL }
        viewModelScope.launch {
            localPrefs.saveGeminiShareUrl(cleaned)
            lastAutoSyncAttemptMillis = 0L
            _staleSnapshotLatestDate.value = null
            DailyGeminiSyncJobService.scheduleNextSync(appContext)
            if (GeminiShareSyncEngine.isGeminiShareUrl(_geminiShareUrl.value)) {
                showToast("नया Gemini चैट लिंक जुड़ गया — आज के प्रश्न लाए जा रहे हैं...")
                syncFromGeminiShareLink(manual = true)
            } else {
                showToast("कृपया मान्य https://share.gemini.google/... लिंक डालें")
            }
        }
    }

    fun clearSyncError() {
        val current = _syncErrorsByCategory.value.toMutableMap()
        current.remove(_selectedCategory.value)
        _syncErrorsByCategory.value = current
    }

    /**
     * Returns the exact discovered YouTube class URL + Hindi prompt ready for 1-tap clipboard copy
     * into the official Google Gemini app (URL is never shown on screen in this app).
     */
    fun buildBackupGeminiPromptForClipboard(): String {
        val cat = lastFailedCategory ?: if (
            SyncAndVersionEngine.isCategoryScheduledOnDate(_selectedCategory.value, _selectedDate.value)
        ) {
            _selectedCategory.value
        } else {
            CurrentAffairCategory.NATIONAL_INTERNATIONAL
        }
        return CurrentAffairsAiEngine.buildPromptWithVideoLink(
            videoUrl = lastFailedVideoUrl,
            category = cat,
            isRevisionClass = lastFailedIsRevision
        )
    }

    private suspend fun getMissingEligibleCategoriesForDate(date: String): List<CurrentAffairCategory> {
        val currentRecords = repository.observeDailyRecords().first()
        val existingCats = currentRecords
            .filter { it.date == date && SyncAndVersionEngine.isValidCurrentAffairsItems(it.items) }
            .map { it.categoryEnum() }
            .toSet()
        return listOf(
            CurrentAffairCategory.NATIONAL_INTERNATIONAL,
            CurrentAffairCategory.RAJASTHAN
        ).filter { SyncAndVersionEngine.isCategoryEligibleToSyncNow(it, date) && it !in existingCats }
    }

    /**
     * 100% automatic dual-window IST sync via Utkarsh YouTube channels + Firebase AI Logic (`Firebase.ai`):
     * - National & International (6:30–8:00 AM class): auto-syncs anytime from 8:00 AM IST onward.
     * - Rajasthan Current Affairs (6:00–7:00 PM class, Mon–Sat): auto-syncs from 7:00 PM IST onward.
     */
    fun runAutomaticScheduleSync() {
        val today = SyncAndVersionEngine.todayDateIst()
        if (today != lastKnownTodayIst) {
            lastKnownTodayIst = today
            _staleSnapshotLatestDate.value = null
            _syncErrorsByCategory.value = emptyMap()
            selectDateAndFocusMonth(today)
        }

        if (activeSyncJob?.isActive == true || autoScheduleCheckJob?.isActive == true) return

        autoScheduleCheckJob = viewModelScope.launch {
            repository.purgeCorruptedRecords()
            val missingEligible = getMissingEligibleCategoriesForDate(today)
            if (missingEligible.isEmpty()) {
                _staleSnapshotLatestDate.value = null
                _syncErrorsByCategory.value = emptyMap()
                DailyGeminiSyncJobService.scheduleNextSync(appContext, retrySoonIfTodayMissing = false)
                return@launch
            }

            // Throttle automatic retries to once per 60 seconds ONLY after confirming eligible data is missing.
            val now = System.currentTimeMillis()
            if (now - lastAutoSyncAttemptMillis < 60_000L) return@launch
            lastAutoSyncAttemptMillis = now

            syncTodayAutomatically(manual = false, targetDate = today)
        }
    }

    /**
     * Runs automatic YouTube discovery + Firebase AI Logic Q&A generation for [targetDate].
     * Respects per-category class completion times for today (8:00 AM National, 7:00 PM Rajasthan)
     * while allowing immediate sync for any completed past date (except Sunday Rajasthan).
     */
    fun syncTodayAutomatically(
        manual: Boolean = true,
        targetDate: String = _selectedDate.value
    ) {
        if (manual) {
            cancelActiveSync(showFeedback = false)
            lastAutoSyncAttemptMillis = System.currentTimeMillis()
        } else if (activeSyncJob?.isActive == true) {
            return
        }

        activeSyncJob = viewModelScope.launch {
            _isSyncing.value = true
            _syncErrorsByCategory.value = emptyMap()
            _staleSnapshotLatestDate.value = null
            _syncProgressLabel.value = "Utkarsh क्लास खोजी जा रही है ($targetDate)..."
            try {
                var missingEligible = getMissingEligibleCategoriesForDate(targetDate)
                val pulledFromCloudCats = mutableSetOf<CurrentAffairCategory>()
                if (missingEligible.isNotEmpty()) {
                    val repo = _githubRepo.value.ifBlank { versionConfig.githubRepo }.ifBlank { DEFAULT_GITHUB_REPO }
                    val token = _cloudSyncToken.value.trim()
                    val feedRecs = runCatching { SyncAndVersionEngine.fetchRemoteFeedRecords(repo) }.getOrDefault(emptyList())
                    val (cloudSnap, _) = runCatching { SyncAndVersionEngine.fetchCloudSyncSnapshot(repo, token) }.getOrDefault(null to null)
                    val remoteForDate = SyncAndVersionEngine.mergeCloudRecords(
                        localRecords = feedRecs,
                        remoteRecords = cloudSnap?.records.orEmpty(),
                        tombstones = localTombstones
                    ).filter {
                        it.date == targetDate && SyncAndVersionEngine.isValidCurrentAffairsItems(it.items)
                    }
                    for (rem in remoteForDate) {
                        val remCat = rem.categoryEnum()
                        if (remCat in missingEligible && repository.upsertSyncedDailyRecord(rem).isSuccess) {
                            pulledFromCloudCats.add(remCat)
                        }
                    }
                    if (pulledFromCloudCats.isNotEmpty()) {
                        missingEligible = getMissingEligibleCategoriesForDate(targetDate)
                    }
                }

                val activeCat = _selectedCategory.value
                val selectedScheduled = SyncAndVersionEngine.isCategoryScheduledOnDate(activeCat, targetDate)
                val selectedEligibleNow = SyncAndVersionEngine.isCategoryEligibleToSyncNow(activeCat, targetDate)
                val nationalEligibleNow = SyncAndVersionEngine.isCategoryEligibleToSyncNow(
                    CurrentAffairCategory.NATIONAL_INTERNATIONAL,
                    targetDate
                )

                if (manual && !selectedScheduled) {
                    _selectedCategory.value = CurrentAffairCategory.NATIONAL_INTERNATIONAL
                    showToast("रविवार ($targetDate) को राजस्थान क्लास नहीं होती — राष्ट्रीय रिवीजन सिंक हो रही है...")
                } else if (manual && !selectedEligibleNow) {
                    val todayIst = SyncAndVersionEngine.todayDateIst()
                    val waitMsg = if (targetDate > todayIst) {
                        "$targetDate भविष्य की तारीख है — अभी इसकी क्लास नहीं हुई है"
                    } else {
                        "${activeCat.labelHi} क्लास ${activeCat.classTimeLabelHi} चलती है — ${activeCat.syncTimeLabelHi} ऑटो-सिंक होगी"
                    }
                    showToast(waitMsg)
                    if (missingEligible.isEmpty()) {
                        _syncErrorsByCategory.value = mapOf(activeCat to waitMsg)
                        return@launch
                    }
                }

                val categoriesToRun = if (manual) {
                    val ordered = linkedSetOf<CurrentAffairCategory>()
                    if (selectedEligibleNow && activeCat !in pulledFromCloudCats) {
                        ordered.add(activeCat)
                    } else if (!selectedScheduled && nationalEligibleNow && CurrentAffairCategory.NATIONAL_INTERNATIONAL !in pulledFromCloudCats) {
                        ordered.add(CurrentAffairCategory.NATIONAL_INTERNATIONAL)
                    }
                    missingEligible.forEach { ordered.add(it) }
                    ordered.toList()
                } else {
                    missingEligible
                }

                if (categoriesToRun.isEmpty()) {
                    if (pulledFromCloudCats.isNotEmpty()) {
                        showToast("क्लाउड / सर्वर से $targetDate के प्रश्न मिल गए ✓")
                    } else if (manual) {
                        showToast("$targetDate के प्रश्न पहले से सेव हैं ✓")
                    }
                    return@launch
                }

                // Start live Gemini Share RPC prefetch concurrently so fallback results are ready
                // immediately if Firebase.ai fails (e.g. App Check mismatch on release APK).
                val currentShareUrl = _geminiShareUrl.value
                val canUseShareFallback = GeminiShareSyncEngine.isGeminiShareUrl(currentShareUrl)
                val sharePrefetchDeferred = if (canUseShareFallback) {
                    async {
                        GeminiShareSyncEngine.fetchFromGeminiShareUrl(
                            context = appContext,
                            shareUrl = currentShareUrl,
                            timeoutMs = 55_000L,
                            allowWebViewFallback = false
                        )
                    }
                } else {
                    null
                }

                var totalSyncedQuestions = 0
                val syncedCategories = mutableListOf<CurrentAffairCategory>()
                val syncedCategoryLabels = mutableListOf<String>()
                val errorMessagesByCat = linkedMapOf<CurrentAffairCategory, String>()
                val notFoundMessagesByCat = linkedMapOf<CurrentAffairCategory, String>()
                var hitAppCheckError = false

                for (category in categoriesToRun) {
                    if (hitAppCheckError) break
                    _syncProgressLabel.value =
                        "YouTube क्लास खोजकर Gemini AI से ${category.labelHi} ($targetDate) के प्रश्न बन रहे हैं..."
                    when (
                        val result = CurrentAffairsAiEngine.syncDailyClassAutomatically(
                            targetDate = targetDate,
                            category = category
                        )
                    ) {
                        is AutoSyncCategoryResult.Synced -> {
                            val saveRes = repository.saveDailyRecord(
                                date = result.date,
                                category = result.category,
                                videoId = SyncAndVersionEngine.extractYouTubeVideoId(result.videoUrl)
                                    .ifBlank { "ai_auto_${result.date}_${result.category.wireValue}" },
                                videoUrl = result.videoUrl,
                                items = result.items
                            )
                            if (saveRes.isSuccess) {
                                totalSyncedQuestions += result.items.size
                                syncedCategories.add(result.category)
                                syncedCategoryLabels.add(result.category.labelHi)
                                lastFailedVideoUrl = ""
                                lastFailedCategory = null
                                lastFailedIsRevision = false
                                onRecordSavedClearTombstoneAndPush(result.date, result.category)
                                repository.addCopyHistory(
                                    date = result.date,
                                    category = result.category,
                                    fullText = SyncAndVersionEngine.formatFullExport(
                                        result.date,
                                        result.videoUrl,
                                        result.items
                                    )
                                )
                            } else {
                                errorMessagesByCat[result.category] =
                                    "${result.category.labelHi}: डेटाबेस में सेव करने में त्रुटि (${saveRes.exceptionOrNull()?.localizedMessage ?: "अज्ञात"})"
                            }
                        }
                        is AutoSyncCategoryResult.NoClassFound -> {
                            notFoundMessagesByCat[result.category] = result.messageHi
                        }
                        is AutoSyncCategoryResult.Failure -> {
                            if (result.discoveredVideoUrl.isNotBlank()) {
                                lastFailedVideoUrl = result.discoveredVideoUrl
                                lastFailedCategory = result.category
                                lastFailedIsRevision = result.isRevisionClass
                            }
                            if (result.isAppCheckError) {
                                hitAppCheckError = true
                            }
                            errorMessagesByCat[result.category] = result.errorMessageHi
                        }
                    }
                }

                // Consume the prefetched Gemini Share RPC whenever any eligible category
                // wasn't generated directly via Firebase.ai.
                val stillMissingForTarget = categoriesToRun.filter { it !in syncedCategories }
                if (stillMissingForTarget.isNotEmpty() && sharePrefetchDeferred != null) {
                    _syncProgressLabel.value = "Gemini चैट से $targetDate के प्रश्न लाए जा रहे हैं..."
                    var fetchResult = sharePrefetchDeferred.await()
                    if (fetchResult !is GeminiFetchResult.Success &&
                        manual &&
                        !GeminiShareSyncEngine.isRunningOnEmulator()
                    ) {
                        fetchResult = GeminiShareSyncEngine.fetchFromGeminiShareUrl(
                            context = appContext,
                            shareUrl = currentShareUrl,
                            timeoutMs = 24_000L,
                            allowWebViewFallback = true
                        )
                    }
                    val fallbackSynced = saveGeminiFetchFallbackBatches(
                        fetchResult = fetchResult,
                        targetDate = targetDate,
                        skipCategoriesForTargetDate = syncedCategories.toSet()
                    )
                    for ((cat, count) in fallbackSynced) {
                        if (count > 0 && cat !in syncedCategories) {
                            totalSyncedQuestions += count
                            syncedCategories.add(cat)
                            syncedCategoryLabels.add(cat.labelHi)
                            errorMessagesByCat.remove(cat)
                            notFoundMessagesByCat.remove(cat)
                        }
                    }
                    if (categoriesToRun.all { it in syncedCategories }) {
                        lastFailedVideoUrl = ""
                        lastFailedCategory = null
                        lastFailedIsRevision = false
                    }
                } else {
                    sharePrefetchDeferred?.cancel()
                }

                if (totalSyncedQuestions > 0) {
                    selectDateAndFocusMonth(targetDate)
                    if ((!selectedScheduled || !selectedEligibleNow || activeCat !in syncedCategories) && syncedCategories.isNotEmpty()) {
                        _selectedCategory.value = syncedCategories.first()
                    }
                    showToast(
                        "$targetDate के $totalSyncedQuestions प्रश्न (${syncedCategoryLabels.joinToString(" + ")}) ऑटो-अपडेट हो गए ✓"
                    )
                }

                val remainingErrors = errorMessagesByCat.values.toList()
                val remainingNotices = notFoundMessagesByCat.values.toList()
                if (errorMessagesByCat.isNotEmpty()) {
                    _syncErrorsByCategory.value = errorMessagesByCat.toMap()
                    if (manual && totalSyncedQuestions == 0) {
                        showToast(remainingErrors.first())
                    }
                } else if (totalSyncedQuestions == 0 && notFoundMessagesByCat.isNotEmpty()) {
                    if (manual) {
                        _syncErrorsByCategory.value = notFoundMessagesByCat.toMap()
                        showToast(remainingNotices.first())
                    } else {
                        _syncErrorsByCategory.value = emptyMap()
                    }
                } else {
                    _syncErrorsByCategory.value = emptyMap()
                }

                val today = SyncAndVersionEngine.todayDateIst()
                val remainingToday = getMissingEligibleCategoriesForDate(today)
                _lastSyncSummary.value = SyncCheckSummary(
                    category = _selectedCategory.value,
                    targetDate = targetDate,
                    checkedAtIstLabel = SyncAndVersionEngine.currentIstTimeLabel(),
                    isAfterScheduledTimeIst = SyncAndVersionEngine.isAfterScheduledSyncTimeIst(_selectedCategory.value),
                    skippedCount = 0,
                    matchedCandidates = emptyList(),
                    statusMessageHi = when {
                        totalSyncedQuestions > 0 ->
                            "ऑटो सिंक सफल: $targetDate के $totalSyncedQuestions प्रश्न (${syncedCategoryLabels.joinToString(" + ")})"
                        remainingErrors.isNotEmpty() -> remainingErrors.first()
                        remainingNotices.isNotEmpty() -> remainingNotices.first()
                        else -> "कोई नई क्लास उपलब्ध नहीं थी"
                    }
                )
                DailyGeminiSyncJobService.scheduleNextSync(
                    context = appContext,
                    retrySoonIfTodayMissing = remainingToday.isNotEmpty()
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                _isSyncing.value = false
                _syncProgressLabel.value = null
            }
        }
    }

    private suspend fun saveGeminiFetchFallbackBatches(
        fetchResult: GeminiFetchResult,
        targetDate: String,
        skipCategoriesForTargetDate: Set<CurrentAffairCategory>
    ): Map<CurrentAffairCategory, Int> {
        if (fetchResult !is GeminiFetchResult.Success) return emptyMap()

        val batches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
            rawText = fetchResult.rawText,
            fallbackDate = targetDate
        )
        if (batches.isEmpty()) return emptyMap()

        val syncedForTargetDate = linkedMapOf<CurrentAffairCategory, Int>()
        for (batch in batches) {
            if (batch.date == targetDate && batch.category in skipCategoriesForTargetDate) {
                continue
            }
            val classUrl = batch.classVideoUrl
            val saveRes = repository.saveDailyRecord(
                date = batch.date,
                category = batch.category,
                videoId = SyncAndVersionEngine.extractYouTubeVideoId(classUrl)
                    .ifBlank { "gemini_share_${batch.date}_${batch.category.wireValue}" },
                videoUrl = classUrl,
                items = batch.items
            )
            if (saveRes.isSuccess) {
                onRecordSavedClearTombstoneAndPush(batch.date, batch.category)
                repository.addCopyHistory(
                    date = batch.date,
                    category = batch.category,
                    fullText = SyncAndVersionEngine.formatFullExport(batch.date, classUrl, batch.items)
                )
                if (batch.date == targetDate) {
                    syncedForTargetDate[batch.category] = batch.items.size
                }
            }
        }
        return syncedForTargetDate
    }

    fun syncFromGeminiShareLink(manual: Boolean = true) {
        val shareUrl = _geminiShareUrl.value.trim()
        if (!GeminiShareSyncEngine.isGeminiShareUrl(shareUrl)) {
            if (manual) {
                showToast("कृपया मान्य Google Gemini शेयर लिंक जोड़ें")
            }
            return
        }
        if (manual) {
            cancelActiveSync(showFeedback = false)
            lastAutoSyncAttemptMillis = System.currentTimeMillis()
        }
        activeSyncJob = viewModelScope.launch {
            _isSyncing.value = true
            _syncProgressLabel.value = "Google Gemini चैट से राजस्थान व राष्ट्रीय प्रश्न लाए जा रहे हैं..."
            try {
                syncFromGeminiShareInternal(
                    shareUrl = shareUrl,
                    manual = manual
                )
                val today = SyncAndVersionEngine.todayDateIst()
                DailyGeminiSyncJobService.scheduleNextSync(
                    context = appContext,
                    retrySoonIfTodayMissing = hasTodayMissingEligibleCategory(today)
                )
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
        manual: Boolean
    ): Int {
        val allowWebView = manual || !GeminiShareSyncEngine.isRunningOnEmulator()
        return when (
            val result = GeminiShareSyncEngine.fetchFromGeminiShareUrl(
                context = appContext,
                shareUrl = shareUrl,
                timeoutMs = if (manual) 22_000L else 18_000L,
                allowWebViewFallback = allowWebView
            )
        ) {
            is GeminiFetchResult.Success -> {
                _interactiveImportHint.value = null
                saveParsedGeminiChatText(
                    rawText = result.rawText,
                    sourceUrl = shareUrl,
                    showFeedback = manual
                )
            }
            is GeminiFetchResult.NeedsInteractiveBrowser -> {
                _interactiveImportHint.value = result.reasonHi
                _lastSyncSummary.value = SyncCheckSummary(
                    category = _selectedCategory.value,
                    targetDate = SyncAndVersionEngine.todayDateIst(),
                    checkedAtIstLabel = SyncAndVersionEngine.currentIstTimeLabel(),
                    isAfterScheduledTimeIst = SyncAndVersionEngine.isAfterSevenPmIst(),
                    skippedCount = 0,
                    matchedCandidates = emptyList(),
                    statusMessageHi = result.reasonHi
                )
                if (manual) {
                    _showLiveGeminiBrowser.value = true
                }
                0
            }
            is GeminiFetchResult.Failure -> {
                _lastSyncSummary.value = SyncCheckSummary(
                    category = _selectedCategory.value,
                    targetDate = SyncAndVersionEngine.todayDateIst(),
                    checkedAtIstLabel = SyncAndVersionEngine.currentIstTimeLabel(),
                    isAfterScheduledTimeIst = SyncAndVersionEngine.isAfterSevenPmIst(),
                    skippedCount = 0,
                    matchedCandidates = emptyList(),
                    statusMessageHi = result.reasonHi
                )
                if (manual) {
                    showToast(result.reasonHi)
                }
                0
            }
        }
    }

    /**
     * Imports live DOM text extracted from the in-app `GeminiLiveImportDialog` WebView.
     */
    fun importExtractedGeminiChatText(rawText: String, sourceUrl: String) {
        val cleaned = rawText.trim()
        if (cleaned.isBlank()) {
            showToast("पेज अभी पूरी तरह लोड नहीं हुआ — कृपया 2 सेकंड रुककर पुनः दबाएं")
            return
        }
        viewModelScope.launch {
            val count = saveParsedGeminiChatText(
                rawText = cleaned,
                sourceUrl = sourceUrl.ifBlank { _geminiShareUrl.value },
                showFeedback = true
            )
            if (count > 0) {
                _interactiveImportHint.value = null
                _showLiveGeminiBrowser.value = false
            }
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
                showToast("इस Gemini चैट में अभी प्रश्न-उत्तर नहीं मिले। पेज पूरा खुलने दें या टेक्स्ट पेस्ट करें।")
            }
            return 0
        }

        var totalQuestions = 0
        var todayQuestions = 0
        var latestForActiveCategory: String? = null
        var latestOverallDate: String? = null
        val savedCategoryLabels = mutableSetOf<String>()

        for (batch in batches) {
            val classUrl = batch.classVideoUrl
            val saveRes = repository.saveDailyRecord(
                date = batch.date,
                category = batch.category,
                videoId = SyncAndVersionEngine.extractYouTubeVideoId(classUrl)
                    .ifBlank { "gemini_share_${batch.date}_${batch.category.wireValue}" },
                videoUrl = classUrl,
                items = batch.items
            )
            if (saveRes.isSuccess) {
                onRecordSavedClearTombstoneAndPush(batch.date, batch.category)
                totalQuestions += batch.items.size
                if (batch.date == today) {
                    todayQuestions += batch.items.size
                }
                if (latestOverallDate == null || batch.date > latestOverallDate) {
                    latestOverallDate = batch.date
                }
                savedCategoryLabels.add(batch.category.labelHi)
                if (batch.category == _selectedCategory.value) {
                    if (latestForActiveCategory == null || batch.date > latestForActiveCategory) {
                        latestForActiveCategory = batch.date
                    }
                }
                val exportText = SyncAndVersionEngine.formatFullExport(batch.date, classUrl, batch.items)
                repository.addCopyHistory(
                    date = batch.date,
                    category = batch.category,
                    fullText = exportText
                )
            }
        }

        if (totalQuestions > 0) {
            val hasTodayBatch = todayQuestions > 0
            if (hasTodayBatch) {
                _staleSnapshotLatestDate.value = null
                selectDateAndFocusMonth(today)
            } else {
                // Linked Gemini share URL is a frozen snapshot from an older date (e.g. yesterday).
                // Keep user on today if they are already viewing today so they see the clear guidance.
                _staleSnapshotLatestDate.value = latestOverallDate
                if (_selectedDate.value != today) {
                    val targetDate = latestForActiveCategory ?: batches.first().date
                    selectDateAndFocusMonth(targetDate)
                }
            }

            _lastSyncSummary.value = SyncCheckSummary(
                category = _selectedCategory.value,
                targetDate = latestOverallDate ?: today,
                checkedAtIstLabel = SyncAndVersionEngine.currentIstTimeLabel(),
                isAfterScheduledTimeIst = SyncAndVersionEngine.isAfterSevenPmIst(),
                skippedCount = 0,
                matchedCandidates = emptyList(),
                statusMessageHi = if (hasTodayBatch) {
                    "Gemini चैट सिंक सफल: आज ($today) के $todayQuestions प्रश्न (${savedCategoryLabels.joinToString(" + ")})"
                } else {
                    "जुड़ा हुआ पुराना Gemini शेयर लिंक केवल ${latestOverallDate ?: "पुरानी तारीख"} तक का स्नैपशॉट है"
                }
            )

            if (showFeedback) {
                if (hasTodayBatch) {
                    showToast("आज ($today) के $todayQuestions प्रश्न (${savedCategoryLabels.joinToString(" + ")}) कॉपी के लिए तैयार हैं ✓")
                } else {
                    showToast("पुराने Gemini लिंक में केवल ${latestOverallDate ?: "पुरानी तारीख"} तक के प्रश्न हैं — नया शेयर लिंक या टेक्स्ट जोड़ें")
                }
            }
        }
        return if (todayQuestions > 0) todayQuestions else totalQuestions
    }

    /**
     * Generates structured bold Hindi Current Affairs Q&As directly from ANY pasted or shared
     * YouTube class URL via Firebase AI Logic (`Firebase.ai`), auto-detecting date & category.
     */
    fun syncFromDirectYouTubeLink(youtubeUrl: String) {
        val watchUrl = SyncAndVersionEngine.extractYouTubeWatchUrl(youtubeUrl)
        if (watchUrl == null) {
            showToast("कृपया मान्य YouTube क्लास लिंक डालें")
            return
        }
        cancelActiveSync(showFeedback = false)
        _activeTab.value = BottomNavTab.HOME
        activeSyncJob = viewModelScope.launch {
            _isSyncing.value = true
            _syncErrorsByCategory.value = emptyMap()
            _staleSnapshotLatestDate.value = null
            _syncProgressLabel.value = "YouTube लिंक से Gemini AI प्रश्न तैयार कर रहा है..."
            try {
                when (
                    val result = CurrentAffairsAiEngine.syncFromYouTubeLink(
                        youtubeUrl = watchUrl,
                        fallbackDate = _selectedDate.value,
                        fallbackCategory = _selectedCategory.value
                    )
                ) {
                    is AutoSyncCategoryResult.Synced -> {
                        val saveRes = repository.saveDailyRecord(
                            date = result.date,
                            category = result.category,
                            videoId = SyncAndVersionEngine.extractYouTubeVideoId(result.videoUrl)
                                .ifBlank { "yt_ai_${result.date}_${result.category.wireValue}" },
                            videoUrl = result.videoUrl,
                            items = result.items
                        )
                        if (saveRes.isSuccess) {
                            onRecordSavedClearTombstoneAndPush(result.date, result.category)
                            repository.addCopyHistory(
                                date = result.date,
                                category = result.category,
                                fullText = SyncAndVersionEngine.formatFullExport(
                                    result.date,
                                    result.videoUrl,
                                    result.items
                                )
                            )
                            _selectedCategory.value = result.category
                            selectDateAndFocusMonth(result.date)
                            showToast(
                                "${result.category.labelHi} (${result.date}) के ${result.items.size} प्रश्न YouTube लिंक से तैयार हो गए ✓"
                            )
                        } else {
                            val err = "डेटाबेस में सेव करने में त्रुटि (${saveRes.exceptionOrNull()?.localizedMessage ?: "अज्ञात"})"
                            _syncErrorsByCategory.value = mapOf(_selectedCategory.value to err)
                            showToast(err)
                        }
                    }
                    is AutoSyncCategoryResult.NoClassFound -> {
                        _syncErrorsByCategory.value = mapOf(_selectedCategory.value to result.messageHi)
                        showToast(result.messageHi)
                    }
                    is AutoSyncCategoryResult.Failure -> {
                        if (result.discoveredVideoUrl.isNotBlank()) {
                            lastFailedVideoUrl = result.discoveredVideoUrl
                            lastFailedCategory = result.category
                            lastFailedIsRevision = result.isRevisionClass
                        }
                        _syncErrorsByCategory.value = mapOf(result.category to result.errorMessageHi)
                        showToast(result.errorMessageHi)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                _isSyncing.value = false
                _syncProgressLabel.value = null
            }
        }
    }

    /**
     * Handles Android Share (`ACTION_SEND` text/plain) directly from YouTube OR Google Gemini app.
     * Supports:
     * 1) Sharing a YouTube class URL -> Gemini AI reads the video directly & saves Q&As
     * 2) Sharing a Gemini Share link
     * 3) Sharing copied Q&A text directly
     */
    fun handleSharedIncomingText(sharedText: String) {
        val trimmed = sharedText.trim()
        if (trimmed.isBlank()) return
        _activeTab.value = BottomNavTab.HOME

        val shareRecords = SyncAndVersionEngine.decodeShareableWebPayloadFragment(trimmed)
        if (shareRecords.isNotEmpty()) {
            viewModelScope.launch {
                var imported = 0
                for (rec in shareRecords) {
                    if (repository.upsertSyncedDailyRecord(rec).isSuccess) {
                        imported += rec.items.size
                    }
                }
                if (imported > 0) {
                    val newest = shareRecords.maxByOrNull { it.date }
                    if (newest != null) {
                        _selectedCategory.value = newest.categoryEnum()
                        selectDateAndFocusMonth(newest.date)
                    }
                    showToast("शेयर लिंक से $imported प्रश्न सेव हो गए ✓")
                    scheduleCloudPush()
                }
            }
            return
        }

        val geminiUrl = GeminiShareSyncEngine.extractGeminiShareUrl(trimmed)
        val youtubeUrl = SyncAndVersionEngine.extractYouTubeWatchUrl(trimmed)
        val hasQaContent = GeminiShareSyncEngine.hasMeaningfulCurrentAffairsText(trimmed)

        if (youtubeUrl != null && !hasQaContent && geminiUrl == null) {
            syncFromDirectYouTubeLink(youtubeUrl)
            return
        }
        if (geminiUrl != null && !hasQaContent) {
            saveGeminiShareUrl(geminiUrl)
            return
        }

        cancelActiveSync(showFeedback = false)
        activeSyncJob = viewModelScope.launch {
            _isSyncing.value = true
            _syncProgressLabel.value = "शेयर किए गए Gemini नोट्स सेव किए जा रहे हैं..."
            try {
                if (geminiUrl != null) {
                    _geminiShareUrl.value = geminiUrl
                    localPrefs.saveGeminiShareUrl(geminiUrl)
                }
                val count = saveParsedGeminiChatText(
                    rawText = trimmed,
                    sourceUrl = geminiUrl ?: _geminiShareUrl.value.ifBlank { GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL },
                    showFeedback = true
                )
                if (count == 0) {
                    openPasteModal()
                }
            } finally {
                _isSyncing.value = false
                _syncProgressLabel.value = null
            }
        }
    }

    /**
     * Saves pasted Gemini chat text, generates Q&As from a pasted YouTube class URL via Gemini AI,
     * OR updates the connected Gemini Share URL cleanly.
     */
    fun saveManualEntry(sourceUrlInput: String, rawNotesText: String) {
        val trimmedUrl = sourceUrlInput.trim()
        val trimmedNotes = rawNotesText.trim()

        // 1. If user pasted a YouTube video link without Q&A notes, send it straight to Gemini AI!
        val detectedYtFromUrl = SyncAndVersionEngine.extractYouTubeWatchUrl(trimmedUrl)
        val detectedYtFromNotes = SyncAndVersionEngine.extractYouTubeWatchUrl(trimmedNotes)
            ?.takeIf { !GeminiShareSyncEngine.hasMeaningfulCurrentAffairsText(trimmedNotes) }
        val directYouTubeUrl = detectedYtFromNotes ?: detectedYtFromUrl
        if (directYouTubeUrl != null && (trimmedNotes.isBlank() || detectedYtFromNotes != null)) {
            _showPasteModal.value = false
            syncFromDirectYouTubeLink(directYouTubeUrl)
            return
        }

        // 2. If user pasted a Gemini Share URL into either field without Q&A body text, save & sync immediately
        val detectedUrlFromInput = GeminiShareSyncEngine.extractGeminiShareUrl(trimmedUrl)
        val detectedUrlFromNotes = GeminiShareSyncEngine.extractGeminiShareUrl(trimmedNotes)
            ?.takeIf { !GeminiShareSyncEngine.hasMeaningfulCurrentAffairsText(trimmedNotes) }
        val newShareUrl = detectedUrlFromNotes ?: detectedUrlFromInput
        if (newShareUrl != null && (trimmedNotes.isBlank() || detectedUrlFromNotes != null)) {
            _showPasteModal.value = false
            saveGeminiShareUrl(newShareUrl)
            return
        }

        if (trimmedNotes.isBlank()) {
            showToast("कृपया YouTube क्लास लिंक, Gemini शेयर लिंक या प्रश्न-उत्तर पेस्ट करें")
            return
        }

        val manualClassLink = SyncAndVersionEngine.extractCopyableClassLink(trimmedUrl)
        val selectedDateNow = _selectedDate.value
        val selectedCatNow = _selectedCategory.value

        viewModelScope.launch {
            // Try smart multi-category split first (handles Rajasthan + National in one paste)
            val smartBatches = GeminiShareSyncEngine.parseGeminiChatIntoCategoryRecords(
                rawText = trimmedNotes,
                fallbackDate = selectedDateNow
            )
            if (smartBatches.isNotEmpty()) {
                var total = 0
                val today = SyncAndVersionEngine.todayDateIst()
                for (batch in smartBatches) {
                    val classUrl = batch.classVideoUrl.ifBlank { manualClassLink }
                    val res = repository.saveDailyRecord(
                        date = batch.date,
                        category = batch.category,
                        videoId = SyncAndVersionEngine.extractYouTubeVideoId(classUrl)
                            .ifBlank { "gemini_manual_${batch.date}_${batch.category.wireValue}" },
                        videoUrl = classUrl,
                        items = batch.items
                    )
                    if (res.isSuccess) {
                        total += batch.items.size
                        onRecordSavedClearTombstoneAndPush(batch.date, batch.category)
                        if (batch.date == today) {
                            _staleSnapshotLatestDate.value = null
                        }
                        repository.addCopyHistory(
                            date = batch.date,
                            category = batch.category,
                            fullText = SyncAndVersionEngine.formatFullExport(batch.date, classUrl, batch.items)
                        )
                    }
                }
                if (total > 0) {
                    _showPasteModal.value = false
                    showToast("$total प्रश्न कॉपी के लिए सेव हो गए ✓")
                    return@launch
                }
            }

            // Fallback: direct 4-line block save into currently selected date & category
            val items = SyncAndVersionEngine.parseFourLineBlocks(trimmedNotes)
            if (items.isEmpty()) {
                showToast("कृपया कम से कम 1 प्रश्न-उत्तर दर्ज करें")
                return@launch
            }
            val res = repository.saveDailyRecord(
                date = selectedDateNow,
                category = selectedCatNow,
                videoId = SyncAndVersionEngine.extractYouTubeVideoId(manualClassLink)
                    .ifBlank { "gemini_manual_${selectedDateNow}_${selectedCatNow.wireValue}" },
                videoUrl = manualClassLink,
                items = items
            )
            if (res.isSuccess) {
                onRecordSavedClearTombstoneAndPush(selectedDateNow, selectedCatNow)
                if (selectedDateNow == SyncAndVersionEngine.todayDateIst()) {
                    _staleSnapshotLatestDate.value = null
                }
                repository.addCopyHistory(
                    date = selectedDateNow,
                    category = selectedCatNow,
                    fullText = SyncAndVersionEngine.formatFullExport(selectedDateNow, manualClassLink, items)
                )
                _showPasteModal.value = false
                showToast("${items.size} प्रश्न कॉपी करके तारीख में सेव किए गए ✓")
            } else {
                showToast("सेव करने में त्रुटि हुई, पुनः प्रयास करें")
            }
        }
    }

    fun showToast(message: String) {
        _toastMessage.value = message
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun setBackgroundTheme(theme: AppBackgroundTheme) {
        val normalized = if (theme.isWhiteTheme) AppBackgroundTheme.SLATE else AppBackgroundTheme.OLED
        _backgroundTheme.value = normalized
        val now = System.currentTimeMillis()
        lastCloudSettingsAppliedAt = now
        viewModelScope.launch {
            localPrefs.saveBackgroundTheme(normalized)
            localPrefs.saveCloudSettingsUpdatedAt(now)
            scheduleCloudPush()
        }
    }

    fun toggleBinaryTheme() {
        val next = if (_backgroundTheme.value.isWhiteTheme) {
            AppBackgroundTheme.OLED
        } else {
            AppBackgroundTheme.SLATE
        }
        setBackgroundTheme(next)
    }

    fun setFontSize(fontSize: AppFontSize) {
        _fontSize.value = fontSize
        val now = System.currentTimeMillis()
        lastCloudSettingsAppliedAt = now
        viewModelScope.launch {
            localPrefs.saveFontSize(fontSize)
            localPrefs.saveCloudSettingsUpdatedAt(now)
            scheduleCloudPush()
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

    fun togglePin(item: QaItem, date: String, category: CurrentAffairCategory, videoUrl: String) {
        val currentPins = (pinnedItemsState.value as? DataUiState.Success)?.data.orEmpty()
        val safeId = item.id.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120)
        val existing = currentPins.firstOrNull {
            it.itemId == item.id || it.id == item.id || it.itemId == safeId || it.id == safeId
        }
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            if (existing != null) {
                val res = repository.unpinItem(existing.id)
                if (res.isSuccess) {
                    val key = existing.id.ifBlank { existing.itemId }
                    if (key.isNotBlank()) localPinTombstones[key] = now
                    if (existing.itemId.isNotBlank()) localPinTombstones[existing.itemId] = now
                    localPrefs.saveCloudDeletedPinsJson(
                        SyncAndVersionEngine.serializeTombstonesJson(localPinTombstones)
                    )
                    showToast("महत्वपूर्ण संग्रह से हटाया गया")
                    scheduleCloudPush()
                }
            } else {
                val res = repository.pinItem(item, date, category, videoUrl)
                if (res.isSuccess) {
                    var removedTomb = false
                    if (localPinTombstones.remove(item.id) != null) removedTomb = true
                    if (localPinTombstones.remove(safeId) != null) removedTomb = true
                    if (removedTomb) {
                        localPrefs.saveCloudDeletedPinsJson(
                            SyncAndVersionEngine.serializeTombstonesJson(localPinTombstones)
                        )
                    }
                    showToast("पिन किया गया (5-दिन डिलीट से सुरक्षित)")
                    scheduleCloudPush()
                }
            }
        }
    }

    fun deleteDailyRecord(record: DailyRecord) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val res = repository.deleteDailyRecord(record.id)
            if (res.isSuccess) {
                localTombstones[record.id] = now
                localPrefs.saveCloudDeletedTombstonesJson(
                    SyncAndVersionEngine.serializeTombstonesJson(localTombstones)
                )
                showToast("${record.date} के नोट्स हटा दिए गए")
                scheduleCloudPush()
            } else {
                showToast("नोट्स हटाने में त्रुटि आई")
            }
        }
    }

    fun unpinById(pinDocId: String) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = (pinnedItemsState.value as? DataUiState.Success)?.data
                ?.firstOrNull { it.id == pinDocId }
            val res = repository.unpinItem(pinDocId)
            if (res.isSuccess) {
                if (pinDocId.isNotBlank()) localPinTombstones[pinDocId] = now
                if (!existing?.itemId.isNullOrBlank()) {
                    localPinTombstones[existing!!.itemId] = now
                }
                localPrefs.saveCloudDeletedPinsJson(
                    SyncAndVersionEngine.serializeTombstonesJson(localPinTombstones)
                )
                showToast("महत्वपूर्ण संग्रह से हटाया गया")
                scheduleCloudPush()
            }
        }
    }

    fun saveCloudSyncToken(token: String) {
        val clean = token.trim()
        _cloudSyncToken.value = clean
        viewModelScope.launch {
            localPrefs.saveCloudSyncToken(clean)
            if (clean.isNotBlank()) {
                showToast("Cloud Sync टोकन सेव हुआ — सिंक हो रहा है...")
                syncCloudNow(manual = true)
            } else {
                localPrefs.saveCloudLastSyncStatus("टोकन हटाया गया (सिर्फ रीड-ओनली फीड चालू)")
                showToast("Cloud Sync टोकन हटाया गया")
            }
        }
    }

    private fun onRecordSavedClearTombstoneAndPush(date: String, category: CurrentAffairCategory) {
        val docId = "${date}_${category.wireValue}"
        if (localTombstones.remove(docId) != null) {
            viewModelScope.launch {
                localPrefs.saveCloudDeletedTombstonesJson(
                    SyncAndVersionEngine.serializeTombstonesJson(localTombstones)
                )
            }
        }
        scheduleCloudPush()
    }

    private fun scheduleCloudPush() {
        val token = _cloudSyncToken.value.trim()
        if (token.isBlank()) return
        cloudPushJob?.cancel()
        cloudPushJob = viewModelScope.launch {
            delay(650L)
            pushLocalChangesToCloud()
        }
    }

    private suspend fun pushLocalChangesToCloud() {
        val token = _cloudSyncToken.value.trim()
        if (token.isBlank()) return
        val repo = _githubRepo.value.ifBlank { versionConfig.githubRepo }.ifBlank { DEFAULT_GITHUB_REPO }
        val localRecs = repository.observeDailyRecords().first()
        val localPins = repository.observePinnedItems().first()
        val snap = SyncAndVersionEngine.CloudSyncSnapshot(
            updatedAt = System.currentTimeMillis(),
            records = localRecs,
            pins = localPins,
            deletedRecords = localTombstones.toMap(),
            deletedPins = localPinTombstones.toMap(),
            theme = _backgroundTheme.value.wireValue,
            font = _fontSize.value.wireValue
        )
        val res = SyncAndVersionEngine.pushCloudSyncSnapshot(repo, token, snap)
        if (res.isSuccess) {
            val merged = res.getOrNull()
            if (merged != null) {
                localTombstones = merged.deletedRecords.toMutableMap()
                localPinTombstones = merged.deletedPins.toMutableMap()
                localPrefs.saveCloudDeletedTombstonesJson(
                    SyncAndVersionEngine.serializeTombstonesJson(localTombstones)
                )
                localPrefs.saveCloudDeletedPinsJson(
                    SyncAndVersionEngine.serializeTombstonesJson(localPinTombstones)
                )
            }
            val label = "अंतिम क्लाउड सिंक: ${SyncAndVersionEngine.currentIstTimeLabel()} ✓"
            _cloudLastSyncStatus.value = label
            localPrefs.saveCloudLastSyncStatus(label)
        } else {
            val err = res.exceptionOrNull()?.message ?: "त्रुटि"
            val label = "क्लाउड पुश त्रुटि: ${err.take(60)}"
            _cloudLastSyncStatus.value = label
            localPrefs.saveCloudLastSyncStatus(label)
        }
    }

    fun syncCloudNow(manual: Boolean = true) {
        if (_isCloudSyncing.value) return
        val now = System.currentTimeMillis()
        if (!manual && now - lastAutoCloudSyncMillis < 20_000L) return
        lastAutoCloudSyncMillis = now
        viewModelScope.launch {
            _isCloudSyncing.value = true
            try {
                val repo = _githubRepo.value.ifBlank { versionConfig.githubRepo }.ifBlank { DEFAULT_GITHUB_REPO }
                val token = _cloudSyncToken.value.trim()

                val feedRecords = runCatching {
                    SyncAndVersionEngine.fetchRemoteFeedRecords(repo)
                }.getOrDefault(emptyList())

                val (cloudSnap, _) = runCatching {
                    SyncAndVersionEngine.fetchCloudSyncSnapshot(repo, token)
                }.getOrDefault(null to null)

                val mergedTombstones = SyncAndVersionEngine.mergeTombstones(
                    local = localTombstones,
                    remote = cloudSnap?.deletedRecords.orEmpty()
                ).toMutableMap()
                localTombstones = mergedTombstones
                localPrefs.saveCloudDeletedTombstonesJson(
                    SyncAndVersionEngine.serializeTombstonesJson(mergedTombstones)
                )

                val mergedPinTombstones = SyncAndVersionEngine.mergeTombstones(
                    local = localPinTombstones,
                    remote = cloudSnap?.deletedPins.orEmpty()
                ).toMutableMap()
                localPinTombstones = mergedPinTombstones
                localPrefs.saveCloudDeletedPinsJson(
                    SyncAndVersionEngine.serializeTombstonesJson(mergedPinTombstones)
                )

                val localRecs = repository.observeDailyRecords().first()
                var changedCount = 0
                for (rec in localRecs) {
                    val deletedAt = mergedTombstones[rec.id] ?: 0L
                    if (deletedAt >= rec.updatedAtMillis && deletedAt > 0L) {
                        repository.deleteDailyRecord(rec.id)
                        changedCount++
                    }
                }

                // Merge shared latest.json & cloud_sync.json records respecting tombstones and timestamps
                val allRemote = SyncAndVersionEngine.mergeCloudRecords(
                    localRecords = feedRecords,
                    remoteRecords = cloudSnap?.records.orEmpty(),
                    tombstones = mergedTombstones
                )
                val currentById = localRecs.associateBy { it.id }
                for (rem in allRemote) {
                    val localExisting = currentById[rem.id]
                    val shouldApply = localExisting == null ||
                        rem.updatedAtMillis > localExisting.updatedAtMillis ||
                        (rem.updatedAtMillis == localExisting.updatedAtMillis && rem.items.size > localExisting.items.size)
                    if (shouldApply && repository.upsertSyncedDailyRecord(rem).isSuccess) {
                        changedCount++
                    }
                }

                // Apply pin tombstones to local pins, then add non-deleted remote pins
                val localPins = repository.observePinnedItems().first()
                for (lp in localPins) {
                    val key = lp.id.ifBlank { lp.itemId }
                    val delAt = maxOf(
                        mergedPinTombstones[key] ?: 0L,
                        if (lp.itemId.isNotBlank()) mergedPinTombstones[lp.itemId] ?: 0L else 0L
                    )
                    if (delAt > 0L && delAt >= lp.createdAtMillis) {
                        if (repository.unpinItem(lp.id).isSuccess) {
                            changedCount++
                        }
                    }
                }
                if (cloudSnap != null && cloudSnap.pins.isNotEmpty()) {
                    val existingPinIds = repository.observePinnedItems().first().map { it.id }.toSet()
                    val filteredRemotePins = SyncAndVersionEngine.mergePins(
                        localPins = emptyList(),
                        remotePins = cloudSnap.pins,
                        deletedPins = mergedPinTombstones
                    )
                    for (pin in filteredRemotePins) {
                        if (pin.id !in existingPinIds) {
                            repository.upsertSyncedPinnedItem(pin)
                            changedCount++
                        }
                    }
                }

                // Apply newer remote theme & font from iOS/Web cleanly without push loop
                if (cloudSnap != null && cloudSnap.updatedAt > lastCloudSettingsAppliedAt) {
                    if (cloudSnap.theme.isNotBlank()) {
                        val remoteTheme = AppBackgroundTheme.fromWire(cloudSnap.theme)
                        if (remoteTheme != _backgroundTheme.value) {
                            _backgroundTheme.value = remoteTheme
                            localPrefs.saveBackgroundTheme(remoteTheme)
                        }
                    }
                    if (cloudSnap.font.isNotBlank()) {
                        val remoteFont = AppFontSize.fromWire(cloudSnap.font)
                        if (remoteFont != _fontSize.value) {
                            _fontSize.value = remoteFont
                            localPrefs.saveFontSize(remoteFont)
                        }
                    }
                    lastCloudSettingsAppliedAt = cloudSnap.updatedAt
                    localPrefs.saveCloudSettingsUpdatedAt(cloudSnap.updatedAt)
                }

                // If write token is configured, push combined snapshot back so iOS receives Android edits too
                if (token.isNotBlank()) {
                    pushLocalChangesToCloud()
                } else {
                    val label = "रीड-सिंक पूर्ण: ${SyncAndVersionEngine.currentIstTimeLabel()}"
                    _cloudLastSyncStatus.value = label
                    localPrefs.saveCloudLastSyncStatus(label)
                }

                if (manual) {
                    showToast(
                        if (changedCount > 0) "क्लाउड से $changedCount बदलाव सिंक हो गए ✓"
                        else "Android व iOS डेटा पहले से सिंक है ✓"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "syncCloudNow skipped: ${e.message}")
                if (manual) {
                    showToast("क्लाउड सिंक में त्रुटि आई (${e.message?.take(40) ?: "नेटवर्क"})")
                }
            } finally {
                _isCloudSyncing.value = false
            }
        }
    }

    fun triggerServerWebSync() {
        val token = _cloudSyncToken.value.trim()
        if (token.isBlank()) {
            showToast("कृपया पहले ऊपर GitHub Sync Token सेव करें")
            return
        }
        if (_isTriggeringServerSync.value) return
        viewModelScope.launch {
            _isTriggeringServerSync.value = true
            try {
                val repo = _githubRepo.value.ifBlank { versionConfig.githubRepo }.ifBlank { DEFAULT_GITHUB_REPO }
                val res = SyncAndVersionEngine.triggerServerWebSyncWorkflow(repo, token)
                if (res.isSuccess) {
                    showToast("सर्वर YouTube सिंक चालू हो गया — ~1 मिनट बाद ताज़ा डेटा आ जाएगा ✓")
                } else {
                    showToast(res.exceptionOrNull()?.message ?: "सर्वर सिंक चालू करने में त्रुटि")
                }
            } finally {
                _isTriggeringServerSync.value = false
            }
        }
    }

    fun deleteCopyHistoryEntry(historyId: String) {
        viewModelScope.launch {
            if (repository.deleteCopyHistory(historyId).isSuccess) {
                showToast("हिस्ट्री एंट्री हटाई गई")
            }
        }
    }

    fun clearAllCopyHistory() {
        viewModelScope.launch {
            val entries = repository.observeCopyHistory().first()
            entries.forEach { repository.deleteCopyHistory(it.id) }
            showToast("कॉपी हिस्ट्री साफ़ हो गई")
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
}

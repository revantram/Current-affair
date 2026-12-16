package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "current_affair_local_prefs"
)

class LocalPreferencesStore(private val context: Context) {
    private val keyBg = stringPreferencesKey("background_theme")
    private val keyFont = stringPreferencesKey("font_size")
    private val keyCustomGeminiApiKey = stringPreferencesKey("custom_gemini_api_key")
    private val keyGithubRepo = stringPreferencesKey("github_update_repo")
    private val keyGeminiShareUrl = stringPreferencesKey("gemini_share_chat_url")
    private val keyCustomIosShareUrl = stringPreferencesKey("custom_ios_share_url")
    private val keyLastBgSyncStatus = stringPreferencesKey("last_bg_sync_status")
    private val keyCloudSyncToken = stringPreferencesKey("cloud_sync_github_token")
    private val keyCloudDeletedTombstones = stringPreferencesKey("cloud_deleted_tombstones_json")
    private val keyCloudDeletedPins = stringPreferencesKey("cloud_deleted_pins_json")
    private val keyCloudSettingsUpdatedAt = longPreferencesKey("cloud_settings_updated_at")
    private val keyCloudLastSyncStatus = stringPreferencesKey("cloud_last_sync_status")

    val backgroundTheme: Flow<AppBackgroundTheme> = context.appSettingsDataStore.data.map { prefs ->
        AppBackgroundTheme.fromWire(prefs[keyBg])
    }

    val fontSize: Flow<AppFontSize> = context.appSettingsDataStore.data.map { prefs ->
        AppFontSize.fromWire(prefs[keyFont])
    }

    val customGeminiApiKey: Flow<String> = context.appSettingsDataStore.data.map { prefs ->
        prefs[keyCustomGeminiApiKey].orEmpty()
    }

    val githubRepo: Flow<String> = context.appSettingsDataStore.data.map { prefs ->
        prefs[keyGithubRepo].orEmpty()
    }

    val geminiShareUrl: Flow<String> = context.appSettingsDataStore.data.map { prefs ->
        val saved = prefs[keyGeminiShareUrl]?.trim().orEmpty()
        when {
            saved.isBlank() -> GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL
            GeminiShareSyncEngine.LEGACY_GEMINI_SHARE_URLS.any { it.equals(saved, ignoreCase = true) } ->
                GeminiShareSyncEngine.DEFAULT_GEMINI_SHARE_URL
            else -> saved
        }
    }

    val customIosShareUrl: Flow<String> = context.appSettingsDataStore.data.map { prefs ->
        prefs[keyCustomIosShareUrl]?.trim().orEmpty()
    }

    val lastBgSyncStatus: Flow<String> = context.appSettingsDataStore.data.map { prefs ->
        prefs[keyLastBgSyncStatus]?.trim().orEmpty()
    }

    val cloudSyncToken: Flow<String> = context.appSettingsDataStore.data.map { prefs ->
        prefs[keyCloudSyncToken]?.trim().orEmpty()
    }

    val cloudDeletedTombstonesJson: Flow<String> = context.appSettingsDataStore.data.map { prefs ->
        prefs[keyCloudDeletedTombstones]?.trim().orEmpty()
    }

    val cloudDeletedPinsJson: Flow<String> = context.appSettingsDataStore.data.map { prefs ->
        prefs[keyCloudDeletedPins]?.trim().orEmpty()
    }

    val cloudSettingsUpdatedAt: Flow<Long> = context.appSettingsDataStore.data.map { prefs ->
        prefs[keyCloudSettingsUpdatedAt] ?: 0L
    }

    val cloudLastSyncStatus: Flow<String> = context.appSettingsDataStore.data.map { prefs ->
        prefs[keyCloudLastSyncStatus]?.trim().orEmpty()
    }

    suspend fun saveBackgroundTheme(theme: AppBackgroundTheme) {
        context.appSettingsDataStore.edit { it[keyBg] = theme.wireValue }
    }

    suspend fun saveFontSize(fontSize: AppFontSize) {
        context.appSettingsDataStore.edit { it[keyFont] = fontSize.wireValue }
    }

    suspend fun saveGithubRepo(repo: String) {
        context.appSettingsDataStore.edit {
            it[keyGithubRepo] = repo.trim()
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .trim('/')
        }
    }

    suspend fun saveGeminiShareUrl(url: String) {
        context.appSettingsDataStore.edit {
            it[keyGeminiShareUrl] = url.trim()
        }
    }

    suspend fun saveCustomIosShareUrl(url: String) {
        context.appSettingsDataStore.edit {
            it[keyCustomIosShareUrl] = url.trim()
        }
    }

    suspend fun saveLastBgSyncStatus(status: String) {
        context.appSettingsDataStore.edit {
            it[keyLastBgSyncStatus] = status.trim()
        }
    }

    suspend fun saveCloudSyncToken(token: String) {
        context.appSettingsDataStore.edit {
            it[keyCloudSyncToken] = token.trim()
        }
    }

    suspend fun saveCloudDeletedTombstonesJson(json: String) {
        context.appSettingsDataStore.edit {
            it[keyCloudDeletedTombstones] = json.trim()
        }
    }

    suspend fun saveCloudDeletedPinsJson(json: String) {
        context.appSettingsDataStore.edit {
            it[keyCloudDeletedPins] = json.trim()
        }
    }

    suspend fun saveCloudSettingsUpdatedAt(timestamp: Long) {
        context.appSettingsDataStore.edit {
            it[keyCloudSettingsUpdatedAt] = timestamp
        }
    }

    suspend fun saveCloudLastSyncStatus(status: String) {
        context.appSettingsDataStore.edit {
            it[keyCloudLastSyncStatus] = status.trim()
        }
    }
}

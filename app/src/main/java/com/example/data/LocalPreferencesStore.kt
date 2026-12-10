package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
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

    val backgroundTheme: Flow<AppBackgroundTheme> = context.appSettingsDataStore.data.map { prefs ->
        AppBackgroundTheme.fromWire(prefs[keyBg])
    }

    val fontSize: Flow<AppFontSize> = context.appSettingsDataStore.data.map { prefs ->
        AppFontSize.fromWire(prefs[keyFont])
    }

    suspend fun saveBackgroundTheme(theme: AppBackgroundTheme) {
        context.appSettingsDataStore.edit { it[keyBg] = theme.wireValue }
    }

    suspend fun saveFontSize(fontSize: AppFontSize) {
        context.appSettingsDataStore.edit { it[keyFont] = fontSize.wireValue }
    }
}

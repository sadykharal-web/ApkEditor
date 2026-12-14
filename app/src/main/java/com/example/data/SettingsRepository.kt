package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "raizan_settings")

data class EditorSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val editorFontSizeSp: Int = 13,
    val showLineNumbers: Boolean = true,
    val autoSignOnRebuild: Boolean = true
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val FONT_SIZE = intPreferencesKey("editor_font_size")
        val SHOW_LINE_NUMBERS = booleanPreferencesKey("show_line_numbers")
        val AUTO_SIGN = booleanPreferencesKey("auto_sign_on_rebuild")
    }

    val settingsFlow: Flow<EditorSettings> = context.dataStore.data.map { prefs ->
        val modeName = prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name
        val themeMode = runCatching { ThemeMode.valueOf(modeName) }.getOrDefault(ThemeMode.DARK)
        EditorSettings(
            themeMode = themeMode,
            editorFontSizeSp = (prefs[Keys.FONT_SIZE] ?: 13).coerceIn(11, 20),
            showLineNumbers = prefs[Keys.SHOW_LINE_NUMBERS] ?: true,
            autoSignOnRebuild = prefs[Keys.AUTO_SIGN] ?: true
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setFontSize(sizeSp: Int) {
        context.dataStore.edit { it[Keys.FONT_SIZE] = sizeSp.coerceIn(11, 20) }
    }

    suspend fun setShowLineNumbers(show: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_LINE_NUMBERS] = show }
    }

    suspend fun setAutoSign(autoSign: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SIGN] = autoSign }
    }
}

package com.example.markdowneditor.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.markdowneditor.model.EditorPreferences
import com.example.markdowneditor.model.PreviewMode
import com.example.markdowneditor.model.ThemeMode
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.editorDataStore by preferencesDataStore(name = "editor_settings")

class SettingsRepository(private val context: Context) {
    val preferences: Flow<EditorPreferences> = context.editorDataStore.data
        .catch { error ->
            if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw error
        }
        .map { values ->
            EditorPreferences(
                themeMode = enumValueOrDefault(
                    values[Keys.THEME_MODE],
                    ThemeMode.SYSTEM,
                ),
                fontSizeSp = (values[Keys.FONT_SIZE] ?: 16).coerceIn(12, 24),
                wordWrap = values[Keys.WORD_WRAP] ?: true,
                defaultPreviewMode = enumValueOrDefault(
                    values[Keys.DEFAULT_PREVIEW_MODE],
                    PreviewMode.EDITOR,
                ),
                recentDocumentUri = values[Keys.RECENT_DOCUMENT_URI],
            )
        }.distinctUntilChanged()

    val workspaceTreeUri: Flow<String?> = context.editorDataStore.data
        .catch { error ->
            if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw error
        }
        .map { values -> values[Keys.WORKSPACE_TREE_URI] }

    suspend fun setThemeMode(value: ThemeMode) {
        context.editorDataStore.edit { it[Keys.THEME_MODE] = value.name }
    }

    suspend fun setFontSize(value: Int) {
        context.editorDataStore.edit { it[Keys.FONT_SIZE] = value.coerceIn(12, 24) }
    }

    suspend fun setWordWrap(value: Boolean) {
        context.editorDataStore.edit { it[Keys.WORD_WRAP] = value }
    }

    suspend fun setDefaultPreviewMode(value: PreviewMode) {
        context.editorDataStore.edit { it[Keys.DEFAULT_PREVIEW_MODE] = value.name }
    }

    suspend fun setRecentDocumentUri(value: String) {
        context.editorDataStore.edit { it[Keys.RECENT_DOCUMENT_URI] = value }
    }

    suspend fun setWorkspaceTreeUri(value: String?) {
        context.editorDataStore.edit { preferences ->
            if (value == null) {
                preferences.remove(Keys.WORKSPACE_TREE_URI)
            } else {
                preferences[Keys.WORKSPACE_TREE_URI] = value
            }
        }
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(
        value: String?,
        default: T,
    ): T = enumValues<T>().firstOrNull { it.name == value } ?: default

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val FONT_SIZE = intPreferencesKey("font_size")
        val WORD_WRAP = booleanPreferencesKey("word_wrap")
        val DEFAULT_PREVIEW_MODE = stringPreferencesKey("default_preview_mode")
        val RECENT_DOCUMENT_URI = stringPreferencesKey("recent_document_uri")
        val WORKSPACE_TREE_URI = stringPreferencesKey("workspace_tree_uri")
    }
}

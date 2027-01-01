package com.example.markdowneditor.model

import android.net.Uri
import androidx.compose.ui.text.TextRange

enum class PreviewMode {
    EDITOR,
    SPLIT,
    PREVIEW,
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class LineEnding(val separator: String) {
    LF("\n"),
    CRLF("\r\n"),
}

data class DocumentSnapshot(
    val uri: Uri,
    val displayName: String,
    val text: String,
    val lineEnding: LineEnding,
    val lastModified: Long?,
    val contentHash: String,
)

data class SaveRequest(
    val text: String,
    val lineEnding: LineEnding,
    val expectedLastModified: Long?,
    val expectedContentHash: String? = null,
    val force: Boolean = false,
)

sealed interface SaveOutcome {
    data class Success(
        val lastModified: Long?,
        val contentHash: String,
        val displayName: String? = null,
    ) : SaveOutcome

    data class Conflict(val actualLastModified: Long?) : SaveOutcome
    data class Failure(val message: String, val cause: Throwable? = null) : SaveOutcome
}

data class DraftSnapshot(
    val text: String,
    val documentUri: String?,
    val displayName: String,
    val lineEnding: LineEnding,
    val savedContentHash: String,
    val updatedAt: Long,
    val selectionStart: Int,
    val selectionEnd: Int,
    val previewMode: PreviewMode,
)

data class SearchState(
    val visible: Boolean = false,
    val query: String = "",
    val replacement: String = "",
    val matchCase: Boolean = false,
    val matches: List<TextRange> = emptyList(),
    val currentIndex: Int = -1,
    val searching: Boolean = false,
) {
    val currentLabel: String
        get() = if (searching) "…" else if (matches.isEmpty() || currentIndex !in matches.indices) {
            "0/0"
        } else {
            "${currentIndex + 1}/${matches.size}"
        }
}

data class EditorPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val fontSizeSp: Int = 16,
    val wordWrap: Boolean = true,
    val defaultPreviewMode: PreviewMode = PreviewMode.EDITOR,
    val recentDocumentUri: String? = null,
)

data class SaveConflictState(
    val actualLastModified: Long?,
)

data class EditorUiState(
    val displayName: String = "未命名.md",
    val documentUri: Uri? = null,
    val lineEnding: LineEnding = LineEnding.LF,
    val lastModified: Long? = null,
    val savedContentHash: String = "",
    val isModified: Boolean = false,
    val isSaving: Boolean = false,
    val previewMode: PreviewMode = PreviewMode.EDITOR,
    val preferences: EditorPreferences = EditorPreferences(),
    val search: SearchState = SearchState(),
    val initialized: Boolean = false,
    val isOpening: Boolean = false,
    val documentKey: Long = 0,
    val saveSequence: Long = 0,
    val pendingDraft: DraftSnapshot? = null,
    val saveConflict: SaveConflictState? = null,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
) {
    val busy: Boolean get() = !initialized || isOpening || isSaving
}

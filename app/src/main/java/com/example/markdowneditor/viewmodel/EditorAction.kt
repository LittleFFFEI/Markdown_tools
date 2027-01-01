package com.example.markdowneditor.viewmodel

import android.net.Uri
import com.example.markdowneditor.editor.MarkdownCommandKind
import com.example.markdowneditor.model.PreviewMode
import com.example.markdowneditor.model.ThemeMode

sealed interface EditorAction {
    data object NewDocument : EditorAction
    data class ImportSharedText(val text: String) : EditorAction
    data class OpenDocument(
        val uri: Uri,
        val workspaceTreeUri: Uri? = null,
    ) : EditorAction
    data object SaveDocument : EditorAction
    data class SaveAs(val uri: Uri) : EditorAction
    data object ForceSaveAfterConflict : EditorAction
    data object ReloadAfterConflict : EditorAction
    data object DismissSaveConflict : EditorAction

    data class SetPreviewMode(val value: PreviewMode) : EditorAction
    data class ApplyMarkdown(val command: MarkdownCommandKind) : EditorAction
    data object Undo : EditorAction
    data object Redo : EditorAction

    data class SetSearchVisible(val visible: Boolean) : EditorAction
    data class SetSearchQuery(val value: String) : EditorAction
    data class SetReplacement(val value: String) : EditorAction
    data class SetMatchCase(val value: Boolean) : EditorAction
    data object FindNext : EditorAction
    data object FindPrevious : EditorAction
    data object ReplaceCurrent : EditorAction
    data object ReplaceAll : EditorAction

    data object RestoreDraft : EditorAction
    data object DiscardDraft : EditorAction
    data object DismissError : EditorAction
    data object DismissStatus : EditorAction

    data class SetThemeMode(val value: ThemeMode) : EditorAction
    data class SetFontSize(val value: Int) : EditorAction
    data class SetWordWrap(val value: Boolean) : EditorAction
    data class SetDefaultPreviewMode(val value: PreviewMode) : EditorAction
}

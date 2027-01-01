package com.example.markdowneditor.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.input.TextFieldState

@OptIn(ExperimentalFoundationApi::class)
class EditorHistoryController(private val state: TextFieldState) {
    val canUndo: Boolean get() = state.undoState.canUndo
    val canRedo: Boolean get() = state.undoState.canRedo

    fun undo() = state.undoState.undo()
    fun redo() = state.undoState.redo()
    fun clear() = state.undoState.clearHistory()
}

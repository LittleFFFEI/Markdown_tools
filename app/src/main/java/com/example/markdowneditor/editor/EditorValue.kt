package com.example.markdowneditor.editor

data class EditorValue(
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int,
) {
    val orderedStart: Int get() = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
    val orderedEnd: Int get() = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)
    val hasSelection: Boolean get() = orderedStart != orderedEnd
}

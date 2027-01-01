package com.example.markdowneditor.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownCommandsTest {
    @Test
    fun boldWrapsSelectionAndKeepsBodySelected() {
        val result = MarkdownCommands.apply(
            MarkdownCommandKind.BOLD,
            EditorValue("hello world", 6, 11),
        )

        assertEquals("hello **world**", result.text)
        assertEquals("world", result.text.substring(result.selectionStart, result.selectionEnd))
    }

    @Test
    fun inlineMathInsertsPlaceholderWithoutSelection() {
        val result = MarkdownCommands.apply(
            MarkdownCommandKind.INLINE_BRACKET_MATH,
            EditorValue("A = ", 4, 4),
        )

        assertEquals("A = \\(x\\)", result.text)
        assertEquals("x", result.text.substring(result.selectionStart, result.selectionEnd))
    }

    @Test
    fun headingTogglesEverySelectedLine() {
        val source = "first\nsecond\nthird"
        val added = MarkdownCommands.apply(
            MarkdownCommandKind.HEADING,
            EditorValue(source, 0, 12),
        )
        assertEquals("# first\n# second\nthird", added.text)

        val removed = MarkdownCommands.apply(
            MarkdownCommandKind.HEADING,
            EditorValue(added.text, 0, 16),
        )
        assertEquals(source, removed.text)
    }

    @Test
    fun orderedListNumbersSelectedLinesAndCanToggleOff() {
        val added = MarkdownCommands.apply(
            MarkdownCommandKind.ORDERED_LIST,
            EditorValue("alpha\nbeta", 0, 10),
        )
        assertEquals("1. alpha\n2. beta", added.text)

        val removed = MarkdownCommands.apply(
            MarkdownCommandKind.ORDERED_LIST,
            EditorValue(added.text, 0, added.text.length),
        )
        assertEquals("alpha\nbeta", removed.text)
    }

    @Test
    fun linkSelectsUrlWhenLabelWasAlreadySelected() {
        val result = MarkdownCommands.apply(
            MarkdownCommandKind.LINK,
            EditorValue("打开官网", 2, 4),
        )

        assertEquals("打开[官网](https://)", result.text)
        assertEquals(
            "https://",
            result.text.substring(result.selectionStart, result.selectionEnd),
        )
    }

    @Test
    fun tableTemplateStartsOnItsOwnLine() {
        val result = MarkdownCommands.apply(
            MarkdownCommandKind.TABLE,
            EditorValue("before", 6, 6),
        )

        assertEquals(
            "before\n| 列 1 | 列 2 |\n| --- | --- |\n| 内容 1 | 内容 2 |",
            result.text,
        )
    }
}

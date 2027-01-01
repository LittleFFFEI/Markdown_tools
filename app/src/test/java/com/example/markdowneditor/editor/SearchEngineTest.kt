package com.example.markdowneditor.editor

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchEngineTest {
    @Test
    fun searchIsCaseInsensitiveByDefault() {
        val matches = SearchEngine.findAll("Markdown markdown", "MARKDOWN", false)

        assertEquals(listOf(TextRange(0, 8), TextRange(9, 17)), matches)
    }

    @Test
    fun searchCanMatchCase() {
        val matches = SearchEngine.findAll("AaA", "A", true)

        assertEquals(listOf(TextRange(0, 1), TextRange(2, 3)), matches)
    }

    @Test
    fun matchesDoNotOverlap() {
        val matches = SearchEngine.findAll("aaaa", "aa", true)

        assertEquals(listOf(TextRange(0, 2), TextRange(2, 4)), matches)
    }

    @Test
    fun emptyQueryHasNoMatches() {
        assertTrue(SearchEngine.findAll("text", "", false).isEmpty())
    }

    @Test
    fun replaceAllUsesOriginalMatchOffsets() {
        val text = "one two one"
        val matches = SearchEngine.findAll(text, "one", true)
        val result = SearchEngine.replaceAll(text, matches, "一")

        assertEquals("一 two 一", result.text)
        assertEquals(result.text.length, result.selectionStart)
    }
}

package com.example.markdowneditor.preview

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceScrollSyncTest {
    @Test
    fun mapsOffsetsToZeroBasedFractionalSourceLines() {
        val index = SourceLineIndex.create("abc\ndef\n\nxy")

        assertEquals(0f, index.sourceLineForOffset(0), TOLERANCE)
        assertEquals(1f / 3f, index.sourceLineForOffset(1), TOLERANCE)
        assertEquals(0.999f, index.sourceLineForOffset(3), TOLERANCE)
        assertEquals(1f, index.sourceLineForOffset(4), TOLERANCE)
        assertEquals(1f + 2f / 3f, index.sourceLineForOffset(6), TOLERANCE)
        assertEquals(2f, index.sourceLineForOffset(8), TOLERANCE)
        assertEquals(3f, index.sourceLineForOffset(9), TOLERANCE)
        assertEquals(3.5f, index.sourceLineForOffset(10), TOLERANCE)
    }

    @Test
    fun clampsOffsetsAndHandlesEmptyDocuments() {
        val empty = SourceLineIndex.create("")
        val oneLine = SourceLineIndex.create("ab")

        assertEquals(0f, empty.sourceLineForOffset(-10), TOLERANCE)
        assertEquals(0f, empty.sourceLineForOffset(10), TOLERANCE)
        assertEquals(0f, oneLine.sourceLineForOffset(-1), TOLERANCE)
        assertEquals(0.999f, oneLine.sourceLineForOffset(99), TOLERANCE)
    }

    @Test
    fun mapsPreviewSourceLinesBackToEditorLineStarts() {
        val index = SourceLineIndex.create("first\nsecond\nthird")

        assertEquals(0, index.lineStartOffsetForSourceLine(-2f))
        assertEquals(0, index.lineStartOffsetForSourceLine(0.9f))
        assertEquals(6, index.lineStartOffsetForSourceLine(1f))
        assertEquals(6, index.lineStartOffsetForSourceLine(1.75f))
        assertEquals(13, index.lineStartOffsetForSourceLine(99f))
        assertEquals(0, index.lineStartOffsetForSourceLine(Float.NaN))
    }

    companion object {
        private const val TOLERANCE = 0.0001f
    }
}

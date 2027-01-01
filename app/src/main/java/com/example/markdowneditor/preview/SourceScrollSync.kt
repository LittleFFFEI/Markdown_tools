package com.example.markdowneditor.preview

import kotlin.math.floor
import kotlin.math.max

data class SourceScrollAnchor(
    val sourceLine: Float,
    val viewportFraction: Float = SOURCE_VIEWPORT_FRACTION,
    val sequence: Long,
    val createdAtEpochMillis: Long = System.currentTimeMillis(),
)

internal const val SOURCE_VIEWPORT_FRACTION = 1f / 3f

internal class SourceLineIndex private constructor(
    private val lineStarts: IntArray,
    private val textLength: Int,
) {
    fun sourceLineForOffset(offset: Int): Float {
        val clampedOffset = offset.coerceIn(0, textLength)
        val searchResult = lineStarts.binarySearch(clampedOffset)
        val line = if (searchResult >= 0) searchResult else -searchResult - 2
        val safeLine = line.coerceIn(0, lineStarts.lastIndex)
        val lineStart = lineStarts[safeLine]
        val lineEnd = if (safeLine < lineStarts.lastIndex) {
            lineStarts[safeLine + 1] - 1
        } else {
            textLength
        }
        val lineLength = max(1, lineEnd - lineStart)
        val fraction = ((clampedOffset - lineStart).toFloat() / lineLength)
            .coerceIn(0f, 0.999f)
        return safeLine + fraction
    }

    fun lineStartOffset(line: Int): Int? = lineStarts.getOrNull(line)

    fun lineStartOffsetForSourceLine(sourceLine: Float): Int {
        if (!sourceLine.isFinite()) return 0
        val line = floor(sourceLine.coerceAtLeast(0f))
            .toInt()
            .coerceIn(0, lineStarts.lastIndex)
        return lineStarts[line]
    }

    companion object {
        fun create(text: CharSequence): SourceLineIndex {
            var starts = IntArray(32)
            var size = 1
            for (i in text.indices) {
                if (text[i] != '\n') continue
                if (size == starts.size) starts = starts.copyOf(size * 2)
                starts[size++] = i + 1
            }
            return SourceLineIndex(starts.copyOf(size), text.length)
        }
    }
}

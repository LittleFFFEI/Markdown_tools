package com.example.markdowneditor.editor

import androidx.compose.ui.text.TextRange

object SearchEngine {
    /** Non-overlapping literal matches. Keep one primitive offset per hit, even for dense queries. */
    fun findAll(
        text: String,
        query: String,
        matchCase: Boolean,
        checkCancelled: () -> Unit = {},
    ): List<TextRange> {
        if (query.isEmpty() || query.length > text.length) return emptyList()
        val matches = MatchList(query.length)
        // KMP also bounds the cost of a long query containing repeated characters.
        val prefix = IntArray(query.length)
        var matched = 0
        for (i in 1 until query.length) {
            if (i and 8191 == 0) checkCancelled()
            while (matched > 0 && !query[i].equals(query[matched], !matchCase)) {
                matched = prefix[matched - 1]
            }
            if (query[i].equals(query[matched], !matchCase)) matched++
            prefix[i] = matched
        }
        matched = 0
        for (i in text.indices) {
            if (i and 8191 == 0) checkCancelled()
            while (matched > 0 && !text[i].equals(query[matched], !matchCase)) {
                matched = prefix[matched - 1]
            }
            if (text[i].equals(query[matched], !matchCase)) matched++
            if (matched == query.length) {
                matches.append(i + 1 - matched)
                matched = 0
            }
        }
        return matches
    }

    private class MatchList(private val width: Int) : AbstractList<TextRange>(), RandomAccess {
        private var offsets = IntArray(32)
        override var size = 0
            private set

        fun append(start: Int) {
            if (size == offsets.size) offsets = offsets.copyOf(size * 2)
            offsets[size++] = start
        }

        override fun get(index: Int): TextRange {
            if (index !in indices) throw IndexOutOfBoundsException(index.toString())
            return TextRange(offsets[index], offsets[index] + width)
        }
    }

    fun replaceCurrent(
        text: String,
        match: TextRange,
        replacement: String,
    ): EditorValue {
        val start = minOf(match.start, match.end).coerceIn(0, text.length)
        val end = maxOf(match.start, match.end).coerceIn(start, text.length)
        val updated = text.replaceRange(start, end, replacement)
        val cursor = start + replacement.length
        return EditorValue(updated, cursor, cursor)
    }

    fun replaceAll(
        text: String,
        matches: List<TextRange>,
        replacement: String,
    ): EditorValue {
        if (matches.isEmpty()) return EditorValue(text, 0, 0)
        val builder = StringBuilder(text.length)
        var sourceOffset = 0
        matches.forEach { match ->
            val start = minOf(match.start, match.end)
            val end = maxOf(match.start, match.end)
            if (start < sourceOffset || end > text.length) return@forEach
            builder.append(text, sourceOffset, start)
            builder.append(replacement)
            sourceOffset = end
        }
        builder.append(text, sourceOffset, text.length)
        return EditorValue(builder.toString(), builder.length, builder.length)
    }
}

package com.example.markdowneditor.editor

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.ui.text.TextRange
import com.example.markdowneditor.data.TextCodec
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal data class Heading(val level: Int, val title: String, val offset: Int)

internal data class DocumentInfo(
    val headings: List<Heading>,
    val characters: Int,
    val words: Int,
    val line: Int,
    val column: Int,
)

/** A small source scanner for the outline and the editor. The preview uses markdown-it. */
internal object MarkdownStructure {
    private val atx = Regex("""^ {0,3}(#{1,6})[ \t]+(.+)$""")
    private val closingHashes = Regex("""[ \t]+#+$""")
    private val fence = Regex("""^ {0,3}(`{3,}|~{3,})""")
    private val prefix = Regex(
        """^([ \t]*(?:>[ \t]*)*)(?:(?:([-+*])|(\d{1,9})([.)]))[ \t]+(\[[ xX]\][ \t]+)?)?""",
    )
    private val unsafeName = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

    fun fileName(text: CharSequence, fallback: String): String {
        val first = text.subSequence(0, minOf(256, text.length)).toString().substringBefore('\n')
        val title = heading(first, 0)?.title ?: return fallback
        val safe = title.replace(unsafeName, " ").trim(' ', '.').take(60)
            .dropLastWhile { it.isHighSurrogate() }
        return if (safe.isEmpty()) fallback else "$safe.md"
    }

    private fun heading(line: String, offset: Int): Heading? {
        val match = atx.matchEntire(line) ?: return null
        val title = match.groupValues[2].trimEnd().replace(closingHashes, "").trim()
        if (title.isEmpty()) return null
        return Heading(match.groupValues[1].length, title, offset)
    }

    /** Pass the opening marker while inside a fenced block. */
    fun nextFence(line: String, open: String?): String? {
        val marker = fence.find(line)?.groupValues?.get(1) ?: return open
        if (open == null) return marker
        return if (marker.startsWith(open) && line.trim() == marker) null else open
    }

    suspend fun inspect(text: String, cursor: Int): DocumentInfo {
        val headings = ArrayList<Heading>()
        var open: String? = null
        var start = 0
        var line = 1
        var lineStart = 0
        var words = 0
        var insideWord = false
        var characters = 0
        var i = 0
        while (i <= text.length) {
            if (i and 4095 == 0) coroutineContext.ensureActive()
            if (i == text.length || text[i] == '\n') {
                val content = text.substring(start, i)
                open = nextFence(content, open)
                if (open == null) heading(content, start)?.let(headings::add)
                if (i < cursor) {
                    line++
                    lineStart = i + 1
                }
                start = i + 1
            }
            if (i == text.length) break
            val code = text.codePointAt(i)
            val isWord = Character.isLetterOrDigit(code)
            if (isWord && !insideWord) words++
            insideWord = isWord
            characters++
            i += Character.charCount(code)
        }
        return DocumentInfo(
            headings, characters, words, line,
            text.codePointCount(lineStart, cursor.coerceIn(lineStart, text.length)) + 1,
        )
    }

    /** Recheck the actual list marker before applying a preview task click. */
    fun taskMarker(text: String, start: Int, checked: Boolean): Int? {
        if (start !in text.indices || start > 0 && text[start - 1] != '\n') return null
        val line = text.substring(start, minOf(start + 512, text.length))
        val task = prefix.find(line)?.groups?.get(5) ?: return null
        val index = start + task.range.first + 1
        return index.takeIf { (text[it] != ' ') == checked }
    }

    /** Prefix for a single Enter, or an empty string to finish an empty item. */
    fun continuation(line: String): String? {
        val match = prefix.find(line) ?: return null
        val (indent, bullet, number, separator, task) = match.destructured
        if (bullet.isEmpty() && number.isEmpty() && '>' !in indent) return null
        if (match.value.length == line.length) return ""
        return when {
            bullet.isNotEmpty() -> indent + bullet + if (task.isEmpty()) " " else " [ ] "
            number.isNotEmpty() -> indent + (number.toInt() + 1).toString()
                .padStart(number.length, '0') + separator + if (task.isEmpty()) " " else " [ ] "
            else -> indent
        }
    }

    /** Returns an edit on the source before Enter. Both input widgets use the same rules. */
    data class LineEdit(val start: Int, val insert: String)

    fun onEnter(text: CharSequence, end: Int): LineEdit? {
        if (end <= 0 || end > text.length || end < text.length && text[end] != '\n') return null
        val start = text.lastIndexOf('\n', end - 1) + 1
        val next = continuation(text.subSequence(start, end).toString()) ?: return null
        var open: String? = null
        var pos = 0
        while (pos < start) {
            val newline = text.indexOf('\n', pos)
            if (newline < 0) break
            var first = pos
            while (first < minOf(pos + 3, newline) && text[first] == ' ') first++
            if (first < newline && (text[first] == '`' || text[first] == '~')) {
                open = nextFence(text.subSequence(pos, newline).toString(), open)
            }
            pos = newline + 1
        }
        if (open != null) return null
        return if (next.isEmpty()) LineEdit(start, "") else LineEdit(end, "\n$next")
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    val continueList = InputTransformation {
        // Normalize the inserted ranges only. A multiline paste stays a single undo step.
        var normalized = false
        for (i in changes.changeCount - 1 downTo 0) {
            val range = changes.getRange(i)
            for (pos in range.min until range.max) {
                if (charAt(pos) != '\r') continue
                val inserted = asCharSequence().subSequence(range.min, range.max).toString()
                replace(range.min, range.max, TextCodec.normalizeLineEndings(inserted))
                normalized = true
                break
            }
        }
        if (normalized || changes.changeCount != 1 || !originalSelection.collapsed) return@InputTransformation
        val change = changes.getRange(0)
        if (change.length != 1 || !changes.getOriginalRange(0).collapsed ||
            charAt(change.start) != '\n' || change.start == 0
        ) return@InputTransformation
        val edit = onEnter(originalText, change.start) ?: return@InputTransformation
        replace(edit.start, change.end, edit.insert)
        selection = TextRange(edit.start + edit.insert.length)
    }
}

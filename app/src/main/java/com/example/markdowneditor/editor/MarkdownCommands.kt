package com.example.markdowneditor.editor

import androidx.compose.ui.text.TextRange

enum class MarkdownCommandKind {
    HEADING,
    HEADING_2,
    HEADING_3,
    HEADING_4,
    HEADING_5,
    HEADING_6,
    BOLD,
    ITALIC,
    STRIKETHROUGH,
    INLINE_CODE,
    CODE_BLOCK,
    LINK,
    QUOTE,
    BULLET_LIST,
    TASK_LIST,
    ORDERED_LIST,
    INLINE_DOLLAR_MATH,
    INLINE_BRACKET_MATH,
    DISPLAY_DOLLAR_MATH,
    DISPLAY_BRACKET_MATH,
    TABLE,
}

object MarkdownCommands {
    fun apply(kind: MarkdownCommandKind, value: EditorValue): EditorValue = when (kind) {
        MarkdownCommandKind.HEADING -> toggleLinePrefix(value, "# ")
        MarkdownCommandKind.HEADING_2 -> toggleLinePrefix(value, "## ")
        MarkdownCommandKind.HEADING_3 -> toggleLinePrefix(value, "### ")
        MarkdownCommandKind.HEADING_4 -> toggleLinePrefix(value, "#### ")
        MarkdownCommandKind.HEADING_5 -> toggleLinePrefix(value, "##### ")
        MarkdownCommandKind.HEADING_6 -> toggleLinePrefix(value, "###### ")
        MarkdownCommandKind.BOLD -> wrap(value, "**", "**", "粗体")
        MarkdownCommandKind.ITALIC -> wrap(value, "*", "*", "斜体")
        MarkdownCommandKind.STRIKETHROUGH -> wrap(value, "~~", "~~", "删除线")
        MarkdownCommandKind.INLINE_CODE -> wrap(value, "`", "`", "代码")
        MarkdownCommandKind.CODE_BLOCK -> blockWrap(value, "```\n", "\n```", "代码")
        MarkdownCommandKind.LINK -> link(value)
        MarkdownCommandKind.QUOTE -> toggleLinePrefix(value, "> ")
        MarkdownCommandKind.BULLET_LIST -> toggleLinePrefix(value, "- ")
        MarkdownCommandKind.TASK_LIST -> toggleLinePrefix(value, "- [ ] ")
        MarkdownCommandKind.ORDERED_LIST -> toggleLinePrefix(value, "1. ")
        MarkdownCommandKind.INLINE_DOLLAR_MATH -> wrap(value, "$", "$", "x")
        MarkdownCommandKind.INLINE_BRACKET_MATH -> wrap(value, "\\(", "\\)", "x")
        MarkdownCommandKind.DISPLAY_DOLLAR_MATH -> blockWrap(value, "$$\n", "\n$$", "x")
        MarkdownCommandKind.DISPLAY_BRACKET_MATH -> blockWrap(value, "\\[\n", "\n\\]", "x")
        MarkdownCommandKind.TABLE -> insertTable(value)
    }

    private fun wrap(
        value: EditorValue,
        prefix: String,
        suffix: String,
        placeholder: String,
    ): EditorValue {
        val start = value.orderedStart
        val end = value.orderedEnd
        val body = if (value.hasSelection) value.text.substring(start, end) else placeholder
        if (value.hasSelection && start >= prefix.length &&
            value.text.startsWith(prefix, start - prefix.length) &&
            value.text.startsWith(suffix, end) &&
            // Italic inside bold is a distinct operation.
            !(prefix == "*" && value.text.getOrNull(start - 2) == '*' &&
                value.text.getOrNull(start - 3) != '*' && value.text.getOrNull(end + 1) == '*')
        ) {
            val from = start - prefix.length
            return EditorValue(
                value.text.replaceRange(from, end + suffix.length, body),
                from, from + body.length,
            )
        }
        val replacement = prefix + body + suffix
        val updated = value.text.replaceRange(start, end, replacement)
        val bodyStart = start + prefix.length
        return EditorValue(
            text = updated,
            selectionStart = bodyStart,
            selectionEnd = bodyStart + body.length,
        )
    }

    private fun blockWrap(
        value: EditorValue,
        prefix: String,
        suffix: String,
        placeholder: String,
    ): EditorValue {
        val start = value.orderedStart
        val end = value.orderedEnd
        val body = if (value.hasSelection) value.text.substring(start, end) else placeholder
        val leadingBreak = if (start > 0 && value.text[start - 1] != '\n') "\n" else ""
        val trailingBreak = if (end < value.text.length && value.text[end] != '\n') "\n" else ""
        val replacement = leadingBreak + prefix + body + suffix + trailingBreak
        val updated = value.text.replaceRange(start, end, replacement)
        val bodyStart = start + leadingBreak.length + prefix.length
        return EditorValue(updated, bodyStart, bodyStart + body.length)
    }

    private fun link(value: EditorValue): EditorValue {
        val start = value.orderedStart
        val end = value.orderedEnd
        val label = if (value.hasSelection) value.text.substring(start, end) else "链接文字"
        val url = "https://"
        val replacement = "[$label]($url)"
        val updated = value.text.replaceRange(start, end, replacement)
        return if (value.hasSelection) {
            val urlStart = start + label.length + 3
            EditorValue(updated, urlStart, urlStart + url.length)
        } else {
            EditorValue(updated, start + 1, start + 1 + label.length)
        }
    }

    private val heading = Regex("""^#{1,6}[ \t]+""")
    private val list = Regex("""^(?:[-+*](?:[ \t]+\[[ xX]])?|\d{1,9}[.)])[ \t]+""")

    private fun toggleLinePrefix(value: EditorValue, prefix: String): EditorValue {
        val range = selectedLineRange(value)
        val lines = value.text.substring(range.start, range.end).split('\n')
        val ordered = prefix == "1. "
        fun marker(line: String): String = when (prefix.first()) {
            '#' -> heading.find(line)?.value
            '>' -> "> ".takeIf { line.startsWith(it) }
            else -> list.find(line)?.value
        }.orEmpty()
        fun sameKind(found: String) = when {
            ordered -> found.firstOrNull()?.isDigit() == true
            prefix == "- [ ] " -> '[' in found
            prefix == "- " -> found.firstOrNull() in listOf('-', '+', '*') && '[' !in found
            else -> prefix.trimEnd() == found.trimEnd()
        }
        val remove = lines.any { it.isNotBlank() } &&
            lines.all { it.isBlank() || sameKind(marker(it.trimStart())) }
        var number = 1
        var cursor = value.orderedStart
        val transformed = lines.joinToString("\n") { line ->
            if (lines.size > 1 && line.isBlank()) return@joinToString line
            val body = line.trimStart()
            val indent = line.length - body.length
            val old = marker(body)
            val added = when {
                remove -> ""
                ordered -> "${number++}. "
                prefix == "- [ ] " && '[' in old -> old
                else -> prefix
            }
            if (!value.hasSelection) {
                cursor = maxOf(range.start + indent + added.length, cursor + added.length - old.length)
            }
            line.take(indent) + added + body.drop(old.length)
        }
        val updated = value.text.replaceRange(range.start, range.end, transformed)
        return if (value.hasSelection) {
            EditorValue(updated, range.start, range.start + transformed.length)
        } else EditorValue(updated, cursor, cursor)
    }

    private fun insertTable(value: EditorValue): EditorValue {
        val start = value.orderedStart
        val end = value.orderedEnd
        val template = buildString {
            if (start > 0 && value.text[start - 1] != '\n') append('\n')
            append("| 列 1 | 列 2 |\n")
            append("| --- | --- |\n")
            append("| 内容 1 | 内容 2 |")
            if (end < value.text.length && value.text[end] != '\n') append('\n')
        }
        val updated = value.text.replaceRange(start, end, template)
        val cellStart = start + template.indexOf("列 1")
        return EditorValue(updated, cellStart, cellStart + "列 1".length)
    }

    private fun selectedLineRange(value: EditorValue): TextRange {
        val start = value.orderedStart
        var end = value.orderedEnd
        if (end > start && end <= value.text.length && value.text[end - 1] == '\n') {
            end -= 1
        }
        val lineStart = value.text.lastIndexOf('\n', (start - 1).coerceAtLeast(0))
            .let { if (start == 0 || it < 0) 0 else it + 1 }
        val nextBreak = value.text.indexOf('\n', end.coerceAtMost(value.text.length))
        val lineEnd = if (nextBreak < 0) value.text.length else nextBreak
        return TextRange(lineStart, lineEnd)
    }
}

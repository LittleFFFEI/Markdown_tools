package com.example.markdowneditor.ui

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import com.example.markdowneditor.editor.MarkdownStructure

/**
 * Style the visible source without inserting or removing characters. Selection offsets, IME
 * composing ranges, the clipboard and the saved Markdown all refer to the same source text.
 */
internal class MarkdownSourceStyle(
    colors: ColorScheme,
    size: Int,
    private val wordWrap: Boolean,
) : OutputTransformation {
    private val marker = SpanStyle(color = colors.primary)
    private val muted = SpanStyle(color = colors.onSurfaceVariant)
    private val strong = SpanStyle(fontWeight = FontWeight.Bold)
    private val emphasis = SpanStyle(fontStyle = FontStyle.Italic)
    private val strike = SpanStyle(textDecoration = TextDecoration.LineThrough)
    private val link = SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline)
    private val mono = SpanStyle(
        color = colors.primary,
        fontFamily = FontFamily.Monospace,
        background = colors.surfaceVariant,
        fontSize = (size * 0.94).sp,
    )
    private val headings = listOf(1.50, 1.28, 1.16, 1.08, 1.0, 1.0).map {
        SpanStyle(fontWeight = FontWeight.Bold, fontSize = (size * it).sp)
    }

    override fun TextFieldBuffer.transformOutput() {
        if (length == 0) return
        // A paste may invalidate the old field before the native editor is mounted.
        // Avoid laying out the whole paste in that last frame. Only the view changes.
        if (needsNativeLayout(originalText, wordWrap)) {
            replace(0, length, "")
            return
        }
        val text = originalText.toString()
        var start = 0
        var fence: String? = null
        var budget = 600
        while (start < text.length && budget > 0) {
            val end = text.indexOf('\n', start).let { if (it == -1) text.length else it }
            if (end > start) {
                val block = text.substring(start, end)
                val previousFence = fence
                val trimmed = block.trimStart()
                val offset = end - trimmed.length
                if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                    fence = MarkdownStructure.nextFence(block, fence)
                }
                when {
                    previousFence != null || fence != null -> {
                        addStyle(mono, start, end)
                        budget--
                    }
                    trimmed.isNotEmpty() -> {
                        val hashes = if (trimmed[0] == '#') {
                            trimmed.take(7).takeWhile { it == '#' }.length
                        } else 0
                        when {
                            hashes in 1..6 && trimmed.getOrNull(hashes) == ' ' -> {
                                addStyle(headings[hashes - 1], offset, end)
                                addStyle(marker, offset, offset + hashes)
                                budget -= 2
                            }
                            trimmed.startsWith('>') -> {
                                addStyle(muted, offset, end)
                                addStyle(marker, offset, offset + 1)
                                budget -= 2
                            }
                            trimmed[0] in "-*+" && trimmed.getOrNull(1) == ' ' -> {
                                addStyle(marker, offset, offset + 1)
                                budget--
                            }
                        }
                        for (match in inline.findAll(block)) {
                            if (--budget < 0) break
                            val from = start + match.range.first
                            val to = start + match.range.last + 1
                            val style = when (text[from]) {
                                '`' -> mono
                                '~' -> strike
                                '[' -> link
                                '$' -> marker
                                else -> if (text[from + 1] == text[from]) strong else emphasis
                            }
                            addStyle(style, from, to)
                        }
                    }
                }
            }
            start = end + 1
        }
    }

    companion object {
        private const val STYLE_LIMIT = 32 * 1024
        private const val PARAGRAPH_LIMIT = 600
        private const val UNWRAPPED_LIMIT = 1024

        fun needsNativeLayout(text: CharSequence, wordWrap: Boolean): Boolean {
            if (text.length > STYLE_LIMIT) return true
            if (text.length < PARAGRAPH_LIMIT) return false
            val source = text.toString()
            var start = 0
            var paragraphs = 1
            while (true) {
                val end = source.indexOf('\n', start)
                if (end == -1) return !wordWrap && source.length - start > UNWRAPPED_LIMIT
                if (++paragraphs > PARAGRAPH_LIMIT || !wordWrap && end - start > UNWRAPPED_LIMIT) {
                    return true
                }
                start = end + 1
            }
        }

        // Bounded runs keep partially typed delimiters cheap to match.
        private val inline = Regex(
            """`[^`]{1,256}`|\*\*[^*]{1,256}\*\*|__[^_]{1,256}__|~~[^~]{1,256}~~""" +
                """|\*[^*\s][^*]{0,255}\*|\[[^\[\]]{1,128}]\([^) ]{1,384}\)|\$[^$]{1,192}\$""",
        )
    }
}

package com.example.markdowneditor.editor

import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditingBehaviorTest {
    @Test
    fun textChangesCanBeSentAsIndependentUtf8Strings() {
        val samples = listOf("", "甲", "😀", "😄", "🐀", "𠀀", "😁😀", "😀\n乙", "abc🙂XYZ")
        for (a in samples) for (b in samples) {
            val original = "序${a}结"
            val updated = "序${b}结"
            val delta = TextChange.between(original, updated)
            val insert = updated.substring(delta.start, delta.newEnd)
            assertEquals(insert, insert.encodeToByteArray().decodeToString())
            assertEquals(updated, original.replaceRange(delta.start, delta.oldEnd, insert))
            assertTrue(original.getOrNull(delta.start)?.isLowSurrogate() != true)
            assertTrue(original.getOrNull(delta.oldEnd)?.isLowSurrogate() != true)
        }
    }

    @Test
    fun lineCommandsWorkOnEmptyLinesAndKeepACollapsedCursor() {
        for ((command, marker) in listOf(
            MarkdownCommandKind.HEADING to "# ",
            MarkdownCommandKind.HEADING_3 to "### ",
            MarkdownCommandKind.QUOTE to "> ",
            MarkdownCommandKind.BULLET_LIST to "- ",
            MarkdownCommandKind.ORDERED_LIST to "1. ",
            MarkdownCommandKind.TASK_LIST to "- [ ] ",
        )) {
            val original = EditorValue("first\n\nlast", 6, 6)
            val value = MarkdownCommands.apply(command, original)
            assertEquals(EditorValue("first\n$marker\nlast", 6 + marker.length, 6 + marker.length), value)
            assertEquals(original, MarkdownCommands.apply(command, value))
        }
    }

    @Test
    fun switchHeadingAndListKindsWithoutStackingPrefixes() {
        assertEquals(
            EditorValue("## note", 5, 5),
            MarkdownCommands.apply(MarkdownCommandKind.HEADING_2, EditorValue("# note", 4, 4)),
        )
        val original = "  - one\n  - [x] two\n\nthree"
        val ordered = MarkdownCommands.apply(
            MarkdownCommandKind.ORDERED_LIST, EditorValue(original, original.length, 0),
        )
        assertEquals("  1. one\n  2. two\n\n3. three", ordered.text)
    }

    @Test
    fun togglingTheSameInlineCommandUnwrapsOnlyTheSelectedBody() {
        val value = EditorValue("甲乙丙", 1, 2)
        for (command in listOf(
            MarkdownCommandKind.BOLD, MarkdownCommandKind.ITALIC, MarkdownCommandKind.INLINE_CODE,
            MarkdownCommandKind.STRIKETHROUGH, MarkdownCommandKind.INLINE_DOLLAR_MATH,
            MarkdownCommandKind.INLINE_BRACKET_MATH,
        )) {
            val wrapped = MarkdownCommands.apply(command, value)
            assertEquals(value, MarkdownCommands.apply(command, wrapped))
        }
        val bold = MarkdownCommands.apply(MarkdownCommandKind.BOLD, value)
        assertEquals("甲***乙***丙", MarkdownCommands.apply(MarkdownCommandKind.ITALIC, bold).text)
    }

    @Test
    fun taskClicksOnlyChangeTheExpectedListMarker() {
        val text = "标题\n>  2. [X] 已完成\n  - [ ] 下一项"
        val done = text.indexOf('>')
        val todo = text.indexOf("  -")
        assertEquals(text.indexOf('X'), MarkdownStructure.taskMarker(text, done, checked = true))
        assertEquals(text.indexOf("[ ]") + 1, MarkdownStructure.taskMarker(text, todo, checked = false))
        assertNull(MarkdownStructure.taskMarker(text, done, checked = false))
        assertNull(MarkdownStructure.taskMarker(text, 0, checked = true))
        assertNull(MarkdownStructure.taskMarker(text, todo + 1, checked = false))
        assertNull(MarkdownStructure.taskMarker("笔记 - [ ] 不是任务", 0, checked = false))
        assertNull(MarkdownStructure.taskMarker("`- [x]`", 0, checked = true))
    }

    @Test
    fun enterContinuesIndentationQuotesTasksAndNumbers() {
        assertEquals("- ", MarkdownStructure.continuation("- 文字"))
        assertEquals("  - [ ] ", MarkdownStructure.continuation("  - [x] done"))
        assertEquals("> 010. ", MarkdownStructure.continuation("> 009. nested"))
        assertEquals("3) ", MarkdownStructure.continuation("2) two"))
        assertEquals("> ", MarkdownStructure.continuation("> quote"))
        assertEquals("", MarkdownStructure.continuation("- [ ] "))
        assertEquals("", MarkdownStructure.continuation("1. "))
        assertNull(MarkdownStructure.continuation("2026.01.01"))
        assertNull(MarkdownStructure.continuation("  usual text"))
    }

    @Test
    fun outlineIgnoresFencesAndCountsUnicodeCodePoints() = runBlocking {
        val text = "# 标题 ##\n```kt\n## ignore\n```\n~~~\n# hidden\n~~~\n### 结论\n😀字"
        val info = MarkdownStructure.inspect(text, text.length)
        assertEquals(listOf(
            Heading(1, "标题", 0), Heading(3, "结论", text.indexOf("###")),
        ), info.headings)
        assertEquals(text.length - 1, info.characters)
        assertEquals(9, info.line)
        assertEquals(3, info.column)
        assertEquals(6, info.words)
    }

    @Test
    fun firstHeadingProducesASafeSaveSuggestion() {
        assertEquals("读书 笔记.md", MarkdownStructure.fileName("# 读书/笔记\n正文", "新文档.md"))
        assertEquals("新文档.md", MarkdownStructure.fileName("非标题\n# 标题", "新文档.md"))
        assertEquals("新文档.md", MarkdownStructure.fileName("# ..", "新文档.md"))
        assertTrue(MarkdownStructure.fileName("# " + "字".repeat(59) + "😀", "a.md")
            .none { it.isSurrogate() })
    }

    @Test
    fun repetitiveQueriesAndDenseMatchesKeepCorrectOffsets() {
        val text = "a".repeat(500_000) + "B"
        val query = "a".repeat(16_000) + "b"
        assertEquals(listOf(TextRange(484_000, 500_001)), SearchEngine.findAll(text, query, false))
        val all = SearchEngine.findAll(text, "a", true)
        assertEquals(500_000, all.size)
        assertEquals(TextRange(499_999, 500_000), all.last())
        assertEquals("B", SearchEngine.replaceAll(text, all, "").text)
    }
}

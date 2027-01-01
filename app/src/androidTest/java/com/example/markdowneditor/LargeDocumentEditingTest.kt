package com.example.markdowneditor

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.markdowneditor.viewmodel.EditorAction
import com.example.markdowneditor.viewmodel.EditorViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Includes Compose text layout and input, separate from the WebView-only preview test. */
@RunWith(AndroidJUnit4::class)
class LargeDocumentEditingTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun editMiddleAndEndAndUndo() {
        val vm = rule.runOnIdle { ViewModelProvider(rule.activity)[EditorViewModel::class.java] }
        rule.waitUntil(5000) { vm.uiState.value.initialized }
        rule.runOnIdle { vm.dispatch(EditorAction.DiscardDraft) }
        val size = InstrumentationRegistry.getArguments().getString("editorChars")?.toInt() ?: 100 * 1024
        val line = "Paragraph for large document layout with **bold** and text.\n"
        val document = line.repeat(size / line.length) + "END"
        val field = rule.onNodeWithTag("markdown_editor")
        val start = SystemClock.elapsedRealtime()
        field.performTextInput(document)
        rule.waitForIdle()
        val inserted = SystemClock.elapsedRealtime()
        val input = rule.runOnIdle {
            val native = requireNotNull(findEditor(rule.activity.window.decorView)) { "Missing native editor" }
            assertEquals(document, native.text.toString())
            assertTrue("Focus must follow a paste", native.hasFocus())
            native.setSelection(document.length / 2)
            native
        }
        rule.waitForIdle()
        val selected = SystemClock.elapsedRealtime()
        rule.runOnIdle { input.onCreateInputConnection(EditorInfo())!!.commitText("甲", 1) }
        rule.waitForIdle()
        val typed = SystemClock.elapsedRealtime()
        assertEquals(document.length + 1, vm.editorState.text.length)
        assertEquals('甲', vm.editorState.text[document.length / 2])
        assertEquals(TextRange(document.length / 2 + 1), vm.editorState.selection)
        rule.runOnIdle { vm.dispatch(EditorAction.Undo) }
        rule.waitForIdle()
        assertEquals(document, vm.editorState.text.toString())
        rule.runOnIdle {
            assertEquals(document, input.text.toString())
            input.setSelection(document.length)
            input.onCreateInputConnection(EditorInfo())!!.commitText("乙", 1)
        }
        rule.waitForIdle()
        assertEquals("END乙", vm.editorState.text.toString().takeLast(4))
        Log.i("EditorPerformance", "chars=${document.length} pasteMs=${inserted-start} " +
            "selectMs=${selected-inserted} typeMs=${typed-selected} pssKiB=${Debug.getPss()}")
        rule.runOnIdle { vm.dispatch(EditorAction.NewDocument) }
    }

    @Test
    fun mixedLineEndingsPasteBecomesOneUndoableEditInBothWidgets() {
        val vm = rule.runOnIdle { ViewModelProvider(rule.activity)[EditorViewModel::class.java] }
        rule.waitUntil(5000) { vm.uiState.value.initialized }
        rule.runOnIdle { vm.dispatch(EditorAction.DiscardDraft) }
        val pasted = "甲\r\n乙\r丙\n😀"
        val expected = "甲\n乙\n丙\n😀"
        val editor = rule.onNodeWithTag("markdown_editor")
        editor.performTextInput(pasted)
        rule.runOnIdle {
            assertEquals(expected, vm.editorState.text.toString())
            assertEquals(TextRange(expected.length), vm.editorState.selection)
            vm.dispatch(EditorAction.Undo)
        }
        rule.runOnIdle { assertEquals("", vm.editorState.text.toString()) }
        val base = "line\n".repeat(8000)
        editor.performTextInput(base)
        val input = rule.runOnIdle { requireNotNull(findEditor(rule.activity.window.decorView)) }
        rule.runOnIdle { input.onCreateInputConnection(EditorInfo())!!.commitText(pasted, 1) }
        rule.runOnIdle {
            assertEquals(base + expected, input.text.toString())
            assertEquals(base + expected, vm.editorState.text.toString())
            assertEquals(TextRange(base.length + expected.length), vm.editorState.selection)
            vm.dispatch(EditorAction.Undo)
        }
        rule.runOnIdle {
            assertEquals(base, input.text.toString())
            assertEquals(base, vm.editorState.text.toString())
            vm.dispatch(EditorAction.NewDocument)
        }
    }

    @Test
    fun nativeEditingKeepsImeCompositionCommandUndoListsAndSearchInSync() {
        val vm = rule.runOnIdle { ViewModelProvider(rule.activity)[EditorViewModel::class.java] }
        rule.waitUntil(5000) { vm.uiState.value.initialized }
        rule.runOnIdle { vm.dispatch(EditorAction.DiscardDraft) }
        val base = "line\n".repeat(8000) + "- [x] "
        rule.onNodeWithTag("markdown_editor").performTextInput(base)
        val input = rule.runOnIdle { requireNotNull(findEditor(rule.activity.window.decorView)) }
        val connection = rule.runOnIdle { input.onCreateInputConnection(EditorInfo())!! }
        fun checkSource(expected: String) {
            rule.runOnIdle {
                assertEquals(expected, input.text.toString())
                assertEquals(expected, vm.editorState.text.toString())
                assertEquals(TextRange(input.selectionStart, input.selectionEnd), vm.editorState.selection)
            }
        }
        rule.runOnIdle { connection.setComposingText("pi", 1) }
        checkSource(base + "pi")
        rule.runOnIdle { connection.setComposingText("pin", 1) }
        rule.runOnIdle { connection.commitText("拼写", 1) }
        checkSource(base + "拼写")
        rule.runOnIdle { connection.commitText("\n", 1) }
        checkSource(base + "拼写\n- [ ] ")
        rule.runOnIdle { connection.commitText("\n", 1) }
        checkSource(base + "拼写\n")
        rule.runOnIdle { vm.dispatch(EditorAction.Undo) }
        checkSource(base + "拼写\n- [ ] ")
        rule.runOnIdle { vm.dispatch(EditorAction.Redo) }
        checkSource(base + "拼写\n")
        rule.runOnIdle {
            vm.dispatch(EditorAction.SetSearchVisible(true))
            vm.dispatch(EditorAction.SetSearchQuery("拼写"))
        }
        rule.waitUntil(5000) { vm.uiState.value.search.matches.size == 1 }
        rule.runOnIdle {
            assertEquals(base.length, input.selectionStart)
            assertEquals(base.length + 2, input.selectionEnd)
            vm.dispatch(EditorAction.SetReplacement("校对"))
            vm.dispatch(EditorAction.ReplaceCurrent)
        }
        checkSource(base + "校对\n")
        rule.runOnIdle {
            vm.dispatch(EditorAction.SetSearchVisible(false))
            vm.dispatch(EditorAction.NewDocument)
        }
    }

    @Test
    fun denseLinesAndWideUnwrappedTextRemainReachable() {
        val vm = rule.runOnIdle { ViewModelProvider(rule.activity)[EditorViewModel::class.java] }
        rule.waitUntil(5000) { vm.uiState.value.initialized }
        rule.runOnIdle { vm.dispatch(EditorAction.DiscardDraft) }
        val tall = "x\n".repeat(6500) + "the end"
        rule.onNodeWithTag("markdown_editor").performTextInput(tall)
        val input = rule.runOnIdle { requireNotNull(findEditor(rule.activity.window.decorView)) }
        rule.runOnIdle {
            assertEquals(tall, input.text.toString())
            assertTrue("Expected to see the last line after paste", input.scrollY > 0)
            vm.dispatch(EditorAction.NewDocument)
            vm.dispatch(EditorAction.SetWordWrap(false))
        }
        try {
            rule.waitUntil(5000) { !vm.uiState.value.preferences.wordWrap }
            val wide = "ABCD".repeat(7000) + " the end"
            rule.onNodeWithTag("markdown_editor").performTextInput(wide)
            val single = rule.runOnIdle { requireNotNull(findEditor(rule.activity.window.decorView)) }
            rule.runOnIdle {
                assertEquals(wide, single.text.toString())
                assertEquals(1, single.lineCount)
                assertTrue("Expected to see the end of the line", single.scrollX > 0)
            }
        } finally {
            rule.runOnIdle {
                vm.dispatch(EditorAction.SetWordWrap(true))
                vm.dispatch(EditorAction.NewDocument)
            }
            rule.waitUntil(5000) { vm.uiState.value.preferences.wordWrap }
        }
    }

    private fun findEditor(view: View): EditText? {
        if (view is EditText) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findEditor(view.getChildAt(i))?.let { return it }
        }
        return null
    }
}

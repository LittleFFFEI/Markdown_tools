package com.example.markdowneditor

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.EditText
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextRange
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.markdowneditor.model.RecentDocument
import com.example.markdowneditor.viewmodel.EditorViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun waitForIme(visible: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        composeRule.waitUntil(8_000) {
            var current = false
            instrumentation.runOnMainSync {
                current = composeRule.activity.window.decorView.rootWindowInsets
                    ?.isVisible(WindowInsets.Type.ime()) == true
            }
            current == visible
        }
        SystemClock.sleep(330)
    }

    private fun pressSystemBack() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.waitForIdle()
    }

    @Test
    fun backDismissesTheImeBeforeExitOrFind() {
        dismissPendingDraftIfPresent()
        val source = composeRule.onNodeWithTag("markdown_editor")
        source.performTouchInput { click() }
        waitForIme(true)
        source.performTextInput("draft")
        val vm = editorModel()
        composeRule.waitUntil(5_000) { vm.uiState.value.isModified }
        // Allow the dirty-state back callback to be registered after the IME callback.
        composeRule.waitForIdle()
        SystemClock.sleep(500)
        pressSystemBack()
        waitForIme(false)
        composeRule.onNodeWithText("退出编辑器？").assertDoesNotExist()
        assertContent("draft")
        pressSystemBack()
        composeRule.onNodeWithText("退出编辑器？").assertExists()
        composeRule.onNodeWithText("取消").performClick()
        composeRule.onNodeWithContentDescription("更多").performClick()
        composeRule.onNodeWithText("查找与替换").performClick()
        val field = composeRule.onNodeWithTag("find_input")
        field.performTouchInput { click() }
        waitForIme(true)
        field.performTextReplacement("draft")
        pressSystemBack()
        waitForIme(false)
        field.assertExists()
        pressSystemBack()
        waitForTag("find_input", false)
        assertContent("draft")
    }

    @Test
    fun backClosesTheKeyboardBeforeTheLibraryFilter() {
        dismissPendingDraftIfPresent()
        val repository = (composeRule.activity.application as MarkdownEditorApplication)
            .container.recentDocumentsRepository
        val uri = "content://markdown-editor-test/document/ime.md"
        runBlocking { repository.record(RecentDocument(uri, "ime.md", System.currentTimeMillis(), null)) }
        try {
            composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.library_title))
                .performClick()
            waitForTag("library_screen", true)
            composeRule.onNodeWithTag("library_section_recent").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithContentDescription("查找").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithContentDescription("查找").performClick()
            val field = composeRule.onNodeWithTag("library_filter")
            field.performTouchInput { click() }
            waitForIme(true)
            field.performTextReplacement("ime")
            pressSystemBack()
            waitForIme(false)
            field.assertExists()
            pressSystemBack()
            waitForTag("library_filter", false)
            composeRule.onNodeWithTag("library_screen").assertExists()
        } finally {
            runBlocking { repository.remove(uri) }
        }
    }

    @Test
    fun editorIsVisibleOnLaunch() {
        dismissPendingDraftIfPresent()
        composeRule.onNodeWithTag("markdown_editor").assertExists()
    }

    @Test
    fun documentLibraryOpensAndAllSectionsAreReachable() {
        dismissPendingDraftIfPresent()
        composeRule.onNodeWithContentDescription(
            composeRule.activity.getString(R.string.library_title),
        ).performClick()

        waitForTag("library_screen", present = true)
        composeRule.onNodeWithTag("library_sections").assertExists()
        composeRule.onNodeWithTag("library_section_recent").performClick()
        waitForTag("library_recent_empty", present = true)
        composeRule.onNodeWithTag("library_section_trash").performClick()
        waitForTag("library_trash_empty", present = true)
        composeRule.onNodeWithTag("library_back_to_editor").performClick()
        waitForTag("markdown_editor", present = true)
    }

    @Test
    fun editorAndModeSurviveRotationAfterChineseInput() {
        dismissPendingDraftIfPresent()
        composeRule.activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        composeRule.waitUntil(10_000) {
            composeRule.activity.resources.configuration.orientation ==
                Configuration.ORIENTATION_PORTRAIT
        }
        composeRule.onNodeWithTag("markdown_editor")
            .performTextInput("# 测试\n\n行内公式：\$x^2\$。")

        composeRule.onNodeWithContentDescription("预览").performClick()
        composeRule.onNodeWithTag("markdown_preview").assertExists()

        composeRule.activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        composeRule.waitUntil(10_000) {
            composeRule.activity.resources.configuration.orientation ==
                Configuration.ORIENTATION_LANDSCAPE
        }
        composeRule.onNodeWithTag("markdown_preview").assertExists()

        composeRule.onNodeWithContentDescription("编辑").performClick()
        waitForTag("markdown_editor", present = true)
        composeRule.onNodeWithTag("markdown_editor")
            .assert(
                SemanticsMatcher("editable text contains Chinese Markdown") { node ->
                    runCatching {
                        node.config[SemanticsProperties.EditableText]
                            .text
                            .contains("行内公式")
                    }.getOrDefault(false)
                },
            )
        composeRule.activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    @Test
    fun landscapeControlsCollapseAndRevealIndependently() {
        dismissPendingDraftIfPresent()
        composeRule.activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        composeRule.waitUntil(10_000) {
            composeRule.activity.resources.configuration.orientation ==
                Configuration.ORIENTATION_LANDSCAPE
        }
        waitForTag("top_controls", present = true)
        waitForTag("bottom_controls", present = true)

        composeRule.onNodeWithTag("markdown_editor")
            .performTouchInput { click() }
        waitForTag("top_controls", present = false)
        waitForTag("bottom_controls", present = false)
        composeRule.onNodeWithTag("top_edge_reveal").assertExists()
        composeRule.onNodeWithTag("bottom_edge_reveal").assertExists()
        composeRule.activity.runOnUiThread {
            WindowCompat.getInsetsController(
                composeRule.activity.window,
                composeRule.activity.window.decorView,
            ).hide(WindowInsetsCompat.Type.ime())
        }
        SystemClock.sleep(250)

        composeRule.onNodeWithTag("top_edge_reveal")
            .performTouchInput { click() }
        waitForTag("top_controls", present = true)
        waitForTag("bottom_controls", present = false)
        SystemClock.sleep(250)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("markdown_editor")
            .performTouchInput { click() }
        waitForTag("top_controls", present = false)
        composeRule.onNodeWithTag("bottom_edge_reveal")
            .performTouchInput { click() }
        waitForTag("bottom_controls", present = true)
        waitForTag("top_controls", present = false)

        composeRule.activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        composeRule.waitUntil(10_000) {
            composeRule.activity.resources.configuration.orientation ==
                Configuration.ORIENTATION_PORTRAIT
        }
        waitForTag("top_controls", present = true)
        waitForTag("bottom_controls", present = true)
        composeRule.activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    @Test
    fun splitEditorScrollDrivesPreviewBySourcePosition() = checkSplitScroll(180, native = true)

    @Test
    fun styledEditorScrollDrivesPreviewBySourcePosition() = checkSplitScroll(100, native = false)

    private fun checkSplitScroll(sections: Int, native: Boolean) {
        dismissPendingDraftIfPresent()
        composeRule.activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        composeRule.waitUntil(10_000) {
            composeRule.activity.resources.configuration.orientation ==
                Configuration.ORIENTATION_PORTRAIT
        }
        composeRule.onNodeWithContentDescription("分屏").performClick()
        val source = buildString {
            repeat(sections) { index ->
                append("## 第 $index 节\n\n")
                append("第 $index 节正文，用于验证源码位置同步滚动。\n\n")
            }
        }
        composeRule.onNodeWithTag("markdown_editor").performTextInput(source)
        assertContent(source)
        val field = composeRule.onNodeWithTag("markdown_editor")
        val nativeInput = composeRule.runOnIdle {
            findView<EditText>(composeRule.activity.window.decorView)
        }
        org.junit.Assert.assertEquals(native, nativeInput != null)
        if (nativeInput == null) {
            field.assert(SemanticsMatcher("all sections are editable") { node ->
                node.config[SemanticsProperties.EditableText].text == source
            })
        } else {
            composeRule.runOnIdle { org.junit.Assert.assertEquals(source, nativeInput.text.toString()) }
        }
        fun jumpTo(offset: Int) {
            if (nativeInput == null) field.performTextInputSelection(TextRange(offset))
            else composeRule.runOnIdle {
                nativeInput.setSelection(offset)
                nativeInput.bringPointIntoView(offset)
            }
        }
        val webView = waitForWebView()
        waitForJavaScript(
            webView,
            "document.querySelectorAll('[data-source-start]').length >= ${sections * 2}",
        )
        jumpTo(0)
        waitForJavaScript(webView, "Number(document.documentElement.dataset.scrollSourceLine) < 5")

        repeat(3) {
            composeRule.onNodeWithTag("markdown_editor")
                .performTouchInput { swipeUp(durationMillis = 500) }
        }
        waitForJavaScript(
            webView,
            "Number(document.documentElement.dataset.scrollSourceLine) > 5",
        )

        // Scrolling leaves the cursor at zero. Move it first so both jumps change selection.
        jumpTo(source.length)
        waitForJavaScript(
            webView,
            "Number(document.documentElement.dataset.scrollSourceLine) > ${sections * 4 - 16}",
        )
        jumpTo(0)
        waitForJavaScript(
            webView,
            "Number(document.documentElement.dataset.scrollSourceLine) < 5",
        )
        composeRule.activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    @Test
    fun modeNavigationKeepsEditorAndPreviewAtTheSameSourcePosition() {
        dismissPendingDraftIfPresent()
        composeRule.activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        composeRule.waitUntil(10_000) {
            composeRule.activity.resources.configuration.orientation ==
                Configuration.ORIENTATION_PORTRAIT
        }
        composeRule.onNodeWithTag("markdown_editor").assertExists()
        composeRule.onNodeWithTag("markdown_preview").assertDoesNotExist()

        val source = buildString {
            repeat(80) { index ->
                append("## Section $index\n\n")
                append("Paragraph $index\n\n")
            }
        }
        composeRule.onNodeWithTag("markdown_editor").performTextInput(source)
        val previewTargetOffset = source.indexOf("Paragraph 40")
        composeRule.onNodeWithTag("markdown_editor")
            .performTextInputSelection(TextRange(previewTargetOffset))

        composeRule.onNodeWithContentDescription(
            composeRule.activity.getString(R.string.mode_preview),
        ).performClick()
        waitForTag("markdown_preview", present = true)
        val webView = waitForWebView()
        waitForJavaScript(
            webView,
            """
            Math.abs(
              Number(document.documentElement.dataset.scrollSourceLine) - 162
            ) < 1
            """.trimIndent(),
        )
        waitForJavaScript(
            webView,
            """
            [...document.querySelectorAll(
              'p[data-source-start][data-source-end]'
            )].some(
              (element) => element.textContent.trim() === 'Paragraph 10'
            )
            """.trimIndent(),
        )

        val editorTargetOffset = source.indexOf("Paragraph 10")
        val doubleClickDispatched = evaluateJavaScript(
            webView,
            """
            (() => {
              const block = [...document.querySelectorAll(
                'p[data-source-start][data-source-end]'
              )].find(
                (element) => element.textContent.trim() === 'Paragraph 10'
              );
              if (!block) return false;
              block.scrollIntoView({ block: 'center' });
              const rect = block.getBoundingClientRect();
              block.dispatchEvent(new MouseEvent('dblclick', {
                bubbles: true,
                cancelable: true,
                clientX: rect.left + rect.width / 2,
                clientY: rect.top + rect.height / 2
              }));
              return true;
            })()
            """.trimIndent(),
        )
        if (doubleClickDispatched != "true") {
            throw AssertionError("Could not find the target preview paragraph")
        }

        waitForTag("markdown_editor", present = true)
        composeRule.onNodeWithTag("markdown_editor").assert(
            SemanticsMatcher("cursor moved to the double-clicked source line") { node ->
                runCatching {
                    node.config[SemanticsProperties.TextSelectionRange].start ==
                        editorTargetOffset
                }.getOrDefault(false)
            },
        )
        composeRule.activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    @Test
    fun editingAndUndoDoNotStartAPreview() {
        dismissPendingDraftIfPresent()
        composeRule.onNodeWithContentDescription("撤销").assertIsNotEnabled()
        val input = composeRule.onNodeWithTag("markdown_editor")
        input.performTextInput("中文")
        input.performTextInputSelection(TextRange(0, 2))
        composeRule.onNodeWithContentDescription("粗体").performClick()
        assertContent("**中文**")
        composeRule.onNodeWithContentDescription("撤销").performClick()
        assertContent("中文")
        composeRule.onNodeWithContentDescription("重做").performClick()
        assertContent("**中文**")
        composeRule.runOnIdle {
            check(findView<WebView>(composeRule.activity.window.decorView) == null)
        }
    }

    @Test
    fun listEnterAndEmptyItemExitDoNotRewriteCodeFences() {
        dismissPendingDraftIfPresent()
        val input = composeRule.onNodeWithTag("markdown_editor")
        input.performTextInput("1. 第一项")
        input.performTextInput("\n")
        assertContent("1. 第一项\n2. ")
        input.performTextInput("\n")
        assertContent("1. 第一项\n")
        input.performTextInput("```\n- literal")
        input.performTextInput("\n")
        assertContent("1. 第一项\n```\n- literal\n")
    }

    @Test
    fun findAndReplaceAreAvailableWithoutHorizontalScrolling() {
        dismissPendingDraftIfPresent()
        val input = composeRule.onNodeWithTag("markdown_editor")
        input.performTextInput("一二一二一")
        composeRule.onNodeWithContentDescription("更多").performClick()
        composeRule.onNodeWithText("查找与替换").performClick()
        composeRule.onNodeWithTag("find_input").performTextReplacement("一")
        composeRule.waitUntil(5000) {
            composeRule.onAllNodesWithText("1/3").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("下一个").performClick()
        composeRule.onNodeWithText("2/3").assertExists()
        composeRule.onNodeWithContentDescription("替换").performClick()
        composeRule.onNodeWithTag("replacement_input").performTextReplacement("三")
        composeRule.onNodeWithText("替换").performClick()
        assertContent("一二三二一")
        composeRule.waitUntil(5000) {
            composeRule.onAllNodesWithText("2/2").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("全部替换").performClick()
        val vm = editorModel()
        composeRule.waitUntil(5000) { vm.editorState.text.toString() == "三二三二三" }
        composeRule.onNodeWithContentDescription("关闭").performClick()
        assertContent("三二三二三")
        composeRule.onNodeWithContentDescription("撤销").performClick()
        assertContent("一二三二一")
    }

    @Test
    fun outlineJumpsToAHeadingAndNeverListsFencedCode() {
        dismissPendingDraftIfPresent()
        val text = "# 第一节\n\n```\n# code\n```\n\n## 结尾"
        composeRule.onNodeWithTag("markdown_editor").performTextInput(text)
        composeRule.onNodeWithText("未命名.md").performClick()
        waitForTag("outline", true)
        composeRule.onNodeWithText("code").assertDoesNotExist()
        composeRule.onNodeWithText("结尾").performClick()
        waitForTag("document_info", false)
        val vm = editorModel()
        composeRule.waitUntil(5000) { vm.editorState.selection == TextRange(text.indexOf("##")) }
    }

    @Test
    fun previewTaskChangesOneMarkerKeepsScrollAndCanBeUndone() {
        dismissPendingDraftIfPresent()
        val source = "段落\n\n".repeat(30) + "- [x] 已完成\n- [ ] 待办\n\n" + "结尾\n\n".repeat(30)
        val input = composeRule.onNodeWithTag("markdown_editor")
        input.performTextInput(source)
        input.performTextInputSelection(TextRange.Zero)
        val vm = editorModel()
        composeRule.onNodeWithContentDescription("预览").performClick()
        val web = waitForWebView()
        waitForJavaScript(web, "document.querySelectorAll('.task-toggle').length === 2 && " +
            "!!document.documentElement.dataset.scrollSequence")
        evaluateJavaScript(web, """
            document.querySelector('li[data-task="open"]').scrollIntoView({block:'center'});
            window.taskY = window.scrollY;
        """.trimIndent())
        waitForJavaScript(web, "window.scrollY > 200")
        SystemClock.sleep(90)
        evaluateJavaScript(web, "document.querySelector('li[data-task=open] .task-toggle').click()")
        val changed = source.replace("[ ]", "[x]")
        composeRule.waitUntil(5000) { vm.editorState.text.toString() == changed }
        waitForJavaScript(web, "document.querySelectorAll('li[data-task=done]').length === 2")
        SystemClock.sleep(120)
        check(evaluateJavaScript(web, "Math.abs(window.taskY - window.scrollY) < 6") == "true")
        check(vm.editorState.selection == TextRange.Zero)
        composeRule.onNodeWithContentDescription("编辑").performClick()
        composeRule.onNodeWithContentDescription("撤销").performClick()
        assertContent(source)
    }

    @Test
    fun taskAndDoubleTapOnDistantPreviewPageUseGlobalOffsets() {
        dismissPendingDraftIfPresent()
        val vm = editorModel()
        val source = buildString {
            repeat(1350) { i -> append("## Part $i\n\n- [ ] task number $i\n\n") }
        }
        val offset = source.indexOf("## Part 997\n")
        composeRule.runOnIdle {
            vm.editorState.edit {
                replace(0, length, source)
                selection = TextRange(offset)
            }
        }
        composeRule.onNodeWithContentDescription("预览").performClick()
        val web = waitForWebView()
        val title = "document.querySelector('h2[data-source-start=\"3988\"]')"
        val item = "document.querySelector('li[data-source-start=\"3990\"]')"
        waitForJavaScript(web, "document.querySelector('.preview-page') && $title?.textContent === 'Part 997'")
        evaluateJavaScript(web, "$item.querySelector('.task-toggle').click()")
        val updated = source.replace("[ ] task number 997\n", "[x] task number 997\n")
        composeRule.waitUntil(6000) { vm.editorState.text.toString() == updated }
        waitForJavaScript(web, "$item?.dataset.task === 'done'")
        check(vm.editorState.selection == TextRange(offset))
        evaluateJavaScript(web, """
            (() => {
              const block = $title;
              const rect = block.getBoundingClientRect();
              block.dispatchEvent(new MouseEvent('dblclick', {
                bubbles: true, cancelable: true, clientX: rect.left + 4, clientY: rect.top + 4
              }));
            })()
        """.trimIndent())
        waitForTag("markdown_editor", true)
        composeRule.runOnIdle {
            val native = requireNotNull(findView<EditText>(composeRule.activity.window.decorView))
            org.junit.Assert.assertEquals(offset, native.selectionStart)
            check(native.scrollY > 0)
        }
        composeRule.onNodeWithContentDescription("撤销").performClick()
        assertContent(source)
    }

    @Test
    fun delayedTaskTapDoesNotModifyAnEditedSource() {
        dismissPendingDraftIfPresent()
        val source = "- [ ] 旧内容\n\n- [x] 第二项"
        val input = composeRule.onNodeWithTag("markdown_editor")
        input.performTextInput(source)
        composeRule.onNodeWithContentDescription("分屏").performClick()
        val web = waitForWebView()
        waitForJavaScript(web, "document.querySelectorAll('.task-toggle').length === 2")
        val vm = editorModel()
        val next = "- [ ] 新内容\n\n$source"
        composeRule.runOnIdle {
            vm.editorState.edit { replace(0, length, next) }
            web.evaluateJavascript("document.querySelector('.task-toggle').click()", null)
        }
        waitForJavaScript(web, "document.querySelectorAll('.task-toggle').length === 3")
        assertContent(next)
    }

    @Test
    fun sharedTextWaitsForConfirmationAndNeverSavesOverTheOpenDocument() {
        dismissPendingDraftIfPresent()
        val vm = editorModel()
        composeRule.onNodeWithTag("markdown_editor").performTextInput("正在编辑")
        fun share() {
            composeRule.runOnIdle {
                val target = composeRule.activity
                target.startActivity(Intent(target, MainActivity::class.java).apply {
                    action = Intent.ACTION_SEND
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "# 共享\r\n正文")
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }
            composeRule.waitUntil(5000) {
                composeRule.onAllNodesWithText("丢弃").fetchSemanticsNodes().isNotEmpty()
            }
        }
        share()
        composeRule.onNodeWithText("取消").performClick()
        assertContent("正在编辑")
        share()
        composeRule.activityRule.scenario.recreate()
        composeRule.onNodeWithText("丢弃").performClick()
        composeRule.waitUntil(5000) { vm.editorState.text.toString() == "# 共享\n正文" }
        check(vm.uiState.value.documentUri == null && vm.uiState.value.isModified)
        composeRule.activityRule.scenario.recreate()
        assertContent("# 共享\n正文")
        composeRule.onNodeWithText("丢弃").assertDoesNotExist()
        composeRule.runOnIdle { vm.dispatch(com.example.markdowneditor.viewmodel.EditorAction.NewDocument) }
    }

    private fun assertContent(expected: String) {
        val vm = editorModel()
        composeRule.waitForIdle()
        org.junit.Assert.assertEquals(expected, vm.editorState.text.toString())
    }

    private fun editorModel(): EditorViewModel = composeRule.runOnIdle {
        ViewModelProvider(composeRule.activity)[EditorViewModel::class.java]
    }

    private fun dismissPendingDraftIfPresent() {
        val vm = editorModel()
        composeRule.waitUntil(5000) { vm.uiState.value.initialized }
        composeRule.waitForIdle()
        val discardButtons = composeRule.onAllNodesWithText("丢弃")
            .fetchSemanticsNodes()
        if (discardButtons.isNotEmpty()) {
            composeRule.onAllNodesWithText("丢弃")[0].performClick()
            composeRule.waitForIdle()
        }
    }

    private fun waitForTag(tag: String, present: Boolean) {
        composeRule.waitUntil(5_000) {
            val nodes = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes()
            if (present) nodes.isNotEmpty() else nodes.isEmpty()
        }
    }

    private fun waitForWebView(): WebView {
        waitForTag("markdown_preview", present = true)
        composeRule.waitForIdle()
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var found: WebView? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                found = findView<WebView>(composeRule.activity.window.decorView)
            }
            if (found != null) return found!!
            SystemClock.sleep(20)
        }
        error("WebView was not attached")
    }

    private inline fun <reified T : View> findView(view: View): T? {
        val pending = ArrayDeque<View>()
        pending.addLast(view)
        while (pending.isNotEmpty()) {
            val child = pending.removeFirst()
            if (child is T) return child
            if (child is ViewGroup) {
                for (i in 0 until child.childCount) pending.addLast(child.getChildAt(i))
            }
        }
        return null
    }

    private fun waitForJavaScript(webView: WebView, expression: String) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            composeRule.mainClock.advanceTimeBy(16)
            if (evaluateJavaScript(webView, expression) == "true") return
            SystemClock.sleep(20)
        }
        val diagnostics = evaluateJavaScript(
            webView,
            """
            JSON.stringify({
              sourceBlocks: document.querySelectorAll('[data-source-start]').length,
              previewLength: document.getElementById('preview')?.textContent?.length,
              previewTail: document.getElementById('preview')?.textContent?.slice(-80),
              scrollSourceLine: document.documentElement.dataset.scrollSourceLine
            })
            """.trimIndent(),
        )
        throw AssertionError(
            "JavaScript condition was not satisfied: $expression; $diagnostics",
        )
    }

    private fun evaluateJavaScript(webView: WebView, expression: String): String {
        val latch = CountDownLatch(1)
        var result = "null"
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView.evaluateJavascript(expression) {
                result = it
                latch.countDown()
            }
        }
        check(latch.await(5, TimeUnit.SECONDS)) {
            "Timed out while evaluating preview JavaScript"
        }
        return result
    }
}

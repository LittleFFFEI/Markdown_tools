package com.example.markdowneditor.preview

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.doubleClick
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreviewScrollSyncTest {
    @get:Rule
    val activityRule = ActivityScenarioRule(PreviewHarnessActivity::class.java)

    @Test
    fun scrollMessagesCoalesceAtFrameRateAndAlignBySourcePosition() {
        lateinit var activity: PreviewHarnessActivity
        activityRule.scenario.onActivity {
            activity = it
        }
        val webView = waitForWebView(activity)
        val document = buildString {
            repeat(220) { index ->
                append("## Section $index\n\n")
                append("Paragraph $index\ncontinued $index\n\n")
            }
        }
        activity.runOnUiThread { activity.markdown.value = document }
        assertNotNull(
            awaitJavaScript(
                webView,
                "document.querySelectorAll('[data-source-start]').length > 300",
                10_000,
            ),
        )
        evaluateJavaScript(
            webView,
            "document.documentElement.dataset.scrollAppliedCount = '0'",
        )

        val finalSourceLine = 750.5f
        val startedAt = SystemClock.elapsedRealtime()
        repeat(120) { index ->
            val fraction = (index + 1) / 120f
            activity.scrollAnchors.tryEmit(
                SourceScrollAnchor(
                    sourceLine = finalSourceLine * fraction,
                    sequence = (index + 1).toLong(),
                ),
            )
        }
        val elapsed = awaitJavaScript(
            webView,
            "document.documentElement.dataset.scrollSequence === '120'",
            2_000,
        )
        assertNotNull("The latest scroll request was not applied", elapsed)
        val observationLatency = SystemClock.elapsedRealtime() - startedAt
        val finalLatency = evaluateJavaScript(
            webView,
            "Number(document.documentElement.dataset.scrollLatencyMs)",
        ).toLong()
        assertTrue(
            "Final source anchor took ${finalLatency}ms inside the app; " +
                "instrumentation observed it after ${observationLatency}ms",
            finalLatency <= 50,
        )

        val appliedCount = evaluateJavaScript(
            webView,
            "Number(document.documentElement.dataset.scrollAppliedCount)",
        ).toInt()
        assertTrue(
            "120 rapid updates produced $appliedCount DOM scrolls instead of frame coalescing",
            appliedCount in 1..10,
        )
        assertTrue(
            evaluateBoolean(
                webView,
                """
                (() => {
                  const line = $finalSourceLine;
                  const fraction = 1 / 3;
                  const tolerance = window.innerHeight * 0.10;
                  return [...document.querySelectorAll(
                    '[data-source-start][data-source-end]'
                  )].some((element) => {
                    const start = Number(element.dataset.sourceStart);
                    const end = Number(element.dataset.sourceEnd);
                    if (!(start <= line && line < end)) return false;
                    const rect = element.getBoundingClientRect();
                    const progress = Math.max(
                      0,
                      Math.min(1, (line - start) / Math.max(1, end - start))
                    );
                    const sourceY = rect.top + rect.height * progress;
                    return Math.abs(sourceY - window.innerHeight * fraction) <= tolerance;
                  });
                })()
                """.trimIndent(),
            ),
        )

        evaluateJavaScript(webView, "window.scrollTo(0, 0)")
        SystemClock.sleep(100)
        assertEquals(0, evaluateJavaScript(webView, "Math.round(window.scrollY)").toInt())

        evaluateJavaScript(
            webView,
            """
            window.renderMarkdownPayload({
              type: 'scroll',
              sourceLine: 0,
              viewportFraction: 1 / 3,
              sequence: 119
            })
            """.trimIndent(),
        )
        SystemClock.sleep(50)
        assertEquals(
            "120",
            evaluateJavaScript(
                webView,
                "document.documentElement.dataset.scrollSequence",
            ).trim('"'),
        )
        assertEquals(0, evaluateJavaScript(webView, "Math.round(window.scrollY)").toInt())
    }

    @Test
    fun previewDoubleClickReportsTheCorrespondingSourceLine() {
        lateinit var activity: PreviewHarnessActivity
        activityRule.scenario.onActivity {
            activity = it
            it.markdown.value = """
                # Heading

                first source line
                second source line
                third source line

                tail
            """.trimIndent()
        }
        val webView = waitForWebView(activity)
        assertNotNull(
            awaitJavaScript(
                webView,
                "document.querySelector('p[data-source-start=\"2\"]') !== null",
                10_000,
            ),
        )

        evaluateJavaScript(
            webView,
            """
            (() => {
              const block = document.querySelector(
                'p[data-source-start="2"]'
              );
              const rect = block.getBoundingClientRect();
              block.dispatchEvent(new MouseEvent('dblclick', {
                bubbles: true,
                cancelable: true,
                clientX: rect.left + rect.width / 2,
                clientY: rect.top + rect.height / 2
              }));
            })()
            """.trimIndent(),
        )

        val deadline = SystemClock.elapsedRealtime() + 2_000
        while (
            activity.navigatedSourceLine == null &&
            SystemClock.elapsedRealtime() < deadline
        ) {
            SystemClock.sleep(5)
        }
        val sourceLine = activity.navigatedSourceLine
        assertNotNull("The WebMessage navigation callback was not delivered", sourceLine)
        assertTrue(
            "Expected a line inside [2, 5), received $sourceLine",
            sourceLine!! >= 2f && sourceLine < 5f,
        )
        assertEquals(
            sourceLine.toDouble(),
            evaluateJavaScript(
                webView,
                "Number(document.documentElement.dataset.navigationSourceLine)",
            ).toDouble(),
            0.01,
        )
    }

    @Test
    fun physicalDoubleTapOnWebViewRequestsSourceNavigation() {
        lateinit var activity: PreviewHarnessActivity
        activityRule.scenario.onActivity {
            activity = it
            it.markdown.value = buildString {
                append("# Heading\n\n")
                repeat(60) { index ->
                    append("source row $index keeps the paragraph tall enough ")
                }
            }
        }
        val webView = waitForWebView(activity)
        assertNotNull(
            awaitJavaScript(
                webView,
                """
                (() => {
                  const paragraph = document.querySelector(
                    'p[data-source-start][data-source-end]'
                  );
                  return paragraph && paragraph.getBoundingClientRect().height >
                    window.innerHeight * 0.7;
                })()
                """.trimIndent(),
                10_000,
            ),
        )

        onView(isAssignableFrom(WebView::class.java)).perform(doubleClick())

        val deadline = SystemClock.elapsedRealtime() + 2_000
        while (
            activity.navigatedSourceLine == null &&
            SystemClock.elapsedRealtime() < deadline
        ) {
            SystemClock.sleep(5)
        }
        val sourceLine = activity.navigatedSourceLine
        assertNotNull(
            "A physical WebView double tap did not request source navigation",
            sourceLine,
        )
        assertTrue(
            "Physical double tap mapped outside the visible paragraph: $sourceLine",
            sourceLine!! >= 2f && sourceLine < 3f,
        )
    }

    @Test
    fun changingOneParagraphKeepsTheFormulaAndUpdatesItsSourceLine() {
        lateinit var activity: PreviewHarnessActivity
        activityRule.scenario.onActivity {
            activity = it
            activity.markdown.value = "# title\n\nbefore\n\n$$\nx^2\n$$\n\n- [x] done"
        }
        val web = waitForWebView(activity)
        assertNotNull(awaitJavaScript(web, "!!document.querySelector('.katex')", 8000))
        evaluateJavaScript(web, """
            window.firstHeading = document.querySelector('h1');
            window.formula = document.querySelector('.katex');
            window.renderMarkdownPayload({type: 'appearance', theme: 'dark', fontSize: 18});
        """.trimIndent())
        assertTrue(evaluateBoolean(web, "window.formula === document.querySelector('.katex')"))
        activity.runOnUiThread {
            activity.markdown.value = "# title\n\nchanged\nnew line\n\n$$\nx^2\n$$\n\n- [x] done"
        }
        assertNotNull(awaitJavaScript(web, "document.querySelector('p')?.textContent.includes('changed')", 8000))
        assertTrue(evaluateBoolean(web, """
            window.firstHeading === document.querySelector('h1') &&
            window.formula === document.querySelector('.katex') &&
            document.querySelector('.math-source-block').dataset.sourceStart === '5' &&
            document.querySelector('li[data-task="done"]').dataset.sourceStart === '9'
        """.trimIndent()))
    }

    @Test
    fun densePreviewBoundsItsDomAndResolvesDistantSourceLines() {
        val document = buildString {
            repeat(8887) { index ->
                append("## Section $index\n\n")
                append("中文公式 \$A x = \\lambda x\$。\n\n")
                append("| 方法 | 复杂度 |\n| --- | --- |\n| CG | \\(O(n)\\) |\n")
            }
            append("\n# End")
        }
        lateinit var activity: PreviewHarnessActivity
        activityRule.scenario.onActivity { activity = it }
        val web = waitForWebView(activity)
        assertNotNull(awaitJavaScript(web, "!!window.renderMarkdownPayload", 8000))
        activity.runOnUiThread { activity.markdown.value = document }
        val first = awaitJavaScript(web, """
            document.querySelector('h2')?.textContent === 'Section 0' &&
            document.querySelectorAll('.preview-page').length > 500 &&
            document.querySelectorAll('.katex').length > 0
        """.trimIndent(), 20_000)
        assertNotNull("Large formula preview did not show the first page", first)
        fun checkWindow() {
            assertTrue(evaluateBoolean(web, """
                document.querySelectorAll('.katex').length < 100 &&
                document.querySelectorAll('table').length < 50 &&
                [...document.querySelectorAll('.preview-page')].filter(p => p.childElementCount).length <= 3
            """.trimIndent()))
        }
        checkWindow()
        val anchor = 7 * 4321
        activity.scrollAnchors.tryEmit(SourceScrollAnchor(anchor.toFloat(), sequence = 1))
        val jump = awaitJavaScript(web, """
            (() => {
              const h = document.querySelector('h2[data-source-start="$anchor"]');
              return h?.textContent === 'Section 4321' &&
                Math.abs(h.getBoundingClientRect().top - innerHeight / 3) < 40;
            })()
        """.trimIndent(), 6000)
        assertNotNull("Missing requested heading in the middle", jump)
        checkWindow()
        val formulaCount = evaluateJavaScript(web, "document.querySelectorAll('.katex').length")
        Log.i("WindowedPreview", "chars=${document.length} firstMs=$first jumpMs=$jump formulasInDom=$formulaCount")
        evaluateJavaScript(web, "window.scrollTo(0, document.documentElement.scrollHeight)")
        assertNotNull(awaitJavaScript(web, """
            document.querySelector('h1')?.textContent === 'End' &&
                document.querySelector('h1').getBoundingClientRect().bottom <= innerHeight &&
                document.querySelector('h1').getBoundingClientRect().top >= 0
        """.trimIndent(), 6000))
        checkWindow()
        evaluateJavaScript(web, "window.scrollTo(0, 0)")
        assertNotNull(awaitJavaScript(web, "document.querySelector('h2')?.textContent === 'Section 0'", 6000))
        checkWindow()
        activity.runOnUiThread { activity.markdown.value = "# Short" }
        assertNotNull(awaitJavaScript(web, """
            document.querySelector('h1')?.textContent === 'Short' && !document.querySelector('.preview-page')
        """.trimIndent(), 6000))
    }

    @Test
    fun longPreviewAppliesLocalEditsAndRecoversFromALostBase() {
        val initial = "# 中文😀\n\n" + "body\n\n".repeat(1500) + "尾段"
        lateinit var activity: PreviewHarnessActivity
        activityRule.scenario.onActivity {
            activity = it
            activity.markdown.value = initial
        }
        val web = waitForWebView(activity)
        assertNotNull(awaitJavaScript(web, "document.querySelector('h1')?.textContent === '中文😀'", 8000))
        // Observe the actual messages delivered by the framework, including recovery traffic.
        evaluateJavaScript(web, """
            window.messages = [];
            window.addEventListener("message", (event) => {
              const m = JSON.parse(event.data);
              if (m.type === "render" || m.type === "patch") window.messages.push(m.type);
            });
            window.unchanged = document.querySelector('p:last-child');
        """.trimIndent())
        val second = initial.replace("😀", "😸")
        activity.runOnUiThread { activity.markdown.value = second }
        assertNotNull(awaitJavaScript(web, "document.querySelector('h1')?.textContent === '中文😸'", 8000))
        assertTrue(evaluateBoolean(web, "window.unchanged === document.querySelector('p:last-child')"))
        assertEquals("\"patch\"", evaluateJavaScript(web, "window.messages.join(',')"))

        // Replace the page's source without notifying Android. The next delta must trigger
        // a snapshot, not apply offsets belonging to the old revision to unrelated content.
        evaluateJavaScript(web, "window.renderMarkdownPayload({type:'render', markdown:'lost base'})")
        activity.runOnUiThread { activity.markdown.value = second + "已修改" }
        assertNotNull(awaitJavaScript(web, """
            document.querySelector('h1')?.textContent === '中文😸' &&
            document.querySelector('p:last-child')?.textContent === '尾段已修改' &&
            document.querySelectorAll('p').length === 1501
        """.trimIndent(), 8000))
        assertEquals("\"patch,patch,render\"", evaluateJavaScript(web, "window.messages.join(',')"))
    }

    @Test
    fun windowedPreviewRestoresTheSameTextAfterOffscreenHeightsAreDiscarded() {
        val scenario = activityRule.scenario
        lateinit var activity: PreviewHarnessActivity
        scenario.onActivity {
            activity = it
            it.markdown.value = buildString {
                repeat(1600) { i -> append("## Section $i\n\nBody with **text** and a [link](#note).\n\n") }
            }
        }
        val web = waitForWebView(activity)
        assertNotNull(awaitJavaScript(web, "!!document.querySelector('.preview-page h2')", 8000))
        // Visit several nonadjacent portions first so measured heights replace the estimates.
        for ((step, index) in listOf(350, 714, 942, 1340).withIndex()) {
            val line = 4 * index
            activity.scrollAnchors.tryEmit(SourceScrollAnchor(line.toFloat(), sequence = step + 1L))
            assertNotNull(awaitJavaScript(web, """
                Math.abs(document.querySelector('h2[data-source-start="$line"]')
                    ?.getBoundingClientRect().top - innerHeight / 3) < 16
            """.trimIndent(), 5000))
        }
        val y = "document.querySelector('h2[data-source-start=\"5360\"]')?.getBoundingClientRect().top"
        evaluateJavaScript(web, "window.scrollBy(0, ($y) - 125)")
        assertNotNull(awaitJavaScript(web, "Math.abs(($y) - 125) < 6", 2000))
        SystemClock.sleep(150)
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        SystemClock.sleep(5700)
        scenario.onActivity { assertTrue(findWebView(it.window.decorView) == null) }
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        val restored = waitForWebView(activity)
        if (awaitJavaScript(restored, "Math.abs(($y) - 125) < 6", 6000) == null) {
            val position = evaluateJavaScript(restored, "($y) ?? -1")
            throw AssertionError("Expected heading at 125 CSS px after rebuilding. Observed $position")
        }
    }

    @Test
    fun stoppedPreviewIsReleasedAndRestoresTheReadingPosition() {
        val scenario = activityRule.scenario
        lateinit var activity: PreviewHarnessActivity
        scenario.onActivity {
            activity = it
            activity.markdown.value = (1..150).joinToString("\n\n") { index -> "## Section $index" }
        }
        val web = waitForWebView(activity)
        assertNotNull(awaitJavaScript(web, "document.querySelectorAll('h2').length === 150", 8000))
        evaluateJavaScript(web, "window.scrollTo(0, 880)")
        assertNotNull(awaitJavaScript(web, "Math.abs(window.scrollY - 880) < 3", 2000))
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        SystemClock.sleep(5700)
        scenario.onActivity { assertTrue(findWebView(it.window.decorView) == null) }
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        val restored = waitForWebView(activity)
        assertTrue(web !== restored)
        assertNotNull(awaitJavaScript(restored,
            "document.querySelectorAll('h2').length === 150 && Math.abs(window.scrollY - 880) < 5",
            8000,
        ))
    }

    private fun waitForWebView(activity: PreviewHarnessActivity): WebView {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var found: WebView? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                found = findWebView(activity.window.decorView)
            }
            if (found != null) return found!!
            SystemClock.sleep(20)
        }
        error("WebView was not attached")
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) {
            findWebView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun awaitJavaScript(
        webView: WebView,
        expression: String,
        timeoutMillis: Long,
    ): Long? {
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start <= timeoutMillis) {
            if (evaluateBoolean(webView, expression)) {
                return SystemClock.elapsedRealtime() - start
            }
            SystemClock.sleep(2)
        }
        return null
    }

    private fun evaluateBoolean(webView: WebView, expression: String): Boolean =
        evaluateJavaScript(webView, expression) == "true"

    private fun evaluateJavaScript(webView: WebView, expression: String): String {
        val latch = CountDownLatch(1)
        var result = "null"
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView.evaluateJavascript(expression) {
                result = it
                latch.countDown()
            }
        }
        check(latch.await(2, TimeUnit.SECONDS)) {
            "Timed out while evaluating preview JavaScript"
        }
        return result
    }
}

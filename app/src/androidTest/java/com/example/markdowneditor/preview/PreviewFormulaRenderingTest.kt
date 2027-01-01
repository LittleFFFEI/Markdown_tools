package com.example.markdowneditor.preview

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreviewFormulaRenderingTest {
    @get:Rule
    val activityRule = ActivityScenarioRule(PreviewHarnessActivity::class.java)

    @Test
    fun katexCssFontsAndRendererStayVersionCompatible() {
        lateinit var activity: PreviewHarnessActivity
        activityRule.scenario.onActivity {
            activity = it
        }
        val webView = waitForWebView(activity)
        assertTrue(
            awaitJavaScript(
                webView,
                "typeof window.renderMarkdownPayload === 'function'",
                10_000,
            ),
        )

        val regressionDocument = """
            |下标和上标：${'$'}x_i^H + \lambda_{n_H}^H${'$'}
            |
            |关系符：${'$'}a\neq b,\quad a\Longrightarrow b${'$'}
            |
            |\[
            |\boxed{
            |\nu_H(a_-)\ge1,
            |\qquad
            |\nu_H(b_+)\le n_H-1.
            |}
            |\]
        """.trimMargin()
        activity.runOnUiThread {
            activity.markdown.value = regressionDocument
        }

        assertTrue(
            awaitJavaScript(
                webView,
                "document.querySelectorAll('.katex').length === 3",
                10_000,
            ),
        )
        assertTrue(
            "KaTeX fonts did not finish loading",
            awaitJavaScript(
                webView,
                "document.fonts.status === 'loaded' && " +
                    "document.fonts.check('16px KaTeX_Main')",
                10_000,
            ),
        )
        assertTrue(
            "Scripts are not rendered at the expected 70% KaTeX size",
            evaluateBoolean(
                webView,
                """
                (() => {
                  const script = document.querySelector(
                    '.katex-sizing.reset-size6.size3'
                  );
                  const root = script?.closest('.katex');
                  if (!script || !root) return false;
                  const ratio = parseFloat(getComputedStyle(script).fontSize)
                    / parseFloat(getComputedStyle(root).fontSize);
                  return ratio > 0.68 && ratio < 0.72;
                })()
                """.trimIndent(),
            ),
        )
        assertTrue(
            "The not-equal overlay is not positioned by matching KaTeX CSS",
            evaluateBoolean(
                webView,
                """
                (() => {
                  const hasSemanticSymbol = [...document.querySelectorAll(
                    '.katex-mathml mo'
                  )].some((node) => node.textContent === '≠');
                  const overlay = document.querySelector(
                    '.katex-html .katex-inner'
                  );
                  return hasSemanticSymbol
                    && overlay
                    && getComputedStyle(overlay).position === 'absolute';
                })()
                """.trimIndent(),
            ),
        )
        assertTrue(
            "Long implication semantic symbol is missing",
            evaluateBoolean(
                webView,
                """
                [...document.querySelectorAll('.katex-mathml mo')]
                  .some((node) => node.textContent === '⟹')
                """.trimIndent(),
            ),
        )
        val boxDiagnostics = evaluateJavaScript(
            webView,
            """
            (() => {
              const box = document.querySelector('.katex-stretchy.fbox');
              const stale = document.querySelector(
                '.katex .base, .katex .strut, .katex .sizing, ' +
                '.katex .inner, .katex .stretchy'
              );
              return JSON.stringify({
                box: Boolean(box),
                display: box ? getComputedStyle(box).display : null,
                position: box ? getComputedStyle(box).position : null,
                staleClass: stale?.className ?? null
              });
            })()
            """.trimIndent(),
        )
        assertTrue(
            "The boxed formula uses stale KaTeX layout classes: $boxDiagnostics",
            evaluateBoolean(
                webView,
                """
                (() => {
                  const box = document.querySelector('.katex-stretchy.fbox');
                  return Boolean(box)
                    && ['block', 'inline-block'].includes(
                      getComputedStyle(box).display
                    )
                    && getComputedStyle(box).position === 'relative'
                    && box.getBoundingClientRect().width > 0
                    && box.getBoundingClientRect().height > 0
                    && !document.querySelector(
                      '.katex .base, .katex .strut, .katex .sizing, ' +
                      '.katex .inner, .katex .stretchy'
                    );
                })()
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun equationTagsDoNotOverlapAtPhoneWidths() {
        lateinit var activity: PreviewHarnessActivity
        activityRule.scenario.onActivity { activity = it }
        val webView = waitForWebView(activity)
        val source = InstrumentationRegistry.getInstrumentation().context.assets
            .open("target-index-regression.md").bufferedReader().use { it.readText() }
        activity.runOnUiThread { activity.markdown.value = source }
        assertTrue(awaitJavaScript(webView,
            "document.querySelectorAll('.katex-tag').length > 10 && document.fonts.status === 'loaded'", 15_000))
        for (width in listOf(280, 360, 600)) {
            assertTrue("Equation overlaps its tag at width $width", evaluateBoolean(webView, """
                (() => {
                  document.querySelector('#preview').style.width = '${width}px';
                  const tags = [...document.querySelectorAll('.katex-html > .katex-tag')];
                  return tags.every(tag => {
                    const siblings = [...tag.parentElement.children].filter(x => x !== tag);
                    const right = Math.max(...siblings.map(x => x.getBoundingClientRect().right));
                    return tag.getBoundingClientRect().left >= right + 8;
                  });
                })()
            """.trimIndent()))
        }
        evaluateJavaScript(webView, "document.querySelector('#preview').style.width = ''; document.querySelector('.katex-tag').closest('.math-source-block').scrollIntoView({block: 'center'}); document.querySelector('.katex-tag').closest('.katex-display').scrollLeft = 10000; true")
        SystemClock.sleep(300)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        java.io.File(instrumentation.targetContext.filesDir, "equation-v130.png").outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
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
    ): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        while (SystemClock.elapsedRealtime() <= deadline) {
            if (evaluateBoolean(webView, expression)) return true
            SystemClock.sleep(20)
        }
        return false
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

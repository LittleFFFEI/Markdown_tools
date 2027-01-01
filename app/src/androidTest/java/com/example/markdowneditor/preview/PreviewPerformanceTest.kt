package com.example.markdowneditor.preview

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreviewPerformanceTest {
    @get:Rule
    val activityRule = ActivityScenarioRule(PreviewHarnessActivity::class.java)

    @Test
    fun transportSendsOnlyTheChangedTextForAnAcknowledgedLargeDocument() {
        val source = "a".repeat(524_288) + "😀" + "b".repeat(524_286)
        val next = source.replace("😀", "😅")
        val full = buildRenderPayload(next, false, 16, 2)
        val patch = buildRenderPayload(next, false, 16, 2, source)
        val message = JSONObject(patch)
        assertEquals("patch", message.getString("type"))
        assertEquals("😅", message.getString("insert"))
        assertEquals(524_288, message.getInt("from"))
        assertEquals(524_290, message.getInt("to"))
        assertFalse(message.has("markdown"))
        assertTrue(patch.length < 256)
        assertEquals("render", JSONObject(full).getString("type"))
        assertEquals("render", JSONObject(buildRenderPayload("x".repeat(9000), true, 18, 3, next)).getString("type"))
        Log.i("PreviewTransport", "chars=${source.length} fullUtf8Bytes=${full.encodeToByteArray().size} " +
            "patchUtf8Bytes=${patch.encodeToByteArray().size}")
    }

    @Test
    fun previewIsSecureAndRendersLargeDocuments() {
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
            ) != null,
        )
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            assertFalse(webView.settings.allowFileAccess)
            assertFalse(webView.settings.allowContentAccess)
            assertTrue(webView.settings.blockNetworkLoads)
        }

        val document100Kb = documentOfSize(100 * 1024, "END_100KB")
        activity.runOnUiThread { activity.markdown.value = document100Kb }
        val elapsed100Kb = awaitJavaScript(
            webView,
            "document.getElementById('preview')?.textContent?.includes('END_100KB') === true",
            10_000,
        )
        if (elapsed100Kb == null) {
            val domLength = evaluateJavaScript(
                webView,
                "document.getElementById('preview')?.textContent?.length",
            )
            val domTail = evaluateJavaScript(
                webView,
                "document.getElementById('preview')?.textContent?.slice(-80)",
            )
            fail(
                "100 KB preview did not finish; stateLength=${activity.markdown.value.length}, " +
                    "url=${readWebViewUrl(webView)}, domLength=$domLength, domTail=$domTail",
            )
            return
        }
        assertTrue(
            "100 KB preview took ${elapsed100Kb} ms; limit is 500 ms",
            elapsed100Kb <= 500L,
        )
        Log.i("PreviewPerformance", "100KB=${elapsed100Kb}ms")

        val document1Mb = documentOfSize(1024 * 1024, "END_1MB")
        activity.runOnUiThread { activity.markdown.value = document1Mb }
        val elapsed1Mb = awaitJavaScript(
            webView,
            "document.getElementById('preview')?.textContent?.includes('END_1MB') === true",
            20_000,
        )
        assertNotNull("1 MB preview did not finish", elapsed1Mb)
        Log.i("PreviewPerformance", "1MB=${elapsed1Mb}ms")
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
            SystemClock.sleep(20)
        }
        return null
    }

    private fun evaluateBoolean(webView: WebView, expression: String): Boolean {
        return evaluateJavaScript(webView, expression) == "true"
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
        check(latch.await(10, TimeUnit.SECONDS)) {
            "Timed out while evaluating preview JavaScript"
        }
        return result
    }

    private fun readWebViewUrl(webView: WebView): String? {
        var result: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            result = webView.url
        }
        return result
    }

    private fun documentOfSize(size: Int, marker: String): String {
        val header = "# 性能测试\n\n| 项目 | 值 |\n| --- | --- |\n| 公式 | \$x^2+y^2\$ |\n\n"
        val line = "Markdown performance line with **bold** and plain text.\n"
        val builder = StringBuilder(size + marker.length).append(header)
        while (builder.length + line.length + marker.length + 1 < size) {
            builder.append(line)
        }
        while (builder.length + marker.length + 1 < size) {
            builder.append('x')
        }
        return builder.append('\n').append(marker).toString()
    }
}

package com.example.markdowneditor.preview

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.GestureDetector
import android.view.MotionEvent
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.isEmpty
import androidx.core.view.isNotEmpty
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.markdowneditor.BuildConfig
import com.example.markdowneditor.editor.TextChange
import com.example.markdowneditor.model.ThemeMode
import java.io.ByteArrayInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val ASSET_ORIGIN = "https://appassets.androidplatform.net"
private const val PREVIEW_URL = "$ASSET_ORIGIN/assets/preview/index.html"
private const val SOURCE_NAVIGATION_BRIDGE = "markdownSourceNavigation"
private const val SOURCE_NAVIGATION_SCHEME = "markdowneditor"

@Composable
fun MarkdownPreview(
    markdown: String,
    themeMode: ThemeMode,
    fontSizeSp: Int,
    onExternalLink: (Uri) -> Unit,
    modifier: Modifier = Modifier,
    scrollAnchors: Flow<SourceScrollAnchor>? = null,
    onContentTap: () -> Unit = {},
    onSourceNavigation: (Float) -> Unit = {},
    onTaskToggle: (source: String, line: Int, checked: Boolean) -> Unit = { _, _, _ -> },
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val owner = LocalLifecycleOwner.current
    val controller = remember { PreviewWebViewController() }
    LaunchedEffect(controller.generation, markdown, dark, fontSizeSp) {
        controller.render(markdown, dark, fontSizeSp)
    }
    LaunchedEffect(scrollAnchors) {
        scrollAnchors?.collect { controller.scroll(it) }
    }
    DisposableEffect(owner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> controller.start()
                Lifecycle.Event.ON_STOP -> controller.stop()
                Lifecycle.Event.ON_DESTROY -> controller.release()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            controller.release()
        }
    }
    AndroidView(
        factory = { context -> FrameLayout(context) },
        modifier = modifier,
        update = { host ->
            controller.attach(host, onExternalLink, onContentTap, onSourceNavigation, onTaskToggle)
        },
        onRelease = { controller.detach(it) },
    )
}

/**
 * The host survives short trips to the picker. The WebView is detached and destroyed on the
 * main looper even when Compose frames are suspended in a stopped Activity.
 */
private class PreviewWebViewController {
    private data class ReadingPosition(val line: Int, val blockTop: Double)
    private val handler = Handler(Looper.getMainLooper())
    private val choreographer = Choreographer.getInstance()
    private var host: FrameLayout? = null
    private var view: SecureMarkdownWebView? = null
    private var onLink: (Uri) -> Unit = {}
    private var onTap: () -> Unit = {}
    private var onNavigate: (Float) -> Unit = {}
    private var onTask: (String, Int, Boolean) -> Unit = { _, _, _ -> }
    private var revision = 0L
    private var acknowledgedRevision = 0L
    private var active = false
    private var rendererFailures = 0
    private var lastMarkdown: String? = null
    private var lastDark = false
    private var lastSize = 0
    private var latestAnchor: SourceScrollAnchor? = null
    private var restoredY: Double? = null
    private var readingPosition: ReadingPosition? = null
    private var framePosted = false
    private val releaseAfterStop = Runnable { if (!active) destroyView(rememberScroll = true) }
    private val frame = Choreographer.FrameCallback {
        framePosted = false
        if (active) latestAnchor?.let { view?.scroll(buildScrollPayload(it)) }
    }
    var generation by mutableIntStateOf(0)
        private set

    fun attach(
        container: FrameLayout,
        link: (Uri) -> Unit,
        tap: () -> Unit,
        navigate: (Float) -> Unit,
        toggle: (String, Int, Boolean) -> Unit,
    ) {
        host = container
        onLink = link
        onTap = tap
        onNavigate = navigate
        onTask = toggle
        if (active && view == null && container.isEmpty()) createView()
    }

    fun detach(container: FrameLayout) {
        if (host !== container) return
        release()
        host = null
    }

    fun start() {
        handler.removeCallbacks(releaseAfterStop)
        active = true
        if (view == null) createView() else {
            readingPosition = null
            view?.onResume()
            generation++
        }
    }

    fun stop() {
        active = false
        cancelFrame()
        val current = view
        readingPosition = null
        if (current != null && (lastMarkdown?.length ?: 0) >= 32 * 1024) {
            val requestGeneration = generation
            current.captureReadingPosition { version, line, top ->
                if (!active && view === current && generation == requestGeneration && revision == version) {
                    readingPosition = ReadingPosition(line, top)
                }
            }
        }
        current?.onPause()
        handler.removeCallbacks(releaseAfterStop)
        if (view != null) handler.postDelayed(releaseAfterStop, 5_000)
    }

    fun release() {
        active = false
        handler.removeCallbacks(releaseAfterStop)
        destroyView(rememberScroll = false)
    }

    private fun createView() {
        val container = host ?: return
        if (!active || container.isNotEmpty()) return
        val next = SecureMarkdownWebView(
            container.context,
            externalLinkHandler = { onLink(it) },
            contentTapHandler = { onTap() },
            sourceNavigationHandler = { onNavigate(it) },
            taskHandler = { version, line, checked ->
                if (active && version == revision) {
                    lastMarkdown?.let { onTask(it, line, checked) }
                }
            },
            onRenderReply = { version, accepted ->
                if (version == revision) {
                    if (accepted) acknowledgedRevision = version
                    else {
                        // The page no longer has the expected source. Resend the current snapshot.
                        acknowledgedRevision = 0L
                        lastMarkdown = null
                        if (active) generation++
                    }
                }
            },
            onRendererGone = { failed ->
                if (failed === view) {
                    destroyView(rememberScroll = false)
                    rendererFailures++
                    if (rendererFailures == 1) {
                        handler.post { createView() }
                    } else {
                        val retry = android.widget.Button(container.context).apply {
                            setText(com.example.markdowneditor.R.string.retry_preview)
                            setOnClickListener {
                                container.removeView(this)
                                rendererFailures = 0
                                createView()
                            }
                        }
                        container.addView(retry, FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            android.view.Gravity.CENTER,
                        ))
                    }
                }
            },
        )
        view = next
        container.addView(next, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
        ))
        next.loadPreview()
        val position = readingPosition
        val anchor = latestAnchor ?: if (position != null || restoredY != null) {
            SourceScrollAnchor(0f, sequence = 0L)
        } else null
        anchor?.let {
            val payload = JSONObject(buildScrollPayload(it))
            if (position != null) {
                payload.put("sourceLine", position.line).put("restoreBlockTop", position.blockTop)
            } else restoredY?.let { y -> payload.put("restoreY", y) }
            next.scroll(payload.toString())
        }
        readingPosition = null
        restoredY = null
        generation++
    }

    private fun destroyView(rememberScroll: Boolean) {
        cancelFrame()
        if (!rememberScroll) {
            readingPosition = null
            restoredY = null
        }
        val current = view ?: return
        if (rememberScroll && current.contentHeight > 0) {
            restoredY = current.scrollY / current.resources.displayMetrics.density.toDouble()
        }
        view = null
        acknowledgedRevision = 0L
        lastMarkdown = null
        host?.removeView(current)
        current.dispose()
    }

    suspend fun render(markdown: String, dark: Boolean, fontSize: Int) {
        if (!active) return
        val target = view ?: return
        if (lastMarkdown == markdown) {
            if (lastDark != dark || lastSize != fontSize) {
                target.render(buildRenderPayload(null, dark, fontSize), appearance = true)
            }
        } else {
            if (!lastMarkdown.isNullOrEmpty()) {
                delay(when {
                    markdown.length >= 256 * 1024 -> 320L
                    markdown.length >= 32 * 1024 -> 180L
                    else -> 95L
                })
            }
            val nextRevision = revision + 1
            // The single pending slot of a loading page must always receive a full document.
            val base = if (revision > 0L && acknowledgedRevision == revision) lastMarkdown else null
            val payload = withContext(Dispatchers.Default) {
                buildRenderPayload(markdown, dark, fontSize, nextRevision, base)
            }
            if (!active || target !== view) return
            target.render(payload)
            lastMarkdown = markdown
            revision = nextRevision
        }
        lastDark = dark
        lastSize = fontSize
    }

    fun scroll(anchor: SourceScrollAnchor) {
        latestAnchor = anchor
        if (framePosted || !active || view == null) return
        framePosted = true
        choreographer.postFrameCallback(frame)
    }

    private fun cancelFrame() {
        if (framePosted) choreographer.removeFrameCallback(frame)
        framePosted = false
    }
}

private const val PATCH_THRESHOLD = 8 * 1024

internal fun buildRenderPayload(
    markdown: String?,
    dark: Boolean,
    fontSizeSp: Int,
    revision: Long = 0L,
    base: String? = null,
): String {
    val message = JSONObject()
        .put("theme", if (dark) "dark" else "light")
        .put("fontSize", fontSizeSp.coerceIn(12, 24))
    if (markdown == null) return message.put("type", "appearance").toString()
    message.put("revision", revision)
    if (markdown.length >= PATCH_THRESHOLD) {
        message.put("trackSource", true)
        if (base != null && revision > 1) {
            val change = TextChange.between(base, markdown)
            if (change.newEnd - change.start < markdown.length / 2) {
                return message.put("type", "patch")
                    .put("baseRevision", revision - 1)
                    .put("baseLength", base.length)
                    .put("from", change.start)
                    .put("to", change.oldEnd)
                    .put("insert", markdown.substring(change.start, change.newEnd))
                    .toString()
            }
        }
    }
    return message.put("type", "render").put("markdown", markdown).toString()
}

private fun buildScrollPayload(anchor: SourceScrollAnchor): String =
    JSONObject()
        .put("type", "scroll")
        .put("sourceLine", anchor.sourceLine.toDouble())
        .put("viewportFraction", anchor.viewportFraction.toDouble())
        .put("sequence", anchor.sequence)
        .put("sentAtEpochMillis", anchor.createdAtEpochMillis)
        .toString()

@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
private class SecureMarkdownWebView(
    context: Context,
    private val externalLinkHandler: (Uri) -> Unit,
    private val contentTapHandler: () -> Unit,
    private val sourceNavigationHandler: (Float) -> Unit,
    private val taskHandler: (Long, Int, Boolean) -> Unit,
    private val onRenderReply: (Long, Boolean) -> Unit,
    private val onRendererGone: (SecureMarkdownWebView) -> Unit,
) : WebView(context) {
    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler(
            "/assets/",
            WebViewAssetLoader.AssetsPathHandler(context),
        )
        .build()

    private var pageReady = false
    private var desiredRenderPayload: String? = null
    private var desiredScrollPayload: String? = null
    private var pendingAppearance: String? = null
    private var disposed = false
    private val tapDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onSingleTapUp(event: MotionEvent): Boolean = true

            override fun onDoubleTap(event: MotionEvent): Boolean {
                postSourceNavigationAtPoint(event.x, event.y)
                return true
            }
        },
    )

    init { configure() }

    @Suppress("DEPRECATION")
    private fun configure() {
        setBackgroundColor(Color.TRANSPARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            blockNetworkLoads = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            mediaPlaybackRequiresUserGesture = true
            safeBrowsingEnabled = true
            setSupportZoom(false)
        }
        installSourceNavigationBridge()
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse {
                val uri = request.url
                if (uri.scheme == "https" && uri.host == "appassets.androidplatform.net") {
                    return assetLoader.shouldInterceptRequest(uri) ?: blockedResponse()
                }
                return blockedResponse()
            }

            @Deprecated("Deprecated in Java")
            override fun shouldInterceptRequest(
                view: WebView,
                url: String,
            ): WebResourceResponse {
                val uri = url.toUri()
                if (uri.scheme == "https" && uri.host == "appassets.androidplatform.net") {
                    return assetLoader.shouldInterceptRequest(uri) ?: blockedResponse()
                }
                return blockedResponse()
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean = handleNavigation(request.url)

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                handleNavigation(url.toUri())

            override fun onPageFinished(view: WebView, url: String) {
                if (url == PREVIEW_URL && !disposed) {
                    pageReady = true
                    desiredRenderPayload?.let(::postPayload)
                    pendingAppearance?.let(::postPayload)
                    desiredScrollPayload?.let(::postPayload)
                    desiredRenderPayload = null
                    desiredScrollPayload = null
                    pendingAppearance = null
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!disposed) onRendererGone(this@SecureMarkdownWebView)
                return true
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val detectedTap = tapDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && detectedTap) {
            performClick()
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        contentTapHandler()
        return super.performClick()
    }

    fun loadPreview() = loadUrl(PREVIEW_URL)

    fun captureReadingPosition(onReady: (Long, Int, Double) -> Unit) {
        if (!pageReady || disposed) return
        evaluateJavascript("window.previewReadingPosition?.()") { data ->
            if (disposed || data == null || data.length > 200 || data == "null") return@evaluateJavascript
            val value = runCatching { JSONObject(data) }.getOrNull() ?: return@evaluateJavascript
            val version = value.optLong("revision", -1)
            val line = value.optInt("line", -1)
            val top = value.optDouble("top", Double.NaN)
            if (version > 0 && line >= 0 && top.isFinite()) onReady(version, line, top)
        }
    }

    fun dispose() {
        disposed = true
        pageReady = false
        desiredRenderPayload = null
        desiredScrollPayload = null
        pendingAppearance = null
        destroy()
    }

    fun render(payload: String, appearance: Boolean = false) {
        when {
            pageReady -> postPayload(payload)
            appearance -> pendingAppearance = payload
            else -> {
                desiredRenderPayload = payload
                pendingAppearance = null
            }
        }
    }

    fun scroll(payload: String) {
        if (pageReady) postPayload(payload) else desiredScrollPayload = payload
    }

    private fun postPayload(payload: String) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.POST_WEB_MESSAGE)) {
            WebViewCompat.postWebMessage(
                this,
                WebMessageCompat(payload),
                ASSET_ORIGIN.toUri(),
            )
        } else {
            evaluateJavascript(
                "window.renderMarkdownPayload(${JSONObject.quote(payload)})",
                null,
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun postSourceNavigationAtPoint(viewX: Float, viewY: Float) {
        if (!pageReady) return
        val currentScale = scale.takeIf { it > 0f } ?: 1f
        val clientX = viewX / currentScale
        val clientY = viewY / currentScale
        post {
            if (disposed) return@post
            evaluateJavascript(
                "window.navigateToSourceAtViewportPoint($clientX,$clientY)",
                null,
            )
        }
    }

    private fun handleNavigation(uri: Uri): Boolean {
        if (uri.scheme == SOURCE_NAVIGATION_SCHEME && uri.host == "navigate") {
            uri.getQueryParameter("sourceLine")
                ?.toFloatOrNull()
                ?.takeIf(Float::isFinite)
                ?.let(sourceNavigationHandler)
            return true
        }
        if (uri.scheme == "https" && uri.host == "appassets.androidplatform.net") {
            return uri.buildUpon().fragment(null).build().toString() != PREVIEW_URL
        }
        if (uri.scheme in setOf("http", "https", "mailto")) {
            externalLinkHandler(uri)
        }
        return true
    }

    private fun installSourceNavigationBridge() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            return
        }
        WebViewCompat.addWebMessageListener(
            this,
            SOURCE_NAVIGATION_BRIDGE,
            setOf(ASSET_ORIGIN),
        ) { _, message, sourceOrigin, isMainFrame, _ ->
            if (
                !isMainFrame ||
                sourceOrigin.scheme != "https" ||
                sourceOrigin.host != "appassets.androidplatform.net"
            ) {
                return@addWebMessageListener
            }
            if (disposed) return@addWebMessageListener
            val data = message.data ?: return@addWebMessageListener
            val payload = runCatching { JSONObject(data) }.getOrNull() ?: return@addWebMessageListener
            when (payload.optString("type")) {
                "navigateToSource" -> payload.optDouble("sourceLine", Double.NaN).toFloat()
                    .takeIf(Float::isFinite)?.let(sourceNavigationHandler)
                "sourceReady", "needSource" -> {
                    val version = payload.optLong("revision", -1)
                    if (version > 0) onRenderReply(version, payload.optString("type") == "sourceReady")
                }
                "toggleTask" -> {
                    val line = payload.optInt("line", -1)
                    val version = payload.optLong("revision", -1)
                    val checked = payload.opt("checked") as? Boolean ?: return@addWebMessageListener
                    if (line >= 0 && version > 0) taskHandler(version, line, checked)
                }
            }
        }
    }

    private fun blockedResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "UTF-8",
        403,
        "Blocked",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )
}

package com.example.markdowneditor.ui

import android.net.Uri
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.markdowneditor.R
import com.example.markdowneditor.editor.MarkdownStructure
import com.example.markdowneditor.model.EditorPreferences
import com.example.markdowneditor.model.PreviewMode
import com.example.markdowneditor.preview.MarkdownPreview
import com.example.markdowneditor.preview.SOURCE_VIEWPORT_FRACTION
import com.example.markdowneditor.preview.SourceLineIndex
import com.example.markdowneditor.preview.SourceScrollAnchor
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext

private fun Modifier.observeContentTap(
    onTap: () -> Unit,
): Modifier = pointerInput(onTap) {
    awaitEachGesture {
        val down = awaitFirstDown(
            requireUnconsumed = false,
            pass = PointerEventPass.Initial,
        )
        val start = down.position
        var maximumDistance = 0f
        var multiplePointers = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            if (event.changes.size > 1) multiplePointers = true
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            maximumDistance = maxOf(
                maximumDistance,
                (change.position - start).getDistance(),
            )
            if (!change.pressed) {
                val duration = change.uptimeMillis - down.uptimeMillis
                if (
                    !multiplePointers &&
                    maximumDistance < viewConfiguration.touchSlop &&
                    duration < viewConfiguration.longPressTimeoutMillis
                ) {
                    onTap()
                }
                break
            }
        }
    }
}


@Composable
internal fun EditorAndPreview(
    mode: PreviewMode,
    editor: TextFieldState,
    preferences: EditorPreferences,
    readOnly: Boolean,
    focusRequester: FocusRequester,
    onExternalLink: (Uri) -> Unit,
    onContentTap: () -> Unit,
    onJump: (Int) -> Unit,
    pendingOffset: Int?,
    onJumpHandled: () -> Unit,
    searchMatch: TextRange?,
    landscape: Boolean,
) {
    val split = mode == PreviewMode.SPLIT
    val scroll = rememberScrollState()
    val wrap = preferences.wordWrap
    val overLimit by remember(editor, wrap) {
        derivedStateOf { MarkdownSourceStyle.needsNativeLayout(editor.text, wrap) }
    }
    var restoreCaret by rememberSaveable { mutableIntStateOf(editor.selection.end) }
    // Keep the same input connection when edits oscillate around the threshold.
    var useNative by remember { mutableStateOf(false) }
    val large = overLimit || useNative
    val nativeOffset = remember { mutableIntStateOf(0) }
    var sourceFocused by remember { mutableStateOf(false) }
    if (overLimit && !useNative) SideEffect { useNative = true }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val sequence = remember { AtomicLong() }
    val anchors = remember {
        MutableSharedFlow<SourceScrollAnchor>(
            replay = 1, extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    }

    LaunchedEffect(mode, pendingOffset, searchMatch, layout, large) {
        if (mode == PreviewMode.PREVIEW || large) {
            layout = null
            return@LaunchedEffect
        }
        val offset = pendingOffset ?: searchMatch?.start ?: restoreCaret.takeIf { it > 0 }
            ?: return@LaunchedEffect
        val result = layout ?: return@LaunchedEffect
        if (result.layoutInput.text.length != editor.text.length) return@LaunchedEffect
        restoreCaret = 0
        val visualLine = result.getLineForOffset(offset.coerceIn(0, editor.text.length))
        val top = result.getLineTop(visualLine)
        val bottom = result.getLineBottom(visualLine)
        if (pendingOffset != null || top < scroll.value || bottom > scroll.value + scroll.viewportSize) {
            val target = top - scroll.viewportSize * SOURCE_VIEWPORT_FRACTION
            scroll.scrollTo(target.roundToInt().coerceIn(0, scroll.maxValue))
        }
        if (pendingOffset != null) {
            focusRequester.requestFocus()
            onJumpHandled()
        }
    }

    Box(Modifier.fillMaxSize()) {
        val pane = when {
            !split -> Modifier.fillMaxSize()
            landscape -> Modifier.fillMaxWidth(.5f).fillMaxHeight()
            else -> Modifier.fillMaxHeight(.5f).fillMaxWidth()
        }
        if (mode != PreviewMode.PREVIEW) {
            val content = if (landscape) pane.observeContentTap(onContentTap) else pane
            if (large) {
                val transferFocus = remember { sourceFocused }
                BoxWithConstraints(content, contentAlignment = Alignment.TopCenter) {
                    LargeDocumentEditor(
                        editor, preferences, readOnly, transferFocus,
                        pendingOffset, searchMatch, onJumpHandled,
                        onViewport = if (split) ({ nativeOffset.intValue = it }) else null,
                        modifier = Modifier.widthIn(max = 800.dp).fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = sourceInset(maxHeight))
                            .focusRequester(focusRequester).testTag("markdown_editor"),
                    )
                }
            } else {
                MarkdownEditorPane(
                    editor, preferences, readOnly, scroll, focusRequester,
                    onLayout = { layout = it },
                    modifier = content.onFocusChanged { sourceFocused = it.hasFocus },
                )
            }
        }
        if (mode != PreviewMode.EDITOR) {
            val markdown = editor.text.toString()
            val indexed by produceState<Pair<String, SourceLineIndex>?>(null, markdown) {
                if (large && value != null) delay(90)
                value = withContext(Dispatchers.Default) { markdown to SourceLineIndex.create(markdown) }
            }
            val currentIndex = indexed?.second
            var previewLocated by remember(mode) { mutableStateOf(false) }
            LaunchedEffect(mode, currentIndex, layout, large) {
                if (currentIndex == null) return@LaunchedEffect
                if (mode == PreviewMode.PREVIEW) {
                    if (previewLocated || indexed?.first != markdown) return@LaunchedEffect
                    previewLocated = true
                    anchors.emit(SourceScrollAnchor(
                        sourceLine = currentIndex.sourceLineForOffset(editor.selection.end),
                        sequence = sequence.incrementAndGet(),
                    ))
                } else if (large) {
                    snapshotFlow { nativeOffset.intValue }.collect { offset ->
                        anchors.tryEmit(SourceScrollAnchor(
                            sourceLine = currentIndex.sourceLineForOffset(offset),
                            sequence = sequence.incrementAndGet(),
                        ))
                    }
                } else {
                    val result = layout ?: return@LaunchedEffect
                    var previous = Float.NaN
                    snapshotFlow { scroll.value to scroll.viewportSize }.collect { (y, height) ->
                        val line = result.getLineForVerticalPosition(y + height * SOURCE_VIEWPORT_FRACTION)
                        val position = when {
                            y == 0 -> 0f
                            y == scroll.maxValue -> currentIndex.sourceLineForOffset(markdown.length)
                            else -> currentIndex.sourceLineForOffset(result.getLineStart(line))
                        }
                        if (previous.isNaN() || abs(position - previous) >= 0.002f) {
                            previous = position
                            anchors.tryEmit(SourceScrollAnchor(
                                sourceLine = position, sequence = sequence.incrementAndGet(),
                            ))
                        }
                    }
                }
            }
            if (markdown.isNotEmpty()) {
                MarkdownPreview(
                    markdown = markdown,
                    themeMode = preferences.themeMode,
                    fontSizeSp = preferences.fontSizeSp,
                    onExternalLink = onExternalLink,
                    scrollAnchors = anchors,
                    onContentTap = onContentTap,
                    onSourceNavigation = { line ->
                        currentIndex?.let { onJump(it.lineStartOffsetForSourceLine(line)) }
                    },
                    onTaskToggle = toggle@{ rendered, line, checked ->
                        val (source, positions) = indexed ?: return@toggle
                        if (readOnly || source != rendered || editor.text.toString() != rendered) {
                            return@toggle
                        }
                        val start = positions.lineStartOffset(line) ?: return@toggle
                        val marker = MarkdownStructure.taskMarker(rendered, start, checked) ?: return@toggle
                        val previous = editor.selection
                        editor.edit {
                            replace(marker, marker + 1, if (checked) " " else "x")
                            selection = previous
                        }
                    },
                    modifier = pane.align(Alignment.BottomEnd).testTag("markdown_preview"),
                )
            } else {
                Box(
                    pane.align(Alignment.BottomEnd).testTag("markdown_preview")
                        .observeContentTap { if (!split) onJump(0) },
                )
            }
        }
        if (split) {
            if (landscape) VerticalDivider(Modifier.align(Alignment.Center), thickness = 0.5.dp)
            else HorizontalDivider(Modifier.align(Alignment.Center), thickness = 0.5.dp)
        }
    }
}

// Keep one full line visible above a tall landscape keyboard.
private fun sourceInset(height: Dp): Dp = ((height - 56.dp) / 2f).coerceIn(0.dp, 16.dp)

@Composable
private fun MarkdownEditorPane(
    editor: TextFieldState,
    preferences: EditorPreferences,
    readOnly: Boolean,
    scroll: ScrollState,
    focus: FocusRequester,
    onLayout: (TextLayoutResult) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val size = preferences.fontSizeSp
    val wrap = preferences.wordWrap
    val highlight = remember(colors, size, wrap) { MarkdownSourceStyle(colors, size, wrap) }
    val empty by remember(editor) { derivedStateOf { editor.text.isEmpty() } }
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        val side = 20.dp
        val available = minOf(maxWidth, 800.dp) - side * 2
        Box(
            Modifier.widthIn(max = 800.dp).fillMaxSize()
                .padding(horizontal = side, vertical = sourceInset(maxHeight)),
        ) {
            if (empty) {
                Text(
                    stringResource(R.string.editor_placeholder),
                    color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                    fontSize = size.sp, lineHeight = (size * 1.7).sp,
                )
            }
            val scrollX = rememberScrollState()
            Box(if (wrap) Modifier.fillMaxSize() else Modifier.fillMaxSize().horizontalScroll(scrollX)) {
                BasicTextField(
                    state = editor,
                    readOnly = readOnly,
                    modifier = (if (wrap) Modifier.fillMaxSize() else Modifier.fillMaxHeight().widthIn(min = available.coerceAtLeast(0.dp)))
                        .focusRequester(focus).testTag("markdown_editor"),
                    textStyle = TextStyle(
                        color = colors.onSurface,
                        fontSize = size.sp,
                        lineHeight = (size * 1.7).sp,
                    ),
                    inputTransformation = MarkdownStructure.continueList,
                    outputTransformation = highlight,
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    lineLimits = TextFieldLineLimits.MultiLine(),
                    onTextLayout = { getResult -> getResult()?.let(onLayout) },
                    scrollState = scroll,
                )
            }
        }
    }
}

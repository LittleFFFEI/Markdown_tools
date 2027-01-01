package com.example.markdowneditor.ui

import android.content.res.Configuration
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.example.markdowneditor.R
import com.example.markdowneditor.editor.MarkdownCommandKind
import com.example.markdowneditor.model.EditorUiState
import com.example.markdowneditor.model.PreviewMode
import com.example.markdowneditor.viewmodel.EditorAction

private const val CHROME_ANIMATION_MILLIS = 160
private enum class RevealEdge {
    TOP,
    BOTTOM,
}

@Composable
private fun EdgeRevealZone(
    edge: RevealEdge,
    onReveal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = when (edge) {
        RevealEdge.TOP -> stringResource(R.string.show_top_controls)
        RevealEdge.BOTTOM -> stringResource(R.string.show_bottom_controls)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(20.dp)
            .testTag(
                if (edge == RevealEdge.TOP) {
                    "top_edge_reveal"
                } else {
                    "bottom_edge_reveal"
                },
            )
            .semantics { contentDescription = description }
            .edgeRevealGesture(edge, onReveal),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                ),
        )
    }
}

private fun Modifier.edgeRevealGesture(
    edge: RevealEdge,
    onReveal: () -> Unit,
): Modifier = pointerInput(edge, onReveal) {
    awaitEachGesture {
        val down = awaitFirstDown(
            requireUnconsumed = false,
            pass = PointerEventPass.Initial,
        )
        val start = down.position
        var revealed = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            val verticalDistance = change.position.y - start.y
            val movedInRevealDirection = when (edge) {
                RevealEdge.TOP -> verticalDistance >= viewConfiguration.touchSlop
                RevealEdge.BOTTOM -> verticalDistance <= -viewConfiguration.touchSlop
            }
            if (!revealed && movedInRevealDirection) {
                revealed = true
                onReveal()
            }
            if (!change.pressed) {
                if (
                    !revealed &&
                    (change.position - start).getDistance() < viewConfiguration.touchSlop
                ) {
                    onReveal()
                }
                break
            }
        }
    }
}


@Composable
fun EditorScreen(
    state: EditorUiState,
    editorState: TextFieldState,
    dispatch: (EditorAction) -> Unit,
    onOpenLibrary: () -> Unit,
    onNew: () -> Unit,
    onOpen: () -> Unit,
    onSave: () -> Unit,
    onSaveAs: () -> Unit,
    onOpenExternalLink: (Uri) -> Unit,
    onExit: () -> Unit,
    defaultProjectLocation: String? = null,
    onChooseProjectLocation: () -> Unit = {},
) {
    val snackbarHost = remember { SnackbarHostState() }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showInfo by rememberSaveable(state.documentKey) { mutableStateOf(false) }
    var pendingExternalLink by rememberSaveable { mutableStateOf<Uri?>(null) }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var topVisible by remember(isLandscape) { mutableStateOf(true) }
    var bottomVisible by remember(isLandscape) { mutableStateOf(true) }
    val editing = state.previewMode != PreviewMode.PREVIEW
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var pendingOffset by remember(state.documentKey) { mutableStateOf<Int?>(null) }

    fun jump(offset: Int) {
        val position = offset.coerceIn(0, editorState.text.length)
        editorState.edit { selection = TextRange(position) }
        pendingOffset = position
        dispatch(EditorAction.SetPreviewMode(PreviewMode.EDITOR))
    }

    fun changeMode(mode: PreviewMode) {
        if (mode == PreviewMode.PREVIEW) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
        dispatch(EditorAction.SetPreviewMode(mode))
    }

    val collapse: () -> Unit = {
        if (isLandscape && !state.search.visible) {
            topVisible = false
            bottomVisible = false
        }
    }
    LaunchedEffect(state.documentKey, state.previewMode, state.search.visible) {
        topVisible = true
        bottomVisible = true
    }
    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let {
            snackbarHost.currentSnackbarData?.dismiss()
            snackbarHost.showSnackbar(it)
            dispatch(EditorAction.DismissError)
        }
    }
    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let {
            snackbarHost.showSnackbar(it)
            dispatch(EditorAction.DismissStatus)
        }
    }

    ScreenBackHandler(
        enabled = state.busy || state.isModified || state.search.visible || !editing ||
            !topVisible || !bottomVisible,
    ) {
        when {
            state.search.visible -> dispatch(EditorAction.SetSearchVisible(false))
            !topVisible || !bottomVisible -> { topVisible = true; bottomVisible = true }
            !editing -> changeMode(PreviewMode.EDITOR)
            !state.busy -> onExit()
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .onPreviewKeyEvent { event ->
                    if (state.busy || state.pendingDraft != null || event.type != KeyEventType.KeyDown) {
                        return@onPreviewKeyEvent false
                    }
                    if (event.key == Key.Escape && state.search.visible) {
                        dispatch(EditorAction.SetSearchVisible(false))
                        return@onPreviewKeyEvent true
                    }
                    if (!event.isCtrlPressed || event.isAltPressed) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.S -> if (event.isShiftPressed) onSaveAs() else onSave()
                        Key.O -> onOpen()
                        Key.N -> onNew()
                        Key.F -> dispatch(EditorAction.SetSearchVisible(true))
                        Key.Z, Key.Y -> {
                            if (!editing || state.search.visible) return@onPreviewKeyEvent false
                            dispatch(if (event.key == Key.Y || event.isShiftPressed) EditorAction.Redo else EditorAction.Undo)
                        }
                        Key.One -> changeMode(PreviewMode.EDITOR)
                        Key.Two -> changeMode(PreviewMode.SPLIT)
                        Key.Three -> changeMode(PreviewMode.PREVIEW)
                        else -> {
                            if (!editing || state.search.visible) return@onPreviewKeyEvent false
                            val command = when (event.key) {
                                Key.B -> MarkdownCommandKind.BOLD
                                Key.I -> MarkdownCommandKind.ITALIC
                                Key.K -> MarkdownCommandKind.LINK
                                else -> return@onPreviewKeyEvent false
                            }
                            dispatch(EditorAction.ApplyMarkdown(command))
                        }
                    }
                    true
                },
        ) {
            AnimatedVisibility(
                visible = topVisible || state.search.visible,
                enter = expandVertically(tween(CHROME_ANIMATION_MILLIS), expandFrom = Alignment.Top),
                exit = shrinkVertically(tween(CHROME_ANIMATION_MILLIS), shrinkTowards = Alignment.Top),
            ) {
                Column(Modifier.testTag("top_controls")) {
                    if (state.search.visible) {
                        FindReplaceBar(state.search, dispatch)
                    } else {
                        EditorTitleBar(
                            state, isLandscape,
                            dispatch = { if (it is EditorAction.SetPreviewMode) changeMode(it.value) else dispatch(it) },
                            onOpenLibrary = onOpenLibrary, onInfo = { showInfo = true }, onSave = onSave,
                            onNew = onNew, onOpen = onOpen, onSaveAs = onSaveAs,
                            onSettings = { showSettings = true },
                        )
                    }
                    HorizontalDivider(thickness = 0.5.dp)
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                key(state.documentKey) {
                    EditorAndPreview(
                        mode = state.previewMode,
                        editor = editorState,
                        preferences = state.preferences,
                        readOnly = !state.initialized || state.isOpening || state.pendingDraft != null,
                        focusRequester = focus,
                        onExternalLink = { pendingExternalLink = it },
                        onContentTap = collapse,
                        onJump = ::jump,
                        pendingOffset = pendingOffset,
                        onJumpHandled = { pendingOffset = null },
                        searchMatch = state.search.run { matches.getOrNull(currentIndex) },
                        landscape = isLandscape,
                    )
                }
                if (!topVisible && !state.search.visible) {
                    EdgeRevealZone(RevealEdge.TOP, { topVisible = true }, Modifier.align(Alignment.TopCenter))
                }
                if (!bottomVisible && editing && !state.search.visible) {
                    EdgeRevealZone(RevealEdge.BOTTOM, { bottomVisible = true }, Modifier.align(Alignment.BottomCenter))
                }
                SnackbarHost(snackbarHost, Modifier.align(Alignment.BottomCenter))
            }
            AnimatedVisibility(
                visible = bottomVisible && editing && !state.search.visible && !state.isOpening,
                enter = expandVertically(tween(CHROME_ANIMATION_MILLIS), expandFrom = Alignment.Bottom),
                exit = shrinkVertically(tween(CHROME_ANIMATION_MILLIS), shrinkTowards = Alignment.Bottom),
            ) {
                Column(Modifier.testTag("bottom_controls")) {
                    HorizontalDivider(thickness = 0.5.dp)
                    MarkdownToolbar(editorState, dispatch) {
                        if (editing && !state.isOpening) {
                            focus.requestFocus()
                            keyboard?.show()
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            preferences = state.preferences, dispatch = dispatch,
            defaultProjectLocation = defaultProjectLocation,
            onChooseProjectLocation = { showSettings = false; onChooseProjectLocation() },
            onDismiss = { showSettings = false },
        )
    }
    if (showInfo) {
        DocumentInfoDialog(
            name = state.displayName,
            editor = editorState,
            onJump = { showInfo = false; jump(it) },
            onDismiss = { showInfo = false },
        )
    }

    state.pendingDraft?.let { draft ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.restore_draft_title)) },
            text = {
                Text(stringResource(
                    R.string.restore_draft_message,
                    draft.displayName,
                    formatDocumentDate(draft.updatedAt),
                ))
            },
            confirmButton = {
                Button(enabled = !state.busy, onClick = { dispatch(EditorAction.RestoreDraft) }) {
                    Text(stringResource(R.string.restore))
                }
            },
            dismissButton = {
                TextButton(enabled = !state.busy, onClick = { dispatch(EditorAction.DiscardDraft) }) {
                    Text(stringResource(R.string.discard))
                }
            },
        )
    }

    state.saveConflict?.let {
        AlertDialog(
            onDismissRequest = { dispatch(EditorAction.DismissSaveConflict) },
            title = { Text(stringResource(R.string.save_conflict_title)) },
            text = { Text(stringResource(R.string.save_conflict_message)) },
            confirmButton = { Button(onClick = onSaveAs) { Text(stringResource(R.string.save_as)) } },
            dismissButton = {
                Row {
                    TextButton(onClick = { dispatch(EditorAction.ReloadAfterConflict) }) {
                        Text(stringResource(R.string.reload))
                    }
                    TextButton(onClick = { dispatch(EditorAction.ForceSaveAfterConflict) }) {
                        Text(stringResource(R.string.overwrite), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
        )
    }
    pendingExternalLink?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingExternalLink = null },
            title = { Text(stringResource(R.string.external_link_title)) },
            text = { Text(uri.toString(), maxLines = 6) },
            confirmButton = {
                Button(onClick = { pendingExternalLink = null; onOpenExternalLink(uri) }) {
                    Text(stringResource(R.string.open_link))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalLink = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

package com.example.markdowneditor.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.markdowneditor.R
import com.example.markdowneditor.editor.MarkdownCommandKind
import com.example.markdowneditor.model.EditorUiState
import com.example.markdowneditor.model.PreviewMode
import com.example.markdowneditor.model.SearchState
import com.example.markdowneditor.viewmodel.EditorAction

@Composable
private fun ActionIcon(
    image: ImageVector,
    description: String,
    enabled: Boolean = true,
    selected: Boolean = false,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = if (selected || accent) colors.primary else colors.onSurface,
        ),
    ) {
        Box(
            modifier = Modifier.size(34.dp).background(
                if (selected) colors.primaryContainer else Color.Transparent,
                RoundedCornerShape(10.dp),
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(image, description, Modifier.size(22.dp))
        }
    }
}

private val stacked by lazy { splitIcon(sideBySide = false) }
private val sideBySide by lazy { splitIcon(sideBySide = true) }

private fun splitIcon(sideBySide: Boolean) = ImageVector.Builder(
    name = if (sideBySide) "Columns" else "Rows",
    defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
).apply {
    path(
        stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(4.6f, 3.5f)
        horizontalLineTo(19.4f)
        quadTo(21.5f, 3.5f, 21.5f, 5.6f)
        verticalLineTo(18.4f)
        quadTo(21.5f, 20.5f, 19.4f, 20.5f)
        horizontalLineTo(4.6f)
        quadTo(2.5f, 20.5f, 2.5f, 18.4f)
        verticalLineTo(5.6f)
        quadTo(2.5f, 3.5f, 4.6f, 3.5f)
        close()
        if (sideBySide) {
            moveTo(12f, 3.5f)
            verticalLineTo(20.5f)
        } else {
            moveTo(2.5f, 12f)
            horizontalLineTo(21.5f)
        }
    }
}.build()

@Composable
internal fun EditorTitleBar(
    state: EditorUiState,
    landscape: Boolean,
    dispatch: (EditorAction) -> Unit,
    onOpenLibrary: () -> Unit,
    onInfo: () -> Unit,
    onSave: () -> Unit,
    onNew: () -> Unit,
    onOpen: () -> Unit,
    onSaveAs: () -> Unit,
    onSettings: () -> Unit,
) {
    val split = state.previewMode == PreviewMode.SPLIT
    val preview = state.previewMode == PreviewMode.PREVIEW
    val colors = MaterialTheme.colorScheme
    val unsaved = stringResource(R.string.unsaved)
    val splitGlyph = if (landscape) sideBySide else stacked
    val splitLabel = if (split) R.string.mode_editor else R.string.mode_split
    val toggleSplit = {
        dispatch(EditorAction.SetPreviewMode(if (split) PreviewMode.EDITOR else PreviewMode.SPLIT))
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 356.dp || maxWidth < 400.dp && LocalDensity.current.fontScale > 1.2f
        val showChevron = maxWidth >= 310.dp
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp).heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionIcon(
                Icons.Outlined.FolderOpen, stringResource(R.string.library_title),
                enabled = !state.busy, onClick = onOpenLibrary,
            )
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp)
                    .clickable(
                        enabled = !state.busy,
                        onClickLabel = stringResource(R.string.document_info),
                        onClick = onInfo,
                    )
                    .semantics { if (state.isModified) stateDescription = unsaved }
                    .padding(start = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.displayName,
                    style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (state.isModified) {
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(6.dp).background(colors.primary, CircleShape))
                }
                if (showChevron) {
                    Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                }
            }
            if (state.isOpening || state.isSaving) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(19.dp), strokeWidth = 2.dp)
                }
            } else {
                ActionIcon(
                    Icons.Outlined.Save, stringResource(R.string.save_document),
                    enabled = !state.busy && (state.documentUri == null || state.isModified),
                    accent = state.isModified, onClick = onSave,
                )
            }
            if (!compact) {
                ActionIcon(splitGlyph, stringResource(splitLabel), selected = split, onClick = toggleSplit)
            }
            ActionIcon(
                if (preview) Icons.Outlined.ModeEdit else Icons.Outlined.Visibility,
                stringResource(if (preview) R.string.mode_editor else R.string.mode_preview),
                accent = preview,
            ) {
                dispatch(EditorAction.SetPreviewMode(if (preview) PreviewMode.EDITOR else PreviewMode.PREVIEW))
            }
            Box {
                var expanded by remember { mutableStateOf(false) }
                ActionIcon(Icons.Outlined.MoreHoriz, stringResource(R.string.more)) { expanded = true }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    fun closeThen(action: () -> Unit) { expanded = false; action() }
                    MenuAction(R.string.new_document, Icons.AutoMirrored.Outlined.NoteAdd, !state.busy) { closeThen(onNew) }
                    MenuAction(R.string.open_document, Icons.Outlined.FileOpen, !state.busy) { closeThen(onOpen) }
                    MenuAction(R.string.save_as, Icons.Outlined.SaveAs, !state.busy) { closeThen(onSaveAs) }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    if (compact) MenuAction(splitLabel, splitGlyph) { closeThen(toggleSplit) }
                    MenuAction(R.string.find_replace, Icons.Outlined.Search, !state.isOpening) {
                        closeThen { dispatch(EditorAction.SetSearchVisible(true)) }
                    }
                    MenuAction(R.string.document_info, Icons.AutoMirrored.Outlined.List) { closeThen(onInfo) }
                    MenuAction(R.string.settings, Icons.Outlined.Settings) { closeThen(onSettings) }
                }
            }
        }
    }
}

@Composable
private fun MenuAction(label: Int, icon: ImageVector, enabled: Boolean = true, click: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, null, Modifier.size(21.dp)) },
        enabled = enabled,
        onClick = click,
    )
}

private val headingCommands = listOf(
    MarkdownCommandKind.HEADING,
    MarkdownCommandKind.HEADING_2,
    MarkdownCommandKind.HEADING_3,
    MarkdownCommandKind.HEADING_4,
    MarkdownCommandKind.HEADING_5,
    MarkdownCommandKind.HEADING_6,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MarkdownToolbar(
    editor: TextFieldState,
    dispatch: (EditorAction) -> Unit,
    onFocus: () -> Unit,
) {
    fun apply(kind: MarkdownCommandKind) {
        dispatch(EditorAction.ApplyMarkdown(kind))
        onFocus()
    }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val italic = maxWidth >= 391.dp
        val list = maxWidth >= 343.dp
        val math = maxWidth >= 288.dp
        Row(
            Modifier.widthIn(max = 540.dp).fillMaxWidth().heightIn(min = 50.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionIcon(Icons.AutoMirrored.Outlined.Undo, stringResource(R.string.undo), editor.undoState.canUndo) {
                dispatch(EditorAction.Undo)
            }
            ActionIcon(Icons.AutoMirrored.Outlined.Redo, stringResource(R.string.redo), editor.undoState.canRedo) {
                dispatch(EditorAction.Redo)
            }
            if (this@BoxWithConstraints.maxWidth >= 300.dp) VerticalDivider(Modifier.height(20.dp))
            Box {
                var expanded by remember { mutableStateOf(false) }
                ActionIcon(Icons.Outlined.Title, stringResource(R.string.heading)) { expanded = true }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    headingCommands.chunked(3).forEachIndexed { row, commands ->
                        Row(Modifier.padding(horizontal = 6.dp)) {
                            commands.forEachIndexed { column, kind ->
                                TextButton(onClick = { expanded = false; apply(kind) }) {
                                    Text("H${row * 3 + column + 1}", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
            ActionIcon(Icons.Outlined.FormatBold, stringResource(R.string.bold)) { apply(MarkdownCommandKind.BOLD) }
            if (italic) {
                ActionIcon(Icons.Outlined.FormatItalic, stringResource(R.string.italic)) { apply(MarkdownCommandKind.ITALIC) }
            }
            if (list) {
                ActionIcon(Icons.AutoMirrored.Outlined.FormatListBulleted, stringResource(R.string.bullet_list)) {
                    apply(MarkdownCommandKind.BULLET_LIST)
                }
            }
            if (math) {
                Box {
                    var expanded by remember { mutableStateOf(false) }
                    ActionIcon(Icons.Outlined.Functions, stringResource(R.string.math)) { expanded = true }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        MathItems { expanded = false; apply(it) }
                    }
                }
            }
            Box {
                var expanded by remember { mutableStateOf(false) }
                ActionIcon(Icons.Outlined.Add, stringResource(R.string.more_formats), accent = true) { expanded = true }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    fun choose(kind: MarkdownCommandKind) { expanded = false; apply(kind) }
                    if (!italic) MenuAction(R.string.italic, Icons.Outlined.FormatItalic) { choose(MarkdownCommandKind.ITALIC) }
                    if (!list) MenuAction(R.string.bullet_list, Icons.AutoMirrored.Outlined.FormatListBulleted) {
                        choose(MarkdownCommandKind.BULLET_LIST)
                    }
                    MenuAction(R.string.ordered_list, Icons.Outlined.FormatListNumbered) { choose(MarkdownCommandKind.ORDERED_LIST) }
                    MenuAction(R.string.task_list, Icons.Outlined.Checklist) { choose(MarkdownCommandKind.TASK_LIST) }
                    MenuAction(R.string.quote, Icons.Outlined.FormatQuote) { choose(MarkdownCommandKind.QUOTE) }
                    MenuAction(R.string.link, Icons.Outlined.Link) { choose(MarkdownCommandKind.LINK) }
                    MenuAction(R.string.table, Icons.Outlined.TableChart) { choose(MarkdownCommandKind.TABLE) }
                    MenuAction(R.string.strikethrough, Icons.Outlined.StrikethroughS) { choose(MarkdownCommandKind.STRIKETHROUGH) }
                    MenuAction(R.string.inline_code, Icons.Outlined.Code) { choose(MarkdownCommandKind.INLINE_CODE) }
                    MenuAction(R.string.code_block, Icons.Outlined.DataObject) { choose(MarkdownCommandKind.CODE_BLOCK) }
                    if (!math) MathItems(::choose)
                }
            }
        }
    }
}

@Composable
private fun MathItems(choose: (MarkdownCommandKind) -> Unit) {
    val options = listOf(
        R.string.inline_dollar_math to MarkdownCommandKind.INLINE_DOLLAR_MATH,
        R.string.inline_bracket_math to MarkdownCommandKind.INLINE_BRACKET_MATH,
        R.string.display_dollar_math to MarkdownCommandKind.DISPLAY_DOLLAR_MATH,
        R.string.display_bracket_math to MarkdownCommandKind.DISPLAY_BRACKET_MATH,
    )
    options.forEach { (label, command) ->
        DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { choose(command) })
    }
}

@Composable
internal fun FindReplaceBar(search: SearchState, dispatch: (EditorAction) -> Unit) {
    var replace by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val found = !search.searching && search.matches.isNotEmpty()
    LaunchedEffect(Unit) { focus.requestFocus() }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("search_controls")) {
        val wide = maxWidth >= 560.dp
        val compact = maxWidth < 350.dp
        Column(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ActionIcon(
                    Icons.Outlined.FindReplace, stringResource(R.string.replace_current), selected = replace,
                ) { replace = !replace }
                SearchField(
                    search.query, R.string.find_hint,
                    { dispatch(EditorAction.SetSearchQuery(it)) },
                    { dispatch(EditorAction.FindNext) },
                    Modifier.weight(if (wide && replace) 1.25f else 1f)
                        .focusRequester(focus).testTag("find_input"),
                    suffix = {
                        if (search.query.isNotEmpty()) {
                            Text(
                                search.currentLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = if (compact) 56.dp else 88.dp)
                                    .padding(start = 3.dp),
                            )
                        }
                    },
                )
                ActionIcon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.find_previous), found) {
                    dispatch(EditorAction.FindPrevious)
                }
                ActionIcon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.find_next), found) {
                    dispatch(EditorAction.FindNext)
                }
                if (replace && wide) ReplacementControls(search, found, dispatch)
                ActionIcon(Icons.Outlined.Close, stringResource(R.string.close)) {
                    dispatch(EditorAction.SetSearchVisible(false))
                }
            }
            if (replace && !wide) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ReplacementControls(search, found, dispatch)
                }
            }
        }
    }
}

@Composable
private fun RowScope.ReplacementControls(
    search: SearchState,
    found: Boolean,
    dispatch: (EditorAction) -> Unit,
) {
    val label = stringResource(R.string.match_case)
    IconToggleButton(
        checked = search.matchCase, onCheckedChange = { dispatch(EditorAction.SetMatchCase(it)) },
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        Text(
            "Aa", maxLines = 1,
            color = if (search.matchCase) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (search.matchCase) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.background(
                if (search.matchCase) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                RoundedCornerShape(8.dp),
            ).padding(4.dp),
        )
    }
    SearchField(
        search.replacement, R.string.replacement_hint,
        { dispatch(EditorAction.SetReplacement(it)) },
        { if (found) dispatch(EditorAction.ReplaceCurrent) },
        Modifier.weight(1f).testTag("replacement_input"),
    )
    TextButton(
        onClick = { dispatch(EditorAction.ReplaceCurrent) }, enabled = found,
        contentPadding = PaddingValues(horizontal = 6.dp),
    ) { Text(stringResource(R.string.replace_current), maxLines = 1) }
    TextButton(
        onClick = { dispatch(EditorAction.ReplaceAll) }, enabled = found,
        contentPadding = PaddingValues(horizontal = 6.dp),
    ) { Text(stringResource(R.string.replace_all), maxLines = 1) }
}

@Composable
private fun SearchField(
    value: String,
    hint: Int,
    onChange: (String) -> Unit,
    onEnter: () -> Unit,
    modifier: Modifier,
    suffix: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface, fontSize = 15.sp),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onSearch = { onEnter() }),
        decorationBox = { field ->
            Row(
                Modifier.clip(RoundedCornerShape(10.dp)).background(colors.surfaceVariant)
                    .heightIn(min = 40.dp).padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(
                        stringResource(hint), color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    )
                    field()
                }
                suffix()
            }
        },
    )
}

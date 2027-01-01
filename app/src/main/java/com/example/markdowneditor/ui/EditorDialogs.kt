package com.example.markdowneditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.markdowneditor.R
import com.example.markdowneditor.editor.DocumentInfo
import com.example.markdowneditor.editor.MarkdownStructure
import com.example.markdowneditor.model.EditorPreferences
import com.example.markdowneditor.model.PreviewMode
import com.example.markdowneditor.model.ThemeMode
import com.example.markdowneditor.viewmodel.EditorAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DocumentInfoDialog(
    name: String,
    editor: TextFieldState,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val info by produceState<DocumentInfo?>(null, editor) {
        val text = editor.text.toString()
        val cursor = editor.selection.end
        value = withContext(Dispatchers.Default) { MarkdownStructure.inspect(text, cursor) }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("document_info"),
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
            Text(
                name, style = MaterialTheme.typography.titleLarge, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp),
            )
            info?.let { data ->
                Text(
                    stringResource(R.string.document_stats, data.characters, data.words, data.line, data.column),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                )
                if (data.headings.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(top = 6.dp))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("outline")) {
                        items(data.headings, key = { it.offset }) { heading ->
                            Row(
                                Modifier.fillMaxWidth().clickable { onJump(heading.offset) }
                                    .heightIn(min = 48.dp)
                                    .padding(start = (24 + (heading.level - 1) * 14).dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    heading.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (heading.level <= 2) FontWeight.SemiBold else FontWeight.Normal,
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsDialog(
    preferences: EditorPreferences,
    dispatch: (EditorAction) -> Unit,
    onDismiss: () -> Unit,
    defaultProjectLocation: String?,
    onChooseProjectLocation: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        dragHandle = null,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp).testTag("settings_panel"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, stringResource(R.string.close)) }
            }
            ChoiceRow(
                R.string.theme, preferences.themeMode,
                listOf(
                    ThemeMode.SYSTEM to R.string.theme_system,
                    ThemeMode.LIGHT to R.string.theme_light,
                    ThemeMode.DARK to R.string.theme_dark,
                ),
            ) { dispatch(EditorAction.SetThemeMode(it)) }
            ChoiceRow(
                R.string.default_mode, preferences.defaultPreviewMode,
                listOf(
                    PreviewMode.EDITOR to R.string.mode_editor,
                    PreviewMode.SPLIT to R.string.mode_split,
                    PreviewMode.PREVIEW to R.string.mode_preview,
                ),
            ) { dispatch(EditorAction.SetDefaultPreviewMode(it)) }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.font_size), Modifier.weight(1f))
                val size = preferences.fontSizeSp
                IconButton(onClick = { dispatch(EditorAction.SetFontSize(size - 1)) }, enabled = size > 12) {
                    Icon(Icons.Outlined.Remove, stringResource(R.string.smaller))
                }
                Text(size.toString(), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { dispatch(EditorAction.SetFontSize(size + 1)) }, enabled = size < 24) {
                    Icon(Icons.Outlined.Add, stringResource(R.string.larger))
                }
            }
            Row(
                Modifier.heightIn(min = 54.dp).clickable {
                    dispatch(EditorAction.SetWordWrap(!preferences.wordWrap))
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.word_wrap), Modifier.weight(1f))
                Switch(checked = preferences.wordWrap, onCheckedChange = null)
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onChooseProjectLocation)
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.project_directory))
                    Text(
                        defaultProjectLocation ?: stringResource(R.string.unset),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(Icons.Outlined.ChevronRight, null, tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun <T> ChoiceRow(title: Int, selected: T, entries: List<Pair<T, Int>>, onSelect: (T) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        stringResource(title), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
    )
    Row(
        Modifier.fillMaxWidth().selectableGroup().background(colors.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(3.dp),
    ) {
        entries.forEach { (value, label) ->
            val active = value == selected
            Box(
                Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (active) colors.surface else colors.surfaceVariant)
                    .selectable(active, role = Role.RadioButton, onClick = { onSelect(value) })
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (active) colors.primary else colors.onSurfaceVariant,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

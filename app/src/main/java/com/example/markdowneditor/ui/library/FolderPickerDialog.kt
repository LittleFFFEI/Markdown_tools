package com.example.markdowneditor.ui.library

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.markdowneditor.R
import com.example.markdowneditor.model.LibraryEntry
import com.example.markdowneditor.model.LibraryLocation

/**
 * Folder-only navigator used before moving an entry. The caller remains responsible
 * for validating the operation and performing the actual filesystem mutation.
 */
@Composable
fun FolderPickerDialog(
    root: LibraryLocation,
    entry: LibraryEntry,
    loadFolders: suspend (Uri) -> List<LibraryEntry>,
    onMove: (Uri) -> Unit,
    onDismiss: () -> Unit,
) {
    val path = remember(root.uri.toString()) { mutableStateListOf(root) }
    val current = path.last()
    var folders by remember { mutableStateOf<List<LibraryEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(current.uri, reloadToken) {
        isLoading = true
        loadFailed = false
        runCatching { loadFolders(current.uri) }
            .onSuccess { loaded ->
                folders = loaded
                    .asSequence()
                    .filter { it.isDirectory && it.uri != entry.uri }
                    .toList()
                isLoading = false
            }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                folders = emptyList()
                loadFailed = true
                isLoading = false
            }
    }

    AlertDialog(
        modifier = Modifier.testTag("library_folder_picker_dialog"),
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.library_move_title, entry.name))
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            if (path.size > 1) path.removeAt(path.lastIndex)
                        },
                        enabled = path.size > 1,
                        modifier = Modifier.testTag("library_folder_picker_back"),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.library_folder_up),
                        )
                    }
                    FolderPickerBreadcrumbs(
                        path = path,
                        onNavigate = { index ->
                            while (path.lastIndex > index) path.removeAt(path.lastIndex)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                HorizontalDivider()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 360.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        isLoading -> CircularProgressIndicator(
                            modifier = Modifier.testTag("library_folder_picker_loading"),
                        )

                        loadFailed -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                stringResource(R.string.library_folder_load_failed),
                                color = MaterialTheme.colorScheme.error,
                            )
                            TextButton(
                                onClick = { reloadToken++ },
                                modifier = Modifier.testTag("library_folder_picker_retry"),
                            ) {
                                Text(stringResource(R.string.library_retry))
                            }
                        }

                        folders.isEmpty() -> Text(
                            stringResource(R.string.library_no_subfolders),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("library_folder_picker_empty"),
                        )

                        else -> LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("library_folder_picker_list"),
                            contentPadding = PaddingValues(vertical = 4.dp),
                        ) {
                            items(folders, key = { it.uri.toString() }) { folder ->
                                ListItem(
                                    headlineContent = {
                                        Text(
                                            folder.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    leadingContent = {
                                        Icon(Icons.Default.Folder, contentDescription = null)
                                    },
                                    trailingContent = {
                                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            path += LibraryLocation(folder.uri, folder.name)
                                        }
                                        .testTag("library_folder_picker_item_${folder.uri}"),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onMove(current.uri) },
                enabled = entry.parentUri != current.uri && !isLoading && !loadFailed,
                modifier = Modifier.testTag("library_folder_picker_confirm"),
            ) {
                Text(stringResource(R.string.library_move_here))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("library_folder_picker_cancel"),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun FolderPickerBreadcrumbs(
    path: List<LibraryLocation>,
    onNavigate: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.testTag("library_folder_picker_path"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(path, key = { _, item -> item.uri.toString() }) { index, item ->
            if (index > 0) {
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = { onNavigate(index) },
                modifier = Modifier.testTag("library_folder_picker_breadcrumb_$index"),
            ) {
                Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

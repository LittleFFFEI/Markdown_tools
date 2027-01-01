package com.example.markdowneditor.ui.library

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.markdowneditor.R
import com.example.markdowneditor.model.LibraryEntry
import com.example.markdowneditor.model.LibraryLocation
import com.example.markdowneditor.model.LibrarySection
import com.example.markdowneditor.model.RecentDocument
import com.example.markdowneditor.model.TrashEntry
import com.example.markdowneditor.ui.ScreenBackHandler
import com.example.markdowneditor.ui.formatDocumentDate
import com.example.markdowneditor.viewmodel.LibraryUiState

/**
 * Full-screen document library. The composable owns only transient dialog/menu state;
 * every filesystem operation is delegated to the supplied callbacks.
 */
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    onBackToEditor: () -> Unit,
    onChooseWorkspace: () -> Unit,
    onChangeWorkspace: () -> Unit,
    onSectionSelected: (LibrarySection) -> Unit,
    onNavigateToPath: (Int) -> Unit,
    onOpenEntry: (LibraryEntry) -> Unit,
    onOpenRecent: (RecentDocument) -> Unit,
    onCreateMarkdown: (String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onCreateProject: (String) -> Unit,
    onImportDocument: () -> Unit,
    onOpenFromDevice: () -> Unit,
    onRenameEntry: (LibraryEntry, String) -> Unit,
    onMoveEntry: (LibraryEntry) -> Unit,
    onMoveToTrash: (LibraryEntry) -> Unit,
    onDeletePermanently: (LibraryEntry) -> Unit,
    onRemoveRecent: (RecentDocument) -> Unit,
    onRestoreTrashEntry: (TrashEntry) -> Unit,
    onDeleteTrashEntryPermanently: (TrashEntry) -> Unit,
    onEmptyTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showNewProject by rememberSaveable { mutableStateOf(false) }
    var createKind by rememberSaveable { mutableStateOf<CreateKind?>(null) }
    var renameUri by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteChoiceUri by rememberSaveable { mutableStateOf<String?>(null) }
    var permanentDeleteUri by rememberSaveable { mutableStateOf<String?>(null) }
    var permanentTrashId by rememberSaveable { mutableStateOf<String?>(null) }
    var showEmptyTrashConfirmation by rememberSaveable { mutableStateOf(false) }

    var search by rememberSaveable(state.section, state.currentDirectory?.uri) { mutableStateOf<String?>(null) }
    ScreenBackHandler(enabled = search != null) { search = null }
    val query = search?.trim().orEmpty()
    val entries = remember(state.entries, query) {
        if (query.isEmpty()) state.entries else state.entries.filter { it.name.contains(query, ignoreCase = true) }
    }
    val recent = remember(state.recentDocuments, query) {
        if (query.isEmpty()) state.recentDocuments else state.recentDocuments.filter { it.displayName.contains(query, ignoreCase = true) }
    }
    val trash = remember(state.trashEntries, query) {
        if (query.isEmpty()) state.trashEntries else state.trashEntries.filter { it.originalName.contains(query, ignoreCase = true) }
    }
    val canSearch = when (state.section) {
        LibrarySection.FILES -> state.entries.isNotEmpty()
        LibrarySection.RECENT -> state.recentDocuments.isNotEmpty()
        LibrarySection.TRASH -> state.trashEntries.isNotEmpty()
    }
    val nothingFound = query.isNotEmpty() && when (state.section) {
        LibrarySection.FILES -> entries.isEmpty()
        LibrarySection.RECENT -> recent.isEmpty()
        LibrarySection.TRASH -> trash.isEmpty()
    }
    val renameEntry = renameUri?.let { uri -> state.entries.firstOrNull { it.uri.toString() == uri } }
    val deleteChoiceEntry = deleteChoiceUri?.let { uri -> state.entries.firstOrNull { it.uri.toString() == uri } }
    val permanentDeleteEntry = permanentDeleteUri?.let { uri -> state.entries.firstOrNull { it.uri.toString() == uri } }
    val permanentTrashEntry = permanentTrashId?.let { id -> state.trashEntries.firstOrNull { it.id == id } }
    Scaffold(
        modifier = modifier.testTag("library_screen"),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            LibraryTopBar(
                selected = state.section, hasWorkspace = state.workspaceTreeUri != null,
                enabled = !state.isLoading,
                onBackToEditor = onBackToEditor, onOpenFromDevice = onOpenFromDevice,
                onChangeWorkspace = onChangeWorkspace, onSelected = onSectionSelected,
                canSearch = canSearch, onSearch = { search = it }, search = search,
                onCloseSearch = { search = null },
            )
        },
        floatingActionButton = {
            if (state.section == LibrarySection.FILES && state.currentDirectory != null &&
                search == null && !state.isLoading
            ) {
                LibraryCreateButton(
                    onCreateProject = { showNewProject = true },
                    onCreateMarkdown = { createKind = CreateKind.MARKDOWN },
                    onCreateFolder = { createKind = CreateKind.FOLDER },
                    onImportDocument = onImportDocument,
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (nothingFound) {
                LibraryEmptyState(Icons.Outlined.Search, stringResource(R.string.no_results), "library_no_results")
            } else if (!state.isLoading || canSearch) {
                when (state.section) {
                    LibrarySection.FILES -> FilesContent(
                        workspaceSelected = state.currentDirectory != null,
                        path = state.path, entries = entries, onChooseWorkspace = onChooseWorkspace,
                        onNavigateToPath = onNavigateToPath, onOpenEntry = onOpenEntry,
                        onRenameEntry = { renameUri = it.uri.toString() },
                        onMoveEntry = onMoveEntry, onDeleteEntry = { deleteChoiceUri = it.uri.toString() },
                    )
                    LibrarySection.RECENT -> RecentContent(
                        documents = recent, onOpenDocument = onOpenRecent,
                        onOpenFromDevice = onOpenFromDevice, onRemoveDocument = onRemoveRecent,
                    )
                    LibrarySection.TRASH -> TrashContent(
                        entries = trash, onRestore = onRestoreTrashEntry,
                        onRequestPermanentDelete = { permanentTrashId = it.id },
                        onRequestEmptyTrash = if (query.isEmpty()) {
                            { showEmptyTrashConfirmation = true }
                        } else null,
                    )
                }
            }
            if (state.isLoading) {
                Box(Modifier.fillMaxSize().testTag("library_loading_overlay").pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }) {
                    var show by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { kotlinx.coroutines.delay(200); show = true }
                    if (show) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("library_loading_indicator"))
                }
            }
        }
    }

    if (showNewProject) LibraryNameDialog(
        title = stringResource(R.string.library_create_project),
        initialValue = "",
        confirmLabel = stringResource(R.string.library_create),
        testTag = "library_create_project_dialog",
        onConfirm = { showNewProject = false; onCreateProject(it) },
        onDismiss = { showNewProject = false },
    )

    when (createKind) {
        CreateKind.MARKDOWN -> LibraryNameDialog(
            title = stringResource(R.string.library_new_markdown_title),
            initialValue = "",
            confirmLabel = stringResource(R.string.library_create),
            testTag = "library_create_markdown_dialog",
            onConfirm = { enteredName ->
                createKind = null
                onCreateMarkdown(enteredName.withMarkdownExtension())
            },
            onDismiss = { createKind = null },
        )

        CreateKind.FOLDER -> LibraryNameDialog(
            title = stringResource(R.string.library_new_folder_title),
            initialValue = "",
            confirmLabel = stringResource(R.string.library_create),
            testTag = "library_create_folder_dialog",
            onConfirm = { enteredName ->
                createKind = null
                onCreateFolder(enteredName)
            },
            onDismiss = { createKind = null },
        )

        null -> Unit
    }

    renameEntry?.let { entry ->
        LibraryNameDialog(
            title = stringResource(R.string.library_rename_title, entry.name),
            initialValue = entry.name,
            file = !entry.isDirectory,
            confirmLabel = stringResource(R.string.library_rename),
            testTag = "library_rename_dialog",
            onConfirm = { newName ->
                renameUri = null
                onRenameEntry(entry, newName)
            },
            onDismiss = { renameUri = null },
        )
    }

    deleteChoiceEntry?.let { entry ->
        DeleteChoiceDialog(
            itemName = entry.name,
            onMoveToTrash = {
                deleteChoiceUri = null
                onMoveToTrash(entry)
            },
            onRequestPermanentDelete = {
                deleteChoiceUri = null
                permanentDeleteUri = entry.uri.toString()
            },
            onDismiss = { deleteChoiceUri = null },
        )
    }

    permanentDeleteEntry?.let { entry ->
        PermanentDeleteDialog(
            itemName = entry.name,
            testTag = "library_permanent_delete_entry_dialog",
            onConfirm = {
                permanentDeleteUri = null
                onDeletePermanently(entry)
            },
            onDismiss = { permanentDeleteUri = null },
        )
    }

    permanentTrashEntry?.let { entry ->
        PermanentDeleteDialog(
            itemName = entry.originalName,
            testTag = "library_permanent_delete_trash_dialog",
            onConfirm = {
                permanentTrashId = null
                onDeleteTrashEntryPermanently(entry)
            },
            onDismiss = { permanentTrashId = null },
        )
    }

    if (showEmptyTrashConfirmation) {
        EmptyTrashDialog(
            itemCount = state.trashEntries.size,
            onConfirm = {
                showEmptyTrashConfirmation = false
                onEmptyTrash()
            },
            onDismiss = { showEmptyTrashConfirmation = false },
        )
    }
}

@Composable
private fun LibraryTopBar(
    selected: LibrarySection,
    hasWorkspace: Boolean,
    enabled: Boolean,
    onBackToEditor: () -> Unit,
    onOpenFromDevice: () -> Unit,
    onChangeWorkspace: () -> Unit,
    onSelected: (LibrarySection) -> Unit,
    canSearch: Boolean,
    onSearch: (String) -> Unit,
    search: String?,
    onCloseSearch: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
            .testTag("library_top_bar"),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = if (search == null) onBackToEditor else onCloseSearch,
                modifier = Modifier.testTag("library_back_to_editor"),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    stringResource(if (search == null) R.string.library_back_to_editor else R.string.close),
                )
            }
            if (search != null) {
                val requester = remember { FocusRequester() }
                LaunchedEffect(Unit) { requester.requestFocus() }
                BasicTextField(
                    value = search, onValueChange = onSearch, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier.weight(1f).focusRequester(requester).testTag("library_filter"),
                    decorationBox = { field ->
                        Box(Modifier.fillMaxWidth().heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
                            if (search.isEmpty()) Text(stringResource(R.string.library_filter_hint), color = colors.onSurfaceVariant)
                            field()
                        }
                    },
                )
                if (search.isNotEmpty()) IconButton(onClick = { onSearch("") }) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.clear))
                }
            } else {
                Text(
                    stringResource(R.string.library_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                if (canSearch) IconButton(onClick = { onSearch("") }) {
                    Icon(Icons.Outlined.Search, stringResource(R.string.search), Modifier.size(22.dp))
                }
                if (selected != LibrarySection.TRASH) {
                    IconButton(
                        onClick = onOpenFromDevice,
                        enabled = enabled, modifier = Modifier.testTag("library_open_from_device"),
                    ) {
                        Icon(Icons.Outlined.FileOpen, stringResource(R.string.library_open_from_device), Modifier.size(22.dp))
                    }
                }
                if (hasWorkspace && selected == LibrarySection.FILES) {
                    IconButton(
                        onClick = onChangeWorkspace,
                        enabled = enabled, modifier = Modifier.testTag("library_change_workspace"),
                    ) {
                        Icon(Icons.Outlined.FolderOpen, stringResource(R.string.library_change_workspace), Modifier.size(22.dp))
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().selectableGroup().testTag("library_sections"),
        ) {
            LibrarySection.entries.forEach { section ->
                val active = section == selected
                val title = when (section) {
                    LibrarySection.FILES -> R.string.library_section_files
                    LibrarySection.RECENT -> R.string.library_section_recent
                    LibrarySection.TRASH -> R.string.library_section_trash
                }
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp)
                        .selectable(active, role = Role.Tab, onClick = {
                            if (!active) {
                                onCloseSearch()
                                onSelected(section)
                            }
                        }).testTag("library_section_${section.name.lowercase()}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(title), style = MaterialTheme.typography.titleSmall,
                        color = if (active) colors.primary else colors.onSurfaceVariant,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    if (active) Box(
                        Modifier.align(Alignment.BottomCenter).width(34.dp).height(2.dp)
                            .background(colors.primary, RoundedCornerShape(1.dp)),
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp)
    }
}

@Composable
private fun LibraryCreateButton(
    onCreateProject: () -> Unit,
    onCreateMarkdown: () -> Unit,
    onCreateFolder: () -> Unit,
    onImportDocument: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FloatingActionButton(
            onClick = { expanded = true },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.testTag("library_create_fab"),
        ) {
            Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.library_create))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_create_project)) },
                leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                onClick = { expanded = false; onCreateProject() },
                modifier = Modifier.testTag("library_create_project"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_create_markdown)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, contentDescription = null) },
                onClick = {
                    expanded = false
                    onCreateMarkdown()
                },
                modifier = Modifier.testTag("library_create_markdown"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_create_folder)) },
                leadingIcon = {
                    Icon(Icons.Outlined.CreateNewFolder, contentDescription = null)
                },
                onClick = {
                    expanded = false
                    onCreateFolder()
                },
                modifier = Modifier.testTag("library_create_folder"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_import_document)) },
                leadingIcon = { Icon(Icons.Outlined.UploadFile, contentDescription = null) },
                onClick = {
                    expanded = false
                    onImportDocument()
                },
                modifier = Modifier.testTag("library_import_document"),
            )
        }
    }
}

@Composable
private fun FilesContent(
    workspaceSelected: Boolean,
    path: List<LibraryLocation>,
    entries: List<LibraryEntry>,
    onChooseWorkspace: () -> Unit,
    onNavigateToPath: (Int) -> Unit,
    onOpenEntry: (LibraryEntry) -> Unit,
    onRenameEntry: (LibraryEntry) -> Unit,
    onMoveEntry: (LibraryEntry) -> Unit,
    onDeleteEntry: (LibraryEntry) -> Unit,
) {
    if (!workspaceSelected) {
        LibraryEmptyState(
            icon = Icons.Outlined.FolderOpen,
            title = stringResource(R.string.library_workspace_empty_title),
            actionLabel = stringResource(R.string.library_choose_workspace),
            onAction = onChooseWorkspace,
            testTag = "library_workspace_empty",
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        BreadcrumbBar(path = path, onNavigateToPath = onNavigateToPath)
        HorizontalDivider()
        if (entries.isEmpty()) {
            LibraryEmptyState(
                icon = Icons.Outlined.CreateNewFolder,
                title = stringResource(R.string.library_folder_empty_title),
                    testTag = "library_folder_empty",
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("library_file_list"),
                contentPadding = PaddingValues(bottom = 88.dp),
            ) {
                items(entries, key = { it.uri.toString() }) { entry ->
                    LibraryEntryRow(
                        entry = entry,
                        onOpen = { onOpenEntry(entry) },
                        onRename = { onRenameEntry(entry) },
                        onMove = { onMoveEntry(entry) },
                        onDelete = { onDeleteEntry(entry) },
                    )
                    HorizontalDivider(Modifier.padding(start = 56.dp), thickness = 0.5.dp)
                }
            }
        }
    }
}

@Composable
private fun BreadcrumbBar(
    path: List<LibraryLocation>,
    onNavigateToPath: (Int) -> Unit,
) {
    val scroll = rememberLazyListState()
    LaunchedEffect(path) { if (path.isNotEmpty()) scroll.scrollToItem(path.lastIndex) }
    LazyRow(
        state = scroll,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("library_breadcrumbs"),
        contentPadding = PaddingValues(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(path, key = { _, location -> location.uri.toString() }) {
                index,
                location,
            ->
            if (index > 0) {
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            TextButton(
                onClick = { if (index != path.lastIndex) onNavigateToPath(index) },
                modifier = Modifier.testTag("library_breadcrumb_$index"),
            ) {
                Text(
                    text = location.name,
                    maxLines = 1,
                    fontWeight = if (index == path.lastIndex) {
                        FontWeight.SemiBold
                    } else {
                        FontWeight.Normal
                    },
                )
            }
        }
    }
}

@Composable
private fun LibraryEntryRow(
    entry: LibraryEntry,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val supportingText = remember(context, entry) {
        buildList {
            entry.size?.takeIf { !entry.isDirectory }?.let { add(Formatter.formatShortFileSize(context, it)) }
            entry.lastModified?.takeIf { it > 0L }?.let { add(formatDocumentDate(it)) }
        }.joinToString(" · ")
    }

    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .testTag("library_item_${entry.uri}"),
        leadingContent = {
            Icon(
                if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description, null,
                tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        headlineContent = {
            Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = if (supportingText.isNotEmpty()) {
            {
                Text(
                    supportingText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            null
        },
        trailingContent = {
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("library_item_menu_${entry.uri}"),
                ) {
                    Icon(
                        Icons.Outlined.MoreHoriz,
                        contentDescription = stringResource(R.string.library_more_actions),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_rename)) },
                        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                        enabled = entry.canRename,
                        onClick = {
                            menuExpanded = false
                            onRename()
                        },
                        modifier = Modifier.testTag("library_item_rename"),
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_move)) },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null)
                        },
                        enabled = entry.canMove,
                        onClick = {
                            menuExpanded = false
                            onMove()
                        },
                        modifier = Modifier.testTag("library_item_move"),
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(R.string.library_delete),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        enabled = entry.canDelete,
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                        modifier = Modifier.testTag("library_item_delete"),
                    )
                }
            }
        },
    )
}

@Composable
private fun RecentContent(
    documents: List<RecentDocument>,
    onOpenDocument: (RecentDocument) -> Unit,
    onOpenFromDevice: () -> Unit,
    onRemoveDocument: (RecentDocument) -> Unit,
) {
    if (documents.isEmpty()) {
        LibraryEmptyState(
            icon = Icons.Outlined.History,
            title = stringResource(R.string.library_recent_empty_title),
            actionLabel = stringResource(R.string.library_open_from_device),
            onAction = onOpenFromDevice,
            testTag = "library_recent_empty",
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize().testTag("library_recent_list")) {
        itemsIndexed(documents, key = { _, item -> item.uri }) { index, document ->
            RecentDocumentRow(
                document = document,
                latest = index == 0,
                onOpen = { onOpenDocument(document) },
                onRemove = { onRemoveDocument(document) },
            )
            HorizontalDivider(Modifier.padding(start = 56.dp), thickness = 0.5.dp)
        }
    }
}

@Composable
private fun RecentDocumentRow(
    document: RecentDocument,
    latest: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .testTag(if (latest) "library_continue_editing" else "library_recent_item_${document.uri}"),
        leadingContent = {
            Icon(Icons.Outlined.Description, null, tint = if (latest) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        },
        headlineContent = {
            Text(document.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            Text(
                (if (latest) stringResource(R.string.library_continue_editing) + " · " else "") +
                    formatDocumentDate(document.lastOpenedAt),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("library_recent_menu_${document.uri}"),
                ) {
                    Icon(
                        Icons.Outlined.MoreHoriz,
                        contentDescription = stringResource(R.string.library_more_actions),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_remove_recent)) },
                        leadingIcon = {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onRemove()
                        },
                        modifier = Modifier.testTag("library_remove_recent"),
                    )
                }
            }
        },
    )
}

@Composable
private fun TrashContent(
    entries: List<TrashEntry>,
    onRestore: (TrashEntry) -> Unit,
    onRequestPermanentDelete: (TrashEntry) -> Unit,
    onRequestEmptyTrash: (() -> Unit)?,
) {
    if (entries.isEmpty()) {
        LibraryEmptyState(
            icon = Icons.Outlined.DeleteOutline,
            title = stringResource(R.string.library_trash_empty_title),
            testTag = "library_trash_empty",
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize().testTag("library_trash_list")) {
        if (onRequestEmptyTrash != null) {
            item(key = "trash_header") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = onRequestEmptyTrash,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.testTag("library_empty_trash"),
                    ) { Text(stringResource(R.string.library_empty_trash)) }
                }
            }
        }
        items(entries, key = { it.id }) { entry ->
            var menu by remember { mutableStateOf(false) }
            ListItem(
                modifier = Modifier.testTag("library_trash_item_${entry.id}"),
                leadingContent = {
                    Icon(
                        if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description,
                        null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                headlineContent = { Text(entry.originalName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Column {
                        Text(
                            stringResource(R.string.library_deleted_at, formatDocumentDate(entry.deletedAt)),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        entry.originalParentUri?.let {
                            Text(
                                displayLocation(it), style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                trailingContent = {
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Outlined.MoreHoriz, stringResource(R.string.library_more_actions))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_restore)) },
                                leadingIcon = { Icon(Icons.Outlined.RestoreFromTrash, null) },
                                onClick = { menu = false; onRestore(entry) },
                                modifier = Modifier.testTag("library_restore_${entry.id}"),
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_delete_permanently), color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Outlined.DeleteForever, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; onRequestPermanentDelete(entry) },
                                modifier = Modifier.testTag("library_delete_trash_${entry.id}"),
                            )
                        }
                    }
                },
            )
            HorizontalDivider(Modifier.padding(start = 56.dp), thickness = 0.5.dp)
        }
    }
}

@Composable
private fun LibraryEmptyState(
    icon: ImageVector,
    title: String,
    testTag: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp).testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(38.dp))
        Spacer(Modifier.height(14.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("${testTag}_action"),
            ) { Text(actionLabel) }
        }
    }
}

private enum class CreateKind {
    MARKDOWN,
    FOLDER,
}

private fun String.withMarkdownExtension(): String {
    val lower = lowercase()
    return if (
        lower.endsWith(".md") ||
        lower.endsWith(".markdown") ||
        lower.endsWith(".txt")
    ) {
        this
    } else {
        "$this.md"
    }
}


private fun displayLocation(rawUri: String): String {
    val uri = runCatching { rawUri.toUri() }.getOrNull()
    return Uri.decode(uri?.lastPathSegment ?: rawUri)
}

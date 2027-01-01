package com.example.markdowneditor

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.markdowneditor.data.sameDocumentAs
import com.example.markdowneditor.editor.MarkdownStructure
import com.example.markdowneditor.model.EditorUiState
import com.example.markdowneditor.model.LibraryEntry
import com.example.markdowneditor.ui.EditorScreen
import com.example.markdowneditor.ui.ScreenBackHandler
import com.example.markdowneditor.ui.library.FolderPickerDialog
import com.example.markdowneditor.ui.library.LibraryScreen
import com.example.markdowneditor.ui.theme.MarkdownEditorTheme
import com.example.markdowneditor.viewmodel.EditorAction
import com.example.markdowneditor.viewmodel.EditorViewModel
import com.example.markdowneditor.viewmodel.EditorViewModelFactory
import com.example.markdowneditor.viewmodel.LibraryEvent
import com.example.markdowneditor.viewmodel.LibraryViewModel
import com.example.markdowneditor.viewmodel.LibraryViewModelFactory
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var externalRequest by mutableStateOf<Uri?>(null)

    private fun acceptExternalIntent(incoming: Intent) {
        val uri = when (incoming.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> incoming.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(incoming, Intent.EXTRA_STREAM, Uri::class.java)
                ?: incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            else -> null
        }
        if (uri == null && incoming.action == Intent.ACTION_SEND && incoming.type?.startsWith("text/") == true) {
            editorViewModel.pendingSharedText = (incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)
                ?: incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text)
                ?.toString()?.takeIf(String::isNotEmpty)
            return
        }
        if (uri?.scheme !in setOf("content", "file")) return
        uri?.let {
            runCatching {
                val canRead = incoming.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
                val canWrite = incoming.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0
                when {
                    canRead && canWrite -> contentResolver.takePersistableUriPermission(it,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    canRead -> contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    canWrite -> contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
            }
            externalRequest = it
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        acceptExternalIntent(intent)
    }

    private val editorViewModel: EditorViewModel by viewModels {
        val container = (application as MarkdownEditorApplication).container
        EditorViewModelFactory(
            documentRepository = container.documentRepository,
            draftRepository = container.draftRepository,
            settingsRepository = container.settingsRepository,
            recentDocumentsRepository = container.recentDocumentsRepository,
        )
    }
    private val libraryViewModel: LibraryViewModel by viewModels {
        val container = (application as MarkdownEditorApplication).container
        LibraryViewModelFactory(
            workspaceRepository = container.workspaceRepository,
            recentDocumentsRepository = container.recentDocumentsRepository,
            trashRepository = container.trashRepository,
            settingsRepository = container.settingsRepository,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) acceptExternalIntent(intent)
        else externalRequest = androidx.core.os.BundleCompat.getParcelable(
            savedInstanceState, "pending_external", Uri::class.java,
        )
        enableEdgeToEdge()
        setContent {
            val state by editorViewModel.uiState.collectAsStateWithLifecycle()
            MarkdownEditorTheme(state.preferences.themeMode) {
                MarkdownEditorApp(
                    state = state,
                    editorViewModel = editorViewModel,
                    libraryViewModel = libraryViewModel,
                    externalRequest = externalRequest,
                    onExternalConsumed = { externalRequest = null },
                    sharedText = editorViewModel.pendingSharedText,
                    onSharedTextConsumed = { editorViewModel.pendingSharedText = null },
                    onExit = ::finish,
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putParcelable("pending_external", externalRequest)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        editorViewModel.flushDraft()
        super.onStop()
    }
}

@Composable
private fun MarkdownEditorApp(
    state: EditorUiState,
    editorViewModel: EditorViewModel,
    libraryViewModel: LibraryViewModel,
    onExit: () -> Unit,
    externalRequest: Uri?,
    onExternalConsumed: () -> Unit,
    sharedText: String?,
    onSharedTextConsumed: () -> Unit,
) {
    val context = LocalContext.current
    val libraryState by libraryViewModel.uiState.collectAsStateWithLifecycle()
    val noLinkHandlerMessage = stringResource(R.string.no_link_handler)
    val saveBeforeOperationMessage = stringResource(
        R.string.library_save_before_file_operation,
    )
    var destination by rememberSaveable { mutableStateOf(AppDestination.EDITOR) }
    var pendingAction by rememberSaveable { mutableStateOf<DocumentAction?>(null) }
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingTree by rememberSaveable { mutableStateOf<Uri?>(null) }
    var waitingForSave by rememberSaveable { mutableStateOf<Long?>(null) }
    var moveCandidate by remember { mutableStateOf<LibraryEntry?>(null) }
    val scope = rememberCoroutineScope()

    fun openNow(request: PendingOpenRequest) {
        editorViewModel.dispatch(EditorAction.OpenDocument(request.uri, request.workspaceTreeUri))
        destination = AppDestination.EDITOR
    }

    fun cancelAction() {
        if (pendingAction == DocumentAction.SHARE) onSharedTextConsumed()
        pendingAction = null
        waitingForSave = null
        pendingUri = null
        pendingTree = null
    }

    fun finishAction(action: DocumentAction) {
        pendingAction = null
        waitingForSave = null
        when (action) {
            DocumentAction.NEW -> editorViewModel.dispatch(EditorAction.NewDocument)
            DocumentAction.OPEN -> pendingUri?.let { openNow(PendingOpenRequest(it, pendingTree)) }
            DocumentAction.SHARE -> {
                sharedText?.let { editorViewModel.dispatch(EditorAction.ImportSharedText(it)) }
                onSharedTextConsumed()
                destination = AppDestination.EDITOR
            }
            DocumentAction.EXIT -> onExit()
        }
        pendingUri = null
        pendingTree = null
    }

    fun requestOpen(request: PendingOpenRequest) {
        val current = editorViewModel.uiState.value
        when {
            current.documentUri.sameDocumentAs(request.uri) -> destination = AppDestination.EDITOR
            editorViewModel.hasUnsavedChanges() -> {
                pendingUri = request.uri
                pendingTree = request.workspaceTreeUri
                pendingAction = DocumentAction.OPEN
            }
            else -> openNow(request)
        }
    }

    // Cold external intents must wait for draft recovery instead of replacing a pending draft.
    LaunchedEffect(externalRequest, sharedText, state.busy, state.pendingDraft != null, pendingAction) {
        if (pendingAction == DocumentAction.SHARE && sharedText == null) cancelAction()
        if (state.busy || state.pendingDraft != null || pendingAction != null) return@LaunchedEffect
        if (externalRequest != null) {
            requestOpen(PendingOpenRequest(externalRequest, null))
            onExternalConsumed()
        } else if (sharedText != null) {
            if (editorViewModel.hasUnsavedChanges()) pendingAction = DocumentAction.SHARE
            else finishAction(DocumentAction.SHARE)
        }
    }
    LaunchedEffect(state.pendingDraft != null) {
        if (state.pendingDraft != null) {
            destination = AppDestination.EDITOR
            pendingAction = null
            waitingForSave = null
        }
    }

    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let {
            takePersistablePermission(context, it)
            requestOpen(PendingOpenRequest(it, null))
        }
    }
    val importDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let {
            takePersistablePermission(context, it)
            libraryViewModel.importDocument(it)
        }
    }
    val chooseWorkspace = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        uri?.let {
            takePersistablePermission(context, it)
            libraryViewModel.setWorkspace(it)
        }
    }
    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri ->
        if (uri == null) {
            waitingForSave = null
        } else {
            takePersistablePermission(context, uri)
            editorViewModel.dispatch(EditorAction.SaveAs(uri))
        }
    }

    fun saveAs() {
        val suggested = if (state.documentUri != null) state.displayName else {
            MarkdownStructure.fileName(editorViewModel.editorState.text, state.displayName)
        }
        createDocument.launch(suggested)
    }
    fun save() {
        if (state.documentUri == null) saveAs() else editorViewModel.dispatch(EditorAction.SaveDocument)
    }

    LaunchedEffect(state.saveSequence, state.busy, state.errorMessage, state.saveConflict) {
        val sequence = waitingForSave ?: return@LaunchedEffect
        val action = pendingAction ?: return@LaunchedEffect
        if (!state.busy) {
            if (state.saveSequence > sequence && !editorViewModel.hasUnsavedChanges()) {
                finishAction(action)
            } else if (state.errorMessage != null || state.saveConflict != null || state.saveSequence > sequence) {
                // A failed save or edits made during a save never authorize switching documents.
                cancelAction()
                destination = AppDestination.EDITOR
            }
        }
    }

    LaunchedEffect(libraryViewModel) {
        libraryViewModel.events.collectLatest { event ->
            when (event) {
                is LibraryEvent.OpenDocument -> {
                    requestOpen(PendingOpenRequest(event.uri, event.workspaceTreeUri))
                }
                is LibraryEvent.EntryRelocated -> editorViewModel.onFileRelocated(event)
                is LibraryEvent.EntryRemoved -> {
                    libraryViewModel.removeRecent(event.uri.toString())
                    editorViewModel.onFileRemoved(event.uri)
                }
            }
        }
    }

    if (destination == AppDestination.LIBRARY) {
        LifecycleStartEffect(libraryViewModel) {
            libraryViewModel.setVisible(true)
            onStopOrDispose { libraryViewModel.setVisible(false) }
        }
    }
    LaunchedEffect(libraryState.errorMessage) {
        libraryState.errorMessage?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            libraryViewModel.dismissError()
        }
    }
    LaunchedEffect(libraryState.statusMessage) {
        libraryState.statusMessage?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            libraryViewModel.dismissStatus()
        }
    }

    ScreenBackHandler(enabled = destination == AppDestination.LIBRARY) {
        if (!libraryViewModel.navigateUp()) destination = AppDestination.EDITOR
    }

    when (destination) {
        AppDestination.EDITOR -> EditorScreen(
            state = state,
            editorState = editorViewModel.editorState,
            dispatch = editorViewModel::dispatch,
            onOpenLibrary = {
                destination = AppDestination.LIBRARY
            },
            onNew = {
                if (editorViewModel.hasUnsavedChanges()) pendingAction = DocumentAction.NEW
                else finishAction(DocumentAction.NEW)
            },
            onOpen = { openDocument.launch(SUPPORTED_DOCUMENT_TYPES) },
            onSave = ::save,
            onSaveAs = ::saveAs,
            onOpenExternalLink = { uri ->
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                }.onFailure {
                    Toast.makeText(
                        context,
                        noLinkHandlerMessage,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
            defaultProjectLocation = libraryState.workspaceTreeUri?.let {
                Uri.decode(it.lastPathSegment ?: it.toString())
            },
            onChooseProjectLocation = { chooseWorkspace.launch(libraryState.workspaceTreeUri) },
            onExit = { pendingAction = DocumentAction.EXIT },
        )

        AppDestination.LIBRARY -> LibraryScreen(
            state = libraryState,
            onBackToEditor = { destination = AppDestination.EDITOR },
            onChooseWorkspace = { chooseWorkspace.launch(null) },
            onChangeWorkspace = { chooseWorkspace.launch(null) },
            onSectionSelected = libraryViewModel::selectSection,
            onNavigateToPath = libraryViewModel::navigateToPath,
            onOpenEntry = { entry ->
                if (entry.isDirectory) {
                    libraryViewModel.openFolder(entry)
                } else {
                    libraryState.workspaceTreeUri?.let { treeUri ->
                        requestOpen(PendingOpenRequest(entry.uri, treeUri))
                    }
                }
            },
            onOpenRecent = { recent ->
                requestOpen(
                    PendingOpenRequest(
                        uri = recent.uri.toUri(),
                        workspaceTreeUri = recent.workspaceTreeUri?.toUri(),
                    ),
                )
            },
            onCreateMarkdown = libraryViewModel::createDocument,
            onCreateFolder = libraryViewModel::createDirectory,
            onCreateProject = libraryViewModel::createProject,
            onImportDocument = { importDocument.launch(SUPPORTED_DOCUMENT_TYPES) },
            onOpenFromDevice = { openDocument.launch(SUPPORTED_DOCUMENT_TYPES) },
            onRenameEntry = { entry, name ->
                if (state.documentUri.sameDocumentAs(entry.uri) && editorViewModel.hasUnsavedChanges()) {
                    Toast.makeText(context, saveBeforeOperationMessage, Toast.LENGTH_LONG).show()
                } else {
                    libraryViewModel.rename(entry, name)
                }
            },
            onMoveEntry = { entry ->
                if (state.documentUri.sameDocumentAs(entry.uri) && editorViewModel.hasUnsavedChanges()) {
                    Toast.makeText(context, saveBeforeOperationMessage, Toast.LENGTH_LONG).show()
                } else {
                    moveCandidate = entry
                }
            },
            onMoveToTrash = { entry ->
                if (state.documentUri.sameDocumentAs(entry.uri) && editorViewModel.hasUnsavedChanges()) {
                    Toast.makeText(context, saveBeforeOperationMessage, Toast.LENGTH_LONG).show()
                } else {
                    libraryViewModel.moveToTrash(entry)
                }
            },
            onDeletePermanently = { entry ->
                if (state.documentUri.sameDocumentAs(entry.uri) && editorViewModel.hasUnsavedChanges()) {
                    Toast.makeText(context, saveBeforeOperationMessage, Toast.LENGTH_LONG).show()
                } else {
                    libraryViewModel.deletePermanently(entry)
                }
            },
            onRemoveRecent = { libraryViewModel.removeRecent(it.uri) },
            onRestoreTrashEntry = libraryViewModel::restoreFromTrash,
            onDeleteTrashEntryPermanently = libraryViewModel::deleteFromTrashPermanently,
            onEmptyTrash = libraryViewModel::emptyTrash,
        )
    }

    moveCandidate?.let { entry ->
        libraryState.path.firstOrNull()?.let { root ->
            FolderPickerDialog(
                root = root,
                entry = entry,
                loadFolders = libraryViewModel::loadFolders,
                onMove = { target ->
                    moveCandidate = null
                    libraryViewModel.move(entry, target)
                },
                onDismiss = { moveCandidate = null },
            )
        }
    }

    pendingAction?.takeIf { waitingForSave == null }?.let { action ->
        val exiting = action == DocumentAction.EXIT
        AlertDialog(
            onDismissRequest = ::cancelAction,
            title = { Text(stringResource(if (exiting) R.string.exit_title else R.string.unsaved_title)) },
            text = { Text(stringResource(R.string.unsaved_message, state.displayName)) },
            confirmButton = {
                Button(
                    enabled = !state.busy,
                    onClick = {
                        waitingForSave = state.saveSequence
                        save()
                    },
                ) { Text(stringResource(R.string.save_document)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = ::cancelAction) { Text(stringResource(R.string.cancel)) }
                    if (exiting) {
                        TextButton(onClick = {
                            scope.launch {
                                if (editorViewModel.persistLatestDraft()) finishAction(action)
                                else cancelAction()
                            }
                        }) { Text(stringResource(R.string.keep_draft)) }
                    } else {
                        TextButton(onClick = { finishAction(action) }) {
                            Text(stringResource(R.string.discard), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
        )
    }
}

private enum class DocumentAction { NEW, OPEN, SHARE, EXIT }

private enum class AppDestination {
    EDITOR,
    LIBRARY,
}

private data class PendingOpenRequest(
    val uri: Uri,
    val workspaceTreeUri: Uri?,
)

private val SUPPORTED_DOCUMENT_TYPES = arrayOf(
    "text/markdown",
    "text/plain",
    "application/markdown",
    "application/octet-stream",
)

private fun takePersistablePermission(
    context: android.content.Context,
    uri: Uri,
) {
    runCatching {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }.recoverCatching {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

package com.example.markdowneditor.viewmodel

import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.markdowneditor.data.SettingsRepository
import com.example.markdowneditor.data.library.RecentDocumentsRepository
import com.example.markdowneditor.data.library.TrashRepository
import com.example.markdowneditor.data.library.WorkspaceRepository
import com.example.markdowneditor.model.LibraryEntry
import com.example.markdowneditor.model.LibraryLocation
import com.example.markdowneditor.model.LibrarySection
import com.example.markdowneditor.model.RecentDocument
import com.example.markdowneditor.model.TrashEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

data class LibraryUiState(
    val section: LibrarySection = LibrarySection.FILES,
    val workspaceTreeUri: Uri? = null,
    val workspaceName: String? = null,
    val path: List<LibraryLocation> = emptyList(),
    val entries: List<LibraryEntry> = emptyList(),
    val recentDocuments: List<RecentDocument> = emptyList(),
    val trashEntries: List<TrashEntry> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
) {
    val currentDirectory: LibraryLocation?
        get() = path.lastOrNull()
}

sealed interface LibraryEvent {
    data class OpenDocument(
        val uri: Uri,
        val workspaceTreeUri: Uri,
    ) : LibraryEvent

    data class EntryRelocated(
        val oldUri: Uri,
        val newUri: Uri,
        val workspaceTreeUri: Uri,
        val displayName: String,
    ) : LibraryEvent

    data class EntryRemoved(val uri: Uri) : LibraryEvent
}

class LibraryViewModel(
    private val workspaceRepository: WorkspaceRepository,
    private val recentDocumentsRepository: RecentDocumentsRepository,
    private val trashRepository: TrashRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = mutableUiState.asStateFlow()

    private val mutableEvents = Channel<LibraryEvent>(Channel.BUFFERED)
    val events = mutableEvents.receiveAsFlow()
    private var visible = false
    private var readJob: Job? = null
    private var writing = false

    init { observeWorkspace() }

    fun setVisible(value: Boolean) {
        visible = value
        if (visible) {
            refresh()
        } else {
            cancelRead()
            if (!writing) {
                mutableUiState.update {
                    it.copy(entries = emptyList(), recentDocuments = emptyList(), trashEntries = emptyList(), isLoading = false)
                }
            }
        }
    }

    fun setWorkspace(treeUri: Uri) {
        viewModelScope.launch {
            try {
                settingsRepository.setWorkspaceTreeUri(treeUri.toString())
            } catch (error: Exception) {
                showFailure(error)
            }
        }
    }

    fun clearWorkspace() {
        viewModelScope.launch {
            settingsRepository.setWorkspaceTreeUri(null)
        }
    }

    fun selectSection(section: LibrarySection) {
        if (writing) return
        cancelRead()
        mutableUiState.update { it.copy(section = section, isLoading = false) }
        refresh()
    }

    fun openFolder(entry: LibraryEntry) {
        if (!entry.isDirectory || writing) return
        mutableUiState.update { current ->
            current.copy(path = current.path + LibraryLocation(entry.uri, entry.name), entries = emptyList())
        }
        refreshCurrentDirectory()
    }

    fun navigateToPath(index: Int) {
        if (writing) return
        mutableUiState.update { current ->
            if (index !in current.path.indices) current else {
                current.copy(path = current.path.take(index + 1), entries = emptyList())
            }
        }
        refreshCurrentDirectory()
    }

    fun navigateUp(): Boolean {
        if (writing) return true
        if (uiState.value.section != LibrarySection.FILES) return false
        val path = mutableUiState.value.path
        if (path.size <= 1) return false
        navigateToPath(path.lastIndex - 1)
        return true
    }

    fun refresh() {
        when (mutableUiState.value.section) {
            LibrarySection.FILES -> refreshCurrentDirectory()
            LibrarySection.RECENT -> refreshRecentDocuments()
            LibrarySection.TRASH -> refreshTrash()
        }
    }

    fun createProject(name: String) = runOperation {
        val state = mutableUiState.value
        val treeUri = requireNotNull(state.workspaceTreeUri) { "请先设置默认项目保存目录" }
        val root = workspaceRepository.openWorkspace(treeUri)
        val project = workspaceRepository.createDirectory(treeUri, root.uri, name)
        mutableUiState.update {
            it.copy(section = LibrarySection.FILES,
                path = listOf(root, LibraryLocation(project.uri, project.name)))
        }
        refreshEntriesInOperation(treeUri, project.uri)
    }

    fun createDirectory(name: String) = runOperation {
        val (treeUri, parentUri) = requireCurrentWorkspace()
        workspaceRepository.createDirectory(treeUri, parentUri, name)
        refreshEntriesInOperation(treeUri, parentUri)
    }

    fun createDocument(name: String) = runOperation {
        val (treeUri, parentUri) = requireCurrentWorkspace()
        val created = workspaceRepository.createFile(treeUri, parentUri, name)
        refreshEntriesInOperation(treeUri, parentUri)
        mutableEvents.send(LibraryEvent.OpenDocument(created.uri, treeUri))
    }

    fun importDocument(sourceUri: Uri) = runOperation("文件已导入文档库") {
        val (treeUri, parentUri) = requireCurrentWorkspace()
        workspaceRepository.importFile(treeUri, parentUri, sourceUri)
        refreshEntriesInOperation(treeUri, parentUri)
    }

    fun rename(entry: LibraryEntry, newName: String) = runOperation {
        val treeUri = requireNotNull(mutableUiState.value.workspaceTreeUri)
        val renamed = workspaceRepository.rename(treeUri, entry, newName)
        afterRelocation(treeUri, entry, renamed)
    }

    fun move(entry: LibraryEntry, targetParentUri: Uri) = runOperation {
        val treeUri = requireNotNull(mutableUiState.value.workspaceTreeUri)
        val moved = workspaceRepository.move(treeUri, entry, targetParentUri)
        afterRelocation(treeUri, entry, moved)
    }

    private suspend fun afterRelocation(treeUri: Uri, old: LibraryEntry, moved: LibraryEntry) {
        // The provider already committed the operation, even if refreshing the list now fails.
        if (!old.isDirectory) {
            mutableEvents.send(LibraryEvent.EntryRelocated(old.uri, moved.uri, treeUri, moved.name))
            try {
                recentDocumentsRepository.relocate(old.uri, moved.uri, treeUri, moved.name)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableUiState.update { it.copy(errorMessage = "最近记录未更新") }
            }
        }
        refreshCurrentDirectoryInOperation()
    }

    fun moveToTrash(entry: LibraryEntry) = runOperation("已移到废纸篓") {
        val treeUri = requireNotNull(mutableUiState.value.workspaceTreeUri)
        trashRepository.moveToTrash(treeUri, entry)
        mutableEvents.send(LibraryEvent.EntryRemoved(entry.uri))
        refreshCurrentDirectoryInOperation()
    }

    fun deletePermanently(entry: LibraryEntry) = runOperation {
        workspaceRepository.deletePermanently(entry)
        mutableEvents.send(LibraryEvent.EntryRemoved(entry.uri))
        refreshCurrentDirectoryInOperation()
    }

    fun restoreFromTrash(entry: TrashEntry) = runOperation("已从废纸篓恢复") {
        trashRepository.restore(entry)
        refreshTrashInOperation()
    }

    fun deleteFromTrashPermanently(entry: TrashEntry) = runOperation {
        trashRepository.deletePermanently(entry.id)
        refreshTrashInOperation()
    }

    fun emptyTrash() = runOperation {
        val failures = mutableListOf<Throwable>()
        trashRepository.list().forEach { entry ->
            try {
                trashRepository.deletePermanently(entry.id)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                failures += error
            }
        }
        refreshTrashInOperation()
        if (failures.isNotEmpty()) {
            error("有 ${failures.size} 项无法永久删除")
        }
    }

    fun removeRecent(uri: String) {
        viewModelScope.launch {
            try {
                val recent = recentDocumentsRepository.remove(uri)
                if (visible) mutableUiState.update { it.copy(recentDocuments = recent) }
            } catch (error: Exception) {
                showFailure(error)
            }
        }
    }

    fun clearRecent() = runOperation {
        recentDocumentsRepository.clear()
        mutableUiState.update { it.copy(recentDocuments = emptyList()) }
    }

    suspend fun loadFolders(parentUri: Uri): List<LibraryEntry> {
        val treeUri = requireNotNull(mutableUiState.value.workspaceTreeUri)
        return workspaceRepository.listChildren(treeUri, parentUri)
            .filter { it.isDirectory }
    }

    fun dismissError() {
        mutableUiState.update { it.copy(errorMessage = null) }
    }

    fun dismissStatus() {
        mutableUiState.update { it.copy(statusMessage = null) }
    }

    private fun observeWorkspace() {
        viewModelScope.launch {
            settingsRepository.workspaceTreeUri.distinctUntilChanged().collect { value ->
                val treeUri = value?.toUri()
                if (treeUri == uiState.value.workspaceTreeUri) return@collect
                cancelRead()
                mutableUiState.update {
                    it.copy(
                        workspaceTreeUri = treeUri, workspaceName = null,
                        path = emptyList(), entries = emptyList(), isLoading = false,
                    )
                }
                if (visible) refresh()
            }
        }
    }

    private fun cancelRead() {
        readJob?.cancel()
        readJob = null
    }

    private fun readSection(read: suspend () -> Unit) {
        if (writing) return
        cancelRead()
        mutableUiState.update { it.copy(isLoading = true, errorMessage = null) }
        readJob = viewModelScope.launch {
            try {
                read()
                mutableUiState.update { it.copy(isLoading = false) }
            } catch (error: Exception) {
                showFailure(error)
            }
        }
    }

    private fun refreshRecentDocuments() = readSection {
        val legacy = settingsRepository.preferences.first().recentDocumentUri
        val recent = recentDocumentsRepository.migrateLegacyUriOnce(legacy)
        currentCoroutineContext().ensureActive()
        mutableUiState.update { it.copy(recentDocuments = recent) }
    }

    private fun refreshTrash() = readSection {
        val trash = trashRepository.list()
        currentCoroutineContext().ensureActive()
        mutableUiState.update { it.copy(trashEntries = trash) }
    }

    private fun refreshCurrentDirectory() {
        val current = uiState.value
        val treeUri = current.workspaceTreeUri ?: return
        readSection {
            val path = current.path.ifEmpty { listOf(workspaceRepository.openWorkspace(treeUri)) }
            val entries = workspaceRepository.listChildren(treeUri, path.last().uri)
            currentCoroutineContext().ensureActive()
            mutableUiState.update {
                it.copy(workspaceName = path.first().name, path = path, entries = entries)
            }
        }
    }

    private fun runOperation(
        successMessage: String? = null,
        operation: suspend () -> Unit,
    ) {
        if (writing) return
        cancelRead()
        writing = true
        viewModelScope.launch {
            mutableUiState.update {
                it.copy(isLoading = true, errorMessage = null, statusMessage = null)
            }
            try {
                operation()
                mutableUiState.update {
                    it.copy(isLoading = false, statusMessage = successMessage)
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                showFailure(error)
            } finally {
                writing = false
                if (!visible) setVisible(false)
            }
        }
    }

    private fun requireCurrentWorkspace(): Pair<Uri, Uri> {
        val state = mutableUiState.value
        val treeUri = requireNotNull(state.workspaceTreeUri) { "请先选择文档库位置" }
        val parentUri = requireNotNull(state.currentDirectory?.uri) { "文档库目录不可用" }
        return treeUri to parentUri
    }

    private suspend fun refreshEntriesInOperation(treeUri: Uri, parentUri: Uri) {
        val entries = workspaceRepository.listChildren(treeUri, parentUri)
        mutableUiState.update { it.copy(entries = entries) }
    }

    private suspend fun refreshCurrentDirectoryInOperation() {
        val state = mutableUiState.value
        val treeUri = requireNotNull(state.workspaceTreeUri)
        val parentUri = requireNotNull(state.currentDirectory?.uri)
        refreshEntriesInOperation(treeUri, parentUri)
    }

    private suspend fun refreshTrashInOperation() {
        val trash = trashRepository.list()
        mutableUiState.update { it.copy(trashEntries = trash) }
    }

    private fun showFailure(error: Throwable) {
        if (error is CancellationException) throw error
        mutableUiState.update {
            it.copy(
                isLoading = false,
                errorMessage = error.message ?: "文档库操作失败",
            )
        }
    }
}

class LibraryViewModelFactory(
    private val workspaceRepository: WorkspaceRepository,
    private val recentDocumentsRepository: RecentDocumentsRepository,
    private val trashRepository: TrashRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(LibraryViewModel::class.java))
        return LibraryViewModel(
            workspaceRepository = workspaceRepository,
            recentDocumentsRepository = recentDocumentsRepository,
            trashRepository = trashRepository,
            settingsRepository = settingsRepository,
        ) as T
    }
}

private inline fun <T> MutableStateFlow<T>.update(transform: (T) -> T) {
    value = transform(value)
}

package com.example.markdowneditor.viewmodel

import android.net.Uri
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.markdowneditor.data.DocumentRepository
import com.example.markdowneditor.data.DraftRepository
import com.example.markdowneditor.data.SettingsRepository
import com.example.markdowneditor.data.TextCodec
import com.example.markdowneditor.data.library.RecentDocumentsRepository
import com.example.markdowneditor.data.sameDocumentAs
import com.example.markdowneditor.editor.EditorHistoryController
import com.example.markdowneditor.editor.EditorValue
import com.example.markdowneditor.editor.MarkdownCommands
import com.example.markdowneditor.editor.SearchEngine
import com.example.markdowneditor.editor.TextChange
import com.example.markdowneditor.model.DraftSnapshot
import com.example.markdowneditor.model.EditorUiState
import com.example.markdowneditor.model.PreviewMode
import com.example.markdowneditor.model.RecentDocument
import com.example.markdowneditor.model.SaveConflictState
import com.example.markdowneditor.model.SaveOutcome
import com.example.markdowneditor.model.SaveRequest
import com.example.markdowneditor.model.SearchState
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class EditorViewModel(
    private val documentRepository: DocumentRepository,
    private val draftRepository: DraftRepository,
    private val settingsRepository: SettingsRepository,
    private val recentDocumentsRepository: RecentDocumentsRepository,
) : ViewModel() {
    val editorState = TextFieldState()
    // Keep a pending share across rotation without putting the document in the state Bundle.
    internal var pendingSharedText by mutableStateOf<String?>(null)
    private val history = EditorHistoryController(editorState)
    private val mutableUiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = mutableUiState.asStateFlow()

    private var baseline: String? = ""
    private var modeInitialized = false
    private var documentWorkspaceTreeUri: Uri? = null
    private val draftMutex = Mutex()
    private var storedDraft: DraftSnapshot? = null
    private var draftJob: Job? = null
    private var searchJob: Job? = null
    private var searchedText: String? = null
    private var searchTarget: String? = null
    private var selectedHit: TextRange? = null

    init {
        observePreferences()
        observeEditor()
        viewModelScope.launch {
            try {
                storedDraft = draftRepository.load()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableUiState.update { it.copy(errorMessage = "无法读取草稿") }
            }
            mutableUiState.update { it.copy(initialized = true, pendingDraft = storedDraft) }
        }
    }

    fun dispatch(action: EditorAction) {
        val current = uiState.value
        if (current.pendingDraft != null && action !is EditorAction.RestoreDraft &&
            action !is EditorAction.DiscardDraft && action !is EditorAction.DismissError
        ) return
        when (action) {
            EditorAction.NewDocument -> if (!current.busy) newDocument()
            is EditorAction.ImportSharedText -> if (!current.busy && action.text.isNotEmpty()) {
                newDocument(TextCodec.normalizeLineEndings(action.text))
            }
            is EditorAction.OpenDocument -> if (!current.busy) {
                openDocument(action.uri, action.workspaceTreeUri)
            }
            EditorAction.SaveDocument -> saveCurrent(force = false)
            is EditorAction.SaveAs -> saveToUri(action.uri, force = true, updateIdentity = true)
            EditorAction.ForceSaveAfterConflict -> saveCurrent(force = true)
            EditorAction.ReloadAfterConflict -> if (!current.busy) {
                current.documentUri?.let { openDocument(it, documentWorkspaceTreeUri) }
            }
            EditorAction.DismissSaveConflict -> mutableUiState.update { it.copy(saveConflict = null) }
            is EditorAction.SetPreviewMode -> {
                modeInitialized = true
                if (action.value == PreviewMode.PREVIEW) setSearchVisible(false)
                mutableUiState.update { it.copy(previewMode = action.value) }
            }
            is EditorAction.ApplyMarkdown -> if (!current.isOpening) {
                applyEditorValue(MarkdownCommands.apply(action.command, currentEditorValue()))
            }
            EditorAction.Undo -> if (!current.isOpening) history.undo()
            EditorAction.Redo -> if (!current.isOpening) history.redo()
            is EditorAction.SetSearchVisible -> setSearchVisible(action.visible)
            is EditorAction.SetSearchQuery -> updateSearch(current.search.copy(query = action.value))
            is EditorAction.SetReplacement -> mutableUiState.update {
                it.copy(search = it.search.copy(replacement = action.value))
            }
            is EditorAction.SetMatchCase -> updateSearch(current.search.copy(matchCase = action.value))
            EditorAction.FindNext -> moveToMatch(1)
            EditorAction.FindPrevious -> moveToMatch(-1)
            EditorAction.ReplaceCurrent -> replaceCurrent()
            EditorAction.ReplaceAll -> replaceAll()
            EditorAction.RestoreDraft -> if (!current.busy) restoreDraft()
            EditorAction.DiscardDraft -> if (!current.busy) discardDraft()
            EditorAction.DismissError -> mutableUiState.update { it.copy(errorMessage = null) }
            EditorAction.DismissStatus -> mutableUiState.update { it.copy(statusMessage = null) }
            is EditorAction.SetThemeMode -> saveSetting { setThemeMode(action.value) }
            is EditorAction.SetFontSize -> saveSetting { setFontSize(action.value) }
            is EditorAction.SetWordWrap -> saveSetting { setWordWrap(action.value) }
            is EditorAction.SetDefaultPreviewMode -> saveSetting { setDefaultPreviewMode(action.value) }
        }
    }

    private fun saveSetting(change: suspend SettingsRepository.() -> Unit) {
        viewModelScope.launch {
            try {
                settingsRepository.change()
            } catch (error: IOException) {
                mutableUiState.update { it.copy(errorMessage = "设置未保存") }
            }
        }
    }

    private fun observePreferences() {
        viewModelScope.launch {
            settingsRepository.preferences.collect { preferences ->
                mutableUiState.update { current ->
                    current.copy(
                        preferences = preferences,
                        previewMode = if (modeInitialized) current.previewMode
                            else preferences.defaultPreviewMode,
                    )
                }
                modeInitialized = true
            }
        }
    }

    fun hasUnsavedChanges(): Boolean = editorState.text.toString() != baseline

    private fun observeEditor() {
        viewModelScope.launch {
            // Selection-only changes must not rescan the document or touch disk.
            snapshotFlow { editorState.text.toString() }.collect { text ->
                val modified = text != baseline
                if (modified != uiState.value.isModified) {
                    mutableUiState.update { it.copy(isModified = modified) }
                }
                val search = uiState.value.search
                if (search.visible && search.query.isNotEmpty() && text != searchTarget) {
                    updateSearch(search, select = false)
                }
                draftJob?.cancel()
                if (!uiState.value.initialized || uiState.value.pendingDraft != null) return@collect
                if (modified || storedDraft != null || draftMutex.isLocked) {
                    draftJob = viewModelScope.launch {
                        delay(500)
                        persistLatestDraft()
                    }
                }
            }
        }
        viewModelScope.launch {
            snapshotFlow { editorState.selection }.collect { selection ->
                val search = uiState.value.search
                if (selection.collapsed || !search.visible || search.matches.isEmpty()) return@collect
                val index = search.matches.binarySearchBy(selection.min) { it.start }
                if (index >= 0 && search.matches[index].end == selection.max && index != search.currentIndex) {
                    mutableUiState.update { it.copy(search = search.copy(currentIndex = index)) }
                }
            }
        }
    }

    private fun resetDocument(text: String, selection: TextRange = TextRange.Zero) {
        draftJob?.cancel()
        searchJob?.cancel()
        searchedText = null
        searchTarget = null
        selectedHit = null
        editorState.edit {
            replace(0, length, text)
            this.selection = TextRange(
                selection.start.coerceIn(0, length),
                selection.end.coerceIn(0, length),
            )
        }
        history.clear()
    }

    private fun newDocument(body: String = "") {
        documentWorkspaceTreeUri = null
        baseline = ""
        resetDocument(body)
        mutableUiState.update {
            EditorUiState(
                initialized = true,
                isModified = body.isNotEmpty(),
                preferences = it.preferences,
                previewMode = PreviewMode.EDITOR,
                documentKey = it.documentKey + 1,
                saveSequence = it.saveSequence,
            )
        }
        flushDraft()
    }

    internal fun onFileRelocated(event: LibraryEvent.EntryRelocated) {
        val current = uiState.value
        if (!current.documentUri.sameDocumentAs(event.oldUri)) return
        documentWorkspaceTreeUri = event.workspaceTreeUri
        // A move changes identity only. Keep the baseline hash for the next conflict check.
        mutableUiState.update {
            it.copy(documentUri = event.newUri, displayName = event.displayName)
        }
        flushDraft()
    }

    internal fun onFileRemoved(uri: Uri) {
        if (!uiState.value.documentUri.sameDocumentAs(uri)) return
        if (!hasUnsavedChanges()) {
            newDocument()
            return
        }
        // Input can resume while an asynchronous provider operation finishes.
        documentWorkspaceTreeUri = null
        baseline = null
        mutableUiState.update {
            it.copy(
                documentUri = null, lastModified = null, savedContentHash = "",
                isModified = true, statusMessage = "原文件已删除，请另存为",
            )
        }
        flushDraft()
    }

    private fun openDocument(uri: Uri, workspaceTreeUri: Uri?) {
        val previousText = editorState.text.toString()
        mutableUiState.update { it.copy(isOpening = true, errorMessage = null, saveConflict = null) }
        viewModelScope.launch {
            try {
                val snapshot = documentRepository.open(uri)
                if (editorState.text.toString() != previousText) {
                    mutableUiState.update { it.copy(isOpening = false, errorMessage = "文档已修改，未切换文件") }
                    return@launch
                }
                documentWorkspaceTreeUri = workspaceTreeUri
                baseline = snapshot.text
                resetDocument(snapshot.text)
                mutableUiState.update {
                    it.copy(
                        displayName = snapshot.displayName,
                        documentUri = snapshot.uri,
                        lineEnding = snapshot.lineEnding,
                        lastModified = snapshot.lastModified,
                        savedContentHash = snapshot.contentHash,
                        isModified = false,
                        isOpening = false,
                        search = SearchState(),
                        documentKey = it.documentKey + 1,
                        previewMode = it.preferences.defaultPreviewMode,
                        statusMessage = null,
                    )
                }
                recordRecent(snapshot.uri, snapshot.displayName, workspaceTreeUri)
                persistLatestDraft()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableUiState.update {
                    it.copy(isOpening = false, errorMessage = error.message ?: "打开失败")
                }
            }
        }
    }

    private fun recordRecent(uri: Uri, name: String, workspace: Uri?) {
        viewModelScope.launch {
            try {
                recentDocumentsRepository.record(
                    RecentDocument(uri.toString(), name, System.currentTimeMillis(), workspace?.toString()),
                )
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                // A metadata write must not invalidate a successful open or save.
                mutableUiState.update { it.copy(errorMessage = "最近记录未更新") }
            }
        }
    }

    private fun saveCurrent(force: Boolean) {
        val uri = uiState.value.documentUri ?: return
        saveToUri(uri, force, updateIdentity = false)
    }

    private fun saveToUri(uri: Uri, force: Boolean, updateIdentity: Boolean) {
        val before = uiState.value
        if (before.busy) return
        val text = editorState.text.toString()
        mutableUiState.update { it.copy(isSaving = true, errorMessage = null, saveConflict = null) }
        viewModelScope.launch {
            try {
                // Never cancel a provider halfway through a truncating write.
                if (!persistLatestDraft(requiredText = text)) return@launch
                val request = SaveRequest(
                    text = text,
                    lineEnding = before.lineEnding,
                    expectedLastModified = before.lastModified.takeUnless { updateIdentity },
                    expectedContentHash = before.savedContentHash.takeUnless { updateIdentity },
                    force = force,
                )
                when (val outcome = documentRepository.save(uri, request)) {
                    is SaveOutcome.Success -> {
                        baseline = text
                        if (updateIdentity) documentWorkspaceTreeUri = null
                        val name = outcome.displayName ?: before.displayName
                        mutableUiState.update {
                            it.copy(
                                displayName = name,
                                documentUri = uri,
                                lastModified = outcome.lastModified,
                                savedContentHash = outcome.contentHash,
                                isModified = hasUnsavedChanges(),
                            )
                        }
                        // Edits made during I/O belong to the new identity and remain dirty.
                        persistLatestDraft()
                        recordRecent(uri, name, documentWorkspaceTreeUri)
                        mutableUiState.update {
                            it.copy(
                                isModified = hasUnsavedChanges(),
                                saveSequence = it.saveSequence + 1,
                            )
                        }
                    }
                    is SaveOutcome.Conflict -> mutableUiState.update {
                        it.copy(saveConflict = SaveConflictState(outcome.actualLastModified))
                    }
                    is SaveOutcome.Failure -> mutableUiState.update {
                        it.copy(errorMessage = outcome.message)
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableUiState.update { it.copy(errorMessage = error.message ?: "保存失败") }
            } finally {
                mutableUiState.update { it.copy(isSaving = false) }
            }
        }
    }

    private fun setSearchVisible(visible: Boolean) {
        val current = uiState.value.search
        if (visible) {
            if (uiState.value.previewMode == PreviewMode.PREVIEW) {
                mutableUiState.update { it.copy(previewMode = PreviewMode.EDITOR) }
            }
            val selection = editorState.selection
            val selected = if (selection.length in 1..128) {
                editorState.text.subSequence(selection.min, selection.max).toString()
                    .takeUnless { '\n' in it }
            } else null
            updateSearch(current.copy(visible = true, query = selected ?: current.query))
        } else {
            searchJob?.cancel()
            searchedText = null
            searchTarget = null
            selectedHit = null
            mutableUiState.update {
                it.copy(search = current.copy(
                    visible = false, matches = emptyList(), currentIndex = -1, searching = false,
                ))
            }
        }
    }

    private fun updateSearch(search: SearchState, select: Boolean = true) {
        searchJob?.cancel()
        searchedText = null
        searchTarget = null
        val active = search.visible && search.query.isNotEmpty()
        mutableUiState.update {
            it.copy(search = search.copy(
                matches = emptyList(), currentIndex = -1, searching = active,
            ))
        }
        if (!active) {
            clearSelectedHit()
            return
        }
        val text = editorState.text.toString()
        // Text observation must not restart a search requested by ReplaceCurrent.
        searchTarget = text
        searchJob = viewModelScope.launch {
            if (text.length > 32_768) delay(100)
            val matches = withContext(Dispatchers.Default) {
                SearchEngine.findAll(text, search.query, search.matchCase) { ensureActive() }
            }
            if (text != editorState.text.toString()) return@launch
            searchedText = text
            val offset = editorState.selection.min
            val location = matches.binarySearchBy(offset) { it.start }
            val index = when {
                matches.isEmpty() -> -1
                location >= 0 -> location
                else -> (-location - 1) % matches.size
            }
            mutableUiState.update {
                it.copy(search = it.search.copy(
                    matches = matches, currentIndex = index, searching = false,
                ))
            }
            if (select && index >= 0) selectHit(matches[index])
            else if (index < 0) clearSelectedHit()
        }
    }

    private fun selectHit(range: TextRange) {
        selectedHit = range
        editorState.edit { selection = range }
    }

    private fun clearSelectedHit() {
        val previous = selectedHit ?: return
        selectedHit = null
        if (editorState.selection == previous) editorState.edit { selection = TextRange(previous.min) }
    }

    private fun moveToMatch(delta: Int) {
        val search = uiState.value.search
        if (search.matches.isEmpty() || searchedText != editorState.text.toString()) return
        val index = (search.currentIndex + delta).floorMod(search.matches.size)
        mutableUiState.update { it.copy(search = search.copy(currentIndex = index)) }
        selectHit(search.matches[index])
    }

    private fun replaceCurrent() {
        val search = uiState.value.search
        val match = search.matches.getOrNull(search.currentIndex) ?: return
        if (uiState.value.isOpening || searchedText != editorState.text.toString()) return
        if (search.replacement == editorState.text.subSequence(match.start, match.end).toString()) {
            moveToMatch(1)
            return
        }
        editorState.edit {
            replace(match.start, match.end, search.replacement)
            selection = TextRange(match.start + search.replacement.length)
        }
        updateSearch(search)
    }

    private fun replaceAll() {
        val search = uiState.value.search
        val text = searchedText ?: return
        if (uiState.value.isOpening || search.matches.isEmpty() || text != editorState.text.toString()) return
        val count = search.matches.size
        val size = text.length + count.toLong() * (search.replacement.length - search.query.length)
        if (size > maxOf(text.length.toLong(), MAX_REPLACEMENT_LENGTH)) {
            mutableUiState.update { it.copy(errorMessage = "替换结果过大，请分次替换") }
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            mutableUiState.update { it.copy(search = it.search.copy(searching = true)) }
            val result = withContext(Dispatchers.Default) {
                SearchEngine.replaceAll(text, search.matches, search.replacement)
            }
            if (text != editorState.text.toString()) return@launch
            if (uiState.value.search.replacement != search.replacement) {
                mutableUiState.update { it.copy(search = it.search.copy(searching = false)) }
                return@launch
            }
            applyEditorValue(result)
            mutableUiState.update {
                it.copy(search = it.search.copy(searching = false), statusMessage = "已替换 $count 处")
            }
        }
    }

    private fun restoreDraft() {
        val draft = uiState.value.pendingDraft ?: return
        mutableUiState.update { it.copy(isOpening = true) }
        viewModelScope.launch {
            val source = draft.documentUri?.let {
                try {
                    documentRepository.open(it.toUri())
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    null
                }
            }
            documentWorkspaceTreeUri = null
            baseline = source?.text ?: if (draft.documentUri == null) "" else null
            resetDocument(draft.text, TextRange(draft.selectionStart, draft.selectionEnd))
            modeInitialized = true
            mutableUiState.update {
                it.copy(
                    documentKey = it.documentKey + 1,
                    documentUri = source?.uri,
                    displayName = source?.displayName ?: draft.displayName,
                    lineEnding = draft.lineEnding,
                    lastModified = source?.lastModified,
                    // Keep the pre-edit hash. A later external edit must still raise a conflict.
                    savedContentHash = if (draft.text == source?.text) source.contentHash
                        else draft.savedContentHash,
                    previewMode = draft.previewMode,
                    pendingDraft = null,
                    isOpening = false,
                    isModified = hasUnsavedChanges(),
                    statusMessage = if (source == null && draft.documentUri != null) {
                        "原文件不可用，请另存为"
                    } else null,
                )
            }
            if (!hasUnsavedChanges()) persistLatestDraft()
        }
    }

    private fun discardDraft() {
        mutableUiState.update { it.copy(pendingDraft = null) }
        flushDraft()
    }

    fun flushDraft() {
        if (!uiState.value.initialized || uiState.value.pendingDraft != null) return
        draftJob?.cancel()
        viewModelScope.launch { persistLatestDraft() }
    }

    suspend fun persistLatestDraft(requiredText: String? = null): Boolean =
        withContext(NonCancellable) {
            draftMutex.withLock {
                val state = uiState.value
                if (!state.initialized || state.pendingDraft != null) return@withLock false
                val text = requiredText ?: editorState.text.toString()
                try {
                    if (requiredText == null && text == baseline) {
                        if (storedDraft != null) {
                            draftRepository.discard()
                            storedDraft = null
                        }
                    } else {
                        val selection = editorState.selection
                        val snapshot = DraftSnapshot(
                            text = text,
                            documentUri = state.documentUri?.toString(),
                            displayName = state.displayName,
                            lineEnding = state.lineEnding,
                            savedContentHash = state.savedContentHash,
                            updatedAt = storedDraft?.updatedAt ?: 0,
                            selectionStart = selection.start,
                            selectionEnd = selection.end,
                            previewMode = state.previewMode,
                        )
                        if (snapshot != storedDraft) {
                            val updated = snapshot.copy(updatedAt = System.currentTimeMillis())
                            draftRepository.save(updated)
                            storedDraft = updated
                        }
                    }
                    true
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    mutableUiState.update { it.copy(errorMessage = "草稿保存失败，请另存为") }
                    false
                }
            }
        }

    private fun applyEditorValue(value: EditorValue) {
        val old = editorState.text.toString()
        if (old == value.text) {
            editorState.edit {
                selection = TextRange(value.selectionStart, value.selectionEnd)
            }
            return
        }

        val change = TextChange.between(old, value.text)
        editorState.edit {
            replace(change.start, change.oldEnd, value.text.substring(change.start, change.newEnd))
            selection = TextRange(
                value.selectionStart.coerceIn(0, length),
                value.selectionEnd.coerceIn(0, length),
            )
        }
    }

    private fun currentEditorValue(): EditorValue {
        val selection = editorState.selection
        return EditorValue(
            text = editorState.text.toString(),
            selectionStart = selection.start,
            selectionEnd = selection.end,
        )
    }

    companion object {
        private const val MAX_REPLACEMENT_LENGTH = 4L * 1024 * 1024
    }
}

class EditorViewModelFactory(
    private val documentRepository: DocumentRepository,
    private val draftRepository: DraftRepository,
    private val settingsRepository: SettingsRepository,
    private val recentDocumentsRepository: RecentDocumentsRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(EditorViewModel::class.java))
        return EditorViewModel(
            documentRepository,
            draftRepository,
            settingsRepository,
            recentDocumentsRepository,
        ) as T
    }
}

private inline fun <T> MutableStateFlow<T>.update(transform: (T) -> T) {
    value = transform(value)
}

private fun Int.floorMod(divisor: Int): Int = ((this % divisor) + divisor) % divisor

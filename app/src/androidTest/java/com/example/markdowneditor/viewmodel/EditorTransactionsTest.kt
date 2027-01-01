package com.example.markdowneditor.viewmodel

import android.net.Uri
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.markdowneditor.data.DocumentRepository
import com.example.markdowneditor.data.DraftRepository
import com.example.markdowneditor.data.SettingsRepository
import com.example.markdowneditor.data.TextCodec
import com.example.markdowneditor.data.library.RecentDocumentsRepository
import com.example.markdowneditor.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditorTransactionsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val store = ViewModelStore()
    private val uri = Uri.parse("content://test/notes.md")
    private val drafts = MemoryDrafts()
    private val files = ControlledFiles()
    private lateinit var vm: EditorViewModel

    private suspend fun initialize() {
        withContext(Dispatchers.Main) {
            vm = ViewModelProvider(
                store, EditorViewModelFactory(
                    files, drafts, SettingsRepository(instrumentation.targetContext), NoRecent(),
                ),
            )[EditorViewModel::class.java]
        }
        awaitState { it.initialized }
    }

    @After
    fun clear() {
        files.allowWrite.complete(Unit)
        instrumentation.runOnMainSync { store.clear() }
    }

    private suspend fun awaitState(predicate: (EditorUiState) -> Boolean) = withTimeout(5000) {
        vm.uiState.first(predicate)
    }

    private suspend fun input(value: String) = withContext(Dispatchers.Main) {
        vm.editorState.edit {
            replace(0, length, value)
            selection = TextRange(length)
        }
        // These tests have no Compose host to dispatch snapshot changes between input events.
        Snapshot.sendApplyNotifications()
    }

    private suspend fun action(action: EditorAction) = withContext(Dispatchers.Main) {
        vm.dispatch(action)
        Snapshot.sendApplyNotifications()
    }

    private fun draft() = DraftSnapshot(
        "本地草稿", uri.toString(), "notes.md", LineEnding.CRLF, TextCodec.sha256("初始内容"),
        1234L, 2, 3, PreviewMode.EDITOR,
    )

    @Test
    fun startupAndBackgroundDoNotDiscardAnUnresolvedDraft() = runBlocking {
        drafts.value = draft()
        initialize()
        delay(750)
        withContext(Dispatchers.Main) { vm.flushDraft() }
        action(EditorAction.OpenDocument(uri))
        delay(120)
        assertEquals(draft(), vm.uiState.value.pendingDraft)
        assertEquals(draft(), drafts.value)
        assertEquals(0, drafts.deletes)
        assertEquals(0, files.opens)
        action(EditorAction.DiscardDraft)
        assertNull(drafts.value)
    }

    @Test
    fun restoredDraftProtectsExternalEditsMadeSinceItsCreation() = runBlocking {
        drafts.value = draft()
        files.original = "external change"
        files.allowWrite.complete(Unit)
        initialize()
        action(EditorAction.RestoreDraft)
        awaitState { it.pendingDraft == null && it.isModified }
        assertEquals(TextRange(2, 3), vm.editorState.selection)
        action(EditorAction.SaveDocument)
        awaitState { it.saveConflict != null && !it.isSaving }
        assertEquals("external change", files.original)
        assertEquals(TextCodec.sha256("初始内容"), files.request?.expectedContentHash)
        assertEquals("本地草稿", drafts.value?.text)
        action(EditorAction.ForceSaveAfterConflict)
        awaitState { it.saveSequence == 1L && !it.isSaving }
        assertEquals("本地草稿", files.original)
        assertNull(drafts.value)
    }

    @Test
    fun saveAsKeepsConcurrentTypingAndChangesDraftIdentityWithoutRereading() = runBlocking {
        initialize()
        input("first")
        action(EditorAction.SaveAs(uri))
        withTimeout(3000) { files.entered.await() }
        assertEquals("first", drafts.value?.text)
        input("first + second")
        action(EditorAction.NewDocument)
        action(EditorAction.SaveAs(uri))
        files.allowWrite.complete(Unit)
        awaitState { !it.isSaving && it.saveSequence == 1L }
        assertTrue(vm.uiState.value.isModified)
        assertEquals("first", files.original)
        assertEquals("notes.md", vm.uiState.value.displayName)
        assertEquals("first + second", drafts.value?.text)
        assertEquals(uri.toString(), drafts.value?.documentUri)
        assertEquals(TextCodec.sha256("first"), drafts.value?.savedContentHash)
        assertEquals(1, files.saves)
        assertEquals(0, files.opens)
        action(EditorAction.SaveDocument)
        awaitState { it.saveSequence == 2L }
        assertNull(drafts.value)
        assertFalse(vm.uiState.value.isModified)
    }

    @Test
    fun draftFailureStopsExternalWriteAndLeavesEditorDirty() = runBlocking {
        initialize()
        input("must survive")
        drafts.failSave = true
        action(EditorAction.SaveAs(uri))
        val state = awaitState { it.errorMessage != null && !it.isSaving && it.isModified }
        assertTrue(state.errorMessage!!.contains("草稿"))
        assertEquals(0, files.saves)
        assertEquals("must survive", vm.editorState.text.toString())
    }

    @Test
    fun noRedundantWritesWhileIdleAndNoDeletionOnOpenFailure() = runBlocking {
        initialize()
        input("new draft")
        awaitState { it.isModified }
        delay(700)
        assertEquals("new draft", drafts.value?.text)
        withContext(Dispatchers.Main) { repeat(3) { vm.flushDraft() } }
        assertEquals(1, drafts.saves)
        files.failRead = true
        action(EditorAction.OpenDocument(uri))
        awaitState { it.errorMessage != null && !it.isOpening }
        assertEquals("new draft", vm.editorState.text.toString())
        assertEquals("new draft", drafts.value?.text)
        action(EditorAction.NewDocument)
        delay(600)
        assertNull(drafts.value)
        assertEquals(1, drafts.deletes)
    }

    @Test
    fun closingSearchReleasesMatchesAndPreventsStaleReplacement() = runBlocking {
        initialize()
        input("aaaa")
        action(EditorAction.SetSearchVisible(true))
        action(EditorAction.SetSearchQuery("a"))
        awaitState { it.search.matches.size == 4 }
        action(EditorAction.SetSearchVisible(false))
        assertTrue(vm.uiState.value.search.matches.isEmpty())
        input("xyz")
        action(EditorAction.SetSearchVisible(true))
        action(EditorAction.SetReplacement("B"))
        action(EditorAction.ReplaceAll)
        awaitState { !it.search.searching }
        assertEquals("xyz", vm.editorState.text.toString())
    }

    @Test
    fun replaceCurrentSelectsTheNextHitAndWraps() = runBlocking {
        initialize()
        input("end and end and end")
        action(EditorAction.SetSearchVisible(true))
        action(EditorAction.SetSearchQuery("end"))
        awaitState { it.search.matches.size == 3 }
        action(EditorAction.SetReplacement("begin"))
        action(EditorAction.ReplaceCurrent)
        awaitState { it.search.matches.size == 2 }
        withContext(Dispatchers.Main) {
            assertEquals("begin and end and end", vm.editorState.text.toString())
            assertEquals(TextRange(10, 13), vm.editorState.selection)
        }
        action(EditorAction.FindPrevious)
        assertEquals(TextRange(18, 21), vm.editorState.selection)
        action(EditorAction.ReplaceCurrent)
        awaitState { it.search.matches.size == 1 }
        withContext(Dispatchers.Main) {
            assertEquals(TextRange(10, 13), vm.editorState.selection)
        }
    }

    @Test
    fun noMatchClearsOnlyTheSelectionMadeBySearch() = runBlocking {
        initialize()
        input("alpha beta")
        action(EditorAction.SetSearchVisible(true))
        action(EditorAction.SetSearchQuery("alpha"))
        awaitState { it.search.matches.size == 1 }
        withContext(Dispatchers.Main) { assertEquals(TextRange(0, 5), vm.editorState.selection) }
        action(EditorAction.SetSearchQuery("alphabet"))
        awaitState { !it.search.searching }
        withContext(Dispatchers.Main) {
            assertTrue(vm.editorState.selection.collapsed)
            vm.editorState.edit { selection = TextRange(6, 10) }
        }
        action(EditorAction.SetSearchQuery(""))
        assertEquals(TextRange(6, 10), vm.editorState.selection)
    }

    @Test
    fun relocationPreservesSourceSelectionUndoAndDraftAcrossDifferentUriGrants() = runBlocking {
        initialize()
        val original = Uri.parse("content://test/document/notes.md")
        val tree = Uri.parse("content://test/tree/root")
        val entry = Uri.parse("content://test/tree/root/document/notes.md")
        val renamed = Uri.parse("content://test/tree/root/document/new.md")
        action(EditorAction.OpenDocument(original))
        awaitState { it.documentUri == original }
        val baseline = vm.editorState.text.toString()
        input("未保存")
        withContext(Dispatchers.Main) {
            vm.onFileRelocated(LibraryEvent.EntryRelocated(entry, renamed, tree, "new.md"))
            vm.persistLatestDraft()
        }
        assertEquals(renamed, vm.uiState.value.documentUri)
        assertEquals("new.md", vm.uiState.value.displayName)
        assertEquals(renamed.toString(), drafts.value?.documentUri)
        assertEquals("未保存", vm.editorState.text.toString())
        assertEquals(TextRange(3), vm.editorState.selection)
        assertEquals(1, files.opens)
        action(EditorAction.Undo)
        assertEquals(baseline, vm.editorState.text.toString())
        action(EditorAction.Redo)
        withContext(Dispatchers.Main) {
            vm.onFileRemoved(renamed)
            vm.persistLatestDraft()
        }
        assertNull(vm.uiState.value.documentUri)
        assertTrue(vm.uiState.value.isModified)
        assertEquals("未保存", drafts.value?.text)
        assertNull(drafts.value?.documentUri)
    }

    private class MemoryDrafts : DraftRepository {
        @Volatile var value: DraftSnapshot? = null
        @Volatile var saves = 0
        @Volatile var deletes = 0
        var failSave = false
        override suspend fun load() = value
        override suspend fun save(snapshot: DraftSnapshot) {
            if (failSave) error("disk full")
            saves++
            value = snapshot
        }
        override suspend fun discard() { deletes++; value = null }
    }

    private class ControlledFiles : DocumentRepository {
        val entered = CompletableDeferred<Unit>()
        val allowWrite = CompletableDeferred<Unit>()
        var saves = 0
        var opens = 0
        var failRead = false
        var original = "初始内容"
        var request: SaveRequest? = null
        override suspend fun open(uri: Uri): DocumentSnapshot {
            if (failRead) error("missing")
            opens++
            return DocumentSnapshot(uri, "notes.md", original, LineEnding.CRLF, 1L, TextCodec.sha256(original))
        }
        override suspend fun save(uri: Uri, request: SaveRequest): SaveOutcome {
            saves++
            this.request = request
            entered.complete(Unit)
            allowWrite.await()
            if (!request.force && request.expectedContentHash != TextCodec.sha256(original)) {
                return SaveOutcome.Conflict(2L)
            }
            original = request.text
            return SaveOutcome.Success(3L, TextCodec.sha256(request.text), "notes.md")
        }
    }

    private class NoRecent : RecentDocumentsRepository {
        override suspend fun list() = emptyList<RecentDocument>()
        override suspend fun remove(uri: String) = list()
        override suspend fun clear() = Unit
        override suspend fun record(document: RecentDocument) = listOf(document)
        override suspend fun relocate(oldUri: Uri, newUri: Uri, treeUri: Uri, displayName: String) = Unit
        override suspend fun migrateLegacyUriOnce(uri: String?) = list()
    }
}

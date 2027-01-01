package com.example.markdowneditor.data.library

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.markdowneditor.model.RecentDocument
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidRecentDocumentsRepositoryTest {
    private lateinit var context: Context
    private lateinit var storageFile: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        storageFile = File(context.filesDir, "library/recent_documents.bin")
        storageFile.delete()
        File(storageFile.path + ".bak").delete()
    }

    @After
    fun tearDown() {
        storageFile.delete()
        File(storageFile.path + ".bak").delete()
    }

    @Test
    fun recordsPersistAcrossInstancesAndReopeningMovesItemToFront() = runBlocking {
        val firstRepository = AndroidRecentDocumentsRepository(context)
        firstRepository.record(recent("content://test/one", "one.md", 1L))
        firstRepository.record(recent("content://test/two", "two.md", 2L))
        firstRepository.record(recent("content://test/one", "one.md", 3L))

        val reloaded = AndroidRecentDocumentsRepository(context).list()

        assertEquals(listOf("one.md", "two.md"), reloaded.map { it.displayName })
        assertEquals(3L, reloaded.first().lastOpenedAt)
    }

    @Test
    fun legacyUriMigratesOnlyOnceEvenAfterRecordIsRemoved() = runBlocking {
        val repository = AndroidRecentDocumentsRepository(context)
        val migrated = repository.migrateLegacyUriOnce("content://test/legacy.md")
        repository.remove(migrated.single().uri)

        val secondAttempt = repository.migrateLegacyUriOnce("content://test/other.md")

        assertTrue(secondAttempt.isEmpty())
        assertTrue(AndroidRecentDocumentsRepository(context).list().isEmpty())
    }

    @Test
    fun aliasesKeepOneWorkingGrantAndFollowRenamesWithoutChangingRecency() = runBlocking {
        val repository = AndroidRecentDocumentsRepository(context)
        val single = "content://test/document/root%2Fone.md"
        val tree = Uri.parse("content://test/tree/root")
        val grant = "content://test/tree/root/document/root%2Fone.md"
        val other = "content://other/document/root%2Fone.md"
        val moved = Uri.parse("content://test/tree/root/document/root%2Ftwo.md")
        repository.record(recent(single, "one.md", 1L))
        repository.record(recent(grant, "one.md", 2L))
        repository.record(recent(other, "other.md", 3L))
        assertEquals(listOf(other, grant), repository.list().map { it.uri })
        repository.relocate(Uri.parse(single), moved, tree, "two.md")
        val reloaded = AndroidRecentDocumentsRepository(context)
        val updated = reloaded.list()
        assertEquals(listOf("other.md", "two.md"), updated.map { it.displayName })
        assertEquals(moved.toString(), updated[1].uri)
        assertEquals(tree.toString(), updated[1].workspaceTreeUri)
        assertEquals(2L, updated[1].lastOpenedAt)
        reloaded.relocate(moved, moved, tree, "stable-id.md")
        assertEquals("stable-id.md", reloaded.list().last().displayName)
        reloaded.remove("content://test/document/root%2Ftwo.md")
        assertEquals(other, reloaded.list().single().uri)
    }

    private fun recent(uri: String, name: String, time: Long) = RecentDocument(
        uri = uri,
        displayName = name,
        lastOpenedAt = time,
        workspaceTreeUri = null,
    )
}

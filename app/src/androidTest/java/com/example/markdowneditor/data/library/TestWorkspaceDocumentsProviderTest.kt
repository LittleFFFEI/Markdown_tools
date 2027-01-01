package com.example.markdowneditor.data.library

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileNotFoundException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TestWorkspaceDocumentsProviderTest {
    private lateinit var resolver: ContentResolver

    @Before
    fun setUp() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .adoptShellPermissionIdentity(Manifest.permission.MANAGE_DOCUMENTS)
        val context = ApplicationProvider.getApplicationContext<Context>()
        resolver = context.contentResolver
        TestWorkspaceDocuments.reset(resolver)
    }

    @After
    fun tearDown() {
        runCatching { TestWorkspaceDocuments.reset(resolver) }
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .dropShellPermissionIdentity()
    }

    @Test
    fun listsRootAndCreatesThreeDirectoryLevels() {
        val first = createDirectory(TestWorkspaceDocuments.rootUri, "Projects")
        val second = createDirectory(first, "Research")
        val third = createDirectory(second, "Notes")
        val document = createDocument(third, "sample.md")

        assertEquals(listOf("Projects"), childNames(TestWorkspaceDocuments.rootUri))
        assertEquals(listOf("Research"), childNames(first))
        assertEquals(listOf("Notes"), childNames(second))
        assertEquals(listOf("sample.md"), childNames(third))

        val thirdFlags = documentFlags(third)
        assertTrue(thirdFlags and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE != 0)
        val documentFlags = documentFlags(document)
        assertTrue(documentFlags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0)
    }

    @Test
    fun renameAndMoveKeepAStableUriAndPreserveContents() {
        val source = createDirectory(TestWorkspaceDocuments.rootUri, "Source")
        val target = createDirectory(TestWorkspaceDocuments.rootUri, "Target")
        val original = createDocument(source, "draft.md")
        resolver.openOutputStream(original, "wt")!!.use {
            it.write("persistent body".toByteArray(Charsets.UTF_8))
        }

        val renamed = requireNotNull(
            DocumentsContract.renameDocument(resolver, original, "renamed.md"),
        )
        val moved = requireNotNull(
            DocumentsContract.moveDocument(resolver, renamed, source, target),
        )

        assertEquals(original, renamed)
        assertEquals(original, moved)
        assertTrue(childNames(source).isEmpty())
        assertEquals(listOf("renamed.md"), childNames(target))
        val body = resolver.openInputStream(moved)!!.use {
            it.readBytes().toString(Charsets.UTF_8)
        }
        assertEquals("persistent body", body)
    }

    @Test
    fun injectedDeleteFailureLeavesDocumentRecoverable() {
        val folder = createDirectory(TestWorkspaceDocuments.rootUri, "Trash candidate")
        val document = createDocument(folder, "keep.md")
        TestWorkspaceDocuments.setDeleteFailure(resolver, true)

        val failure = runCatching {
            DocumentsContract.deleteDocument(resolver, document)
        }.exceptionOrNull()

        assertTrue(failure is FileNotFoundException)
        assertEquals(listOf("keep.md"), childNames(folder))
        val failedState = TestWorkspaceDocuments.state(resolver)
        assertEquals(
            1,
            failedState.getInt(TestWorkspaceDocumentsProvider.KEY_DELETE_ATTEMPTS),
        )

        TestWorkspaceDocuments.setDeleteFailure(resolver, false)
        assertTrue(DocumentsContract.deleteDocument(resolver, document))
        assertTrue(childNames(folder).isEmpty())
        val completedState = TestWorkspaceDocuments.state(resolver)
        assertEquals(
            2,
            completedState.getInt(TestWorkspaceDocumentsProvider.KEY_DELETE_ATTEMPTS),
        )
        assertFalse(
            completedState.getBoolean(
                TestWorkspaceDocumentsProvider.KEY_DELETE_FAILURE_ENABLED,
            ),
        )
    }

    private fun createDirectory(parentUri: Uri, name: String): Uri = requireNotNull(
        DocumentsContract.createDocument(
            resolver,
            parentUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            name,
        ),
    )

    private fun createDocument(parentUri: Uri, name: String): Uri = requireNotNull(
        DocumentsContract.createDocument(
            resolver,
            parentUri,
            "text/markdown",
            name,
        ),
    )

    private fun childNames(parentUri: Uri): List<String> {
        val parentId = DocumentsContract.getDocumentId(parentUri)
        return resolver.query(
            TestWorkspaceDocuments.childUri(parentId),
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null,
        )!!.use { cursor ->
            buildList {
                val nameIndex = cursor.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                )
                while (cursor.moveToNext()) add(cursor.getString(nameIndex))
            }
        }
    }

    private fun documentFlags(uri: Uri): Int = resolver.query(
        uri,
        arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
        null,
        null,
        null,
    )!!.use { cursor ->
        check(cursor.moveToFirst())
        cursor.getInt(0)
    }
}

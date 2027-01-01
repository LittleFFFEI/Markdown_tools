package com.example.markdowneditor.data.library

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidSafWorkspaceRepositoryTest {
    private lateinit var resolver: ContentResolver
    private lateinit var repository: AndroidSafWorkspaceRepository

    @Before
    fun setUp() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .adoptShellPermissionIdentity(Manifest.permission.MANAGE_DOCUMENTS)
        resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        TestWorkspaceDocuments.reset(resolver)
        repository = AndroidSafWorkspaceRepository(resolver)
    }

    @After
    fun tearDown() {
        TestWorkspaceDocuments.setDeleteFailure(resolver, false)
        TestWorkspaceDocuments.reset(resolver)
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .dropShellPermissionIdentity()
    }

    @Test
    fun createsAndBrowsesThreeDirectoryLevels() = runBlocking {
        val root = repository.openWorkspace(TestWorkspaceDocuments.treeUri)
        val projects = repository.createDirectory(
            TestWorkspaceDocuments.treeUri,
            root.uri,
            "项目",
        )
        val algorithms = repository.createDirectory(
            TestWorkspaceDocuments.treeUri,
            projects.uri,
            "数值算法",
        )
        val feast = repository.createDirectory(
            TestWorkspaceDocuments.treeUri,
            algorithms.uri,
            "FEAST",
        )
        val document = repository.createFile(
            TestWorkspaceDocuments.treeUri,
            feast.uri,
            "实验记录",
        )

        assertEquals("Test workspace", root.name)
        assertEquals(listOf("项目"), repository.listChildren(TestWorkspaceDocuments.treeUri, root.uri).map { it.name })
        assertEquals(listOf("数值算法"), repository.listChildren(TestWorkspaceDocuments.treeUri, projects.uri).map { it.name })
        assertEquals(listOf("FEAST"), repository.listChildren(TestWorkspaceDocuments.treeUri, algorithms.uri).map { it.name })
        assertEquals("实验记录.md", document.name)
    }

    @Test
    fun renameAndMovePreserveDocumentBytes() = runBlocking {
        val root = repository.openWorkspace(TestWorkspaceDocuments.treeUri)
        val source = repository.createDirectory(TestWorkspaceDocuments.treeUri, root.uri, "来源")
        val target = repository.createDirectory(TestWorkspaceDocuments.treeUri, root.uri, "归档")
        val document = repository.createFile(TestWorkspaceDocuments.treeUri, source.uri, "draft.md")
        resolver.openOutputStream(document.uri, "wt")!!.use {
            it.write("内容保持不变".toByteArray(Charsets.UTF_8))
        }

        val renamed = repository.rename(TestWorkspaceDocuments.treeUri, document, "result.md")
        val moved = repository.move(TestWorkspaceDocuments.treeUri, renamed, target.uri)

        assertTrue(repository.listChildren(TestWorkspaceDocuments.treeUri, source.uri).isEmpty())
        assertEquals(listOf("result.md"), repository.listChildren(TestWorkspaceDocuments.treeUri, target.uri).map { it.name })
        val restoredText = resolver.openInputStream(moved.uri)!!.use {
            it.readBytes().toString(Charsets.UTF_8)
        }
        assertEquals("内容保持不变", restoredText)
    }

    @Test
    fun deleteFailureLeavesSourceVisible() = runBlocking {
        val root = repository.openWorkspace(TestWorkspaceDocuments.treeUri)
        val document = repository.createFile(TestWorkspaceDocuments.treeUri, root.uri, "keep.md")
        TestWorkspaceDocuments.setDeleteFailure(resolver, true)

        val failure = runCatching { repository.deletePermanently(document) }

        assertTrue(failure.isFailure)
        assertEquals(listOf("keep.md"), repository.listChildren(TestWorkspaceDocuments.treeUri, root.uri).map { it.name })
    }
}

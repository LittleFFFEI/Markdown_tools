package com.example.markdowneditor.data.library

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidPrivateTrashRepositoryTest {
    private lateinit var context: Context
    private lateinit var resolver: ContentResolver
    private lateinit var workspace: AndroidSafWorkspaceRepository
    private lateinit var trash: AndroidPrivateTrashRepository

    @Before
    fun setUp() = runBlocking {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .adoptShellPermissionIdentity(Manifest.permission.MANAGE_DOCUMENTS)
        context = ApplicationProvider.getApplicationContext()
        resolver = context.contentResolver
        TestWorkspaceDocuments.reset(resolver)
        workspace = AndroidSafWorkspaceRepository(resolver)
        trash = AndroidPrivateTrashRepository(context, resolver, workspace)
        trash.list().forEach { trash.deletePermanently(it.id) }
    }

    @After
    fun tearDown() = runBlocking {
        TestWorkspaceDocuments.setDeleteFailure(resolver, false)
        trash.list().forEach { trash.deletePermanently(it.id) }
        TestWorkspaceDocuments.reset(resolver)
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .dropShellPermissionIdentity()
    }

    @Test
    fun archivesNestedFolderBeforeDeletionAndRestoresExactBytes() = runBlocking {
        val root = workspace.openWorkspace(TestWorkspaceDocuments.treeUri)
        val project = workspace.createDirectory(TestWorkspaceDocuments.treeUri, root.uri, "项目")
        val notes = workspace.createFile(TestWorkspaceDocuments.treeUri, project.uri, "notes.md")
        val originalBytes = "# 恢复测试\n\n公式：\$x^2\$\n".toByteArray(Charsets.UTF_8)
        resolver.openOutputStream(notes.uri, "wt")!!.use { it.write(originalBytes) }

        val trashed = trash.moveToTrash(TestWorkspaceDocuments.treeUri, project)

        assertTrue(workspace.listChildren(TestWorkspaceDocuments.treeUri, root.uri).isEmpty())
        assertEquals(listOf("项目"), trash.list().map { it.originalName })
        assertTrue(trashed.byteSize >= originalBytes.size)

        val restored = trash.restore(trashed)
        val restoredChildren = workspace.listChildren(
            TestWorkspaceDocuments.treeUri,
            restored.entry.uri,
        )
        val restoredBytes = resolver.openInputStream(restoredChildren.single().uri)!!.use {
            it.readBytes()
        }
        assertTrue(restored.restoredToOriginalParent)
        assertTrue(originalBytes.contentEquals(restoredBytes))
        assertTrue(trash.list().isEmpty())
    }

    @Test
    fun providerDeleteFailureKeepsSourceAndRemovesUncommittedArchive() = runBlocking {
        val root = workspace.openWorkspace(TestWorkspaceDocuments.treeUri)
        val document = workspace.createFile(TestWorkspaceDocuments.treeUri, root.uri, "keep.md")
        resolver.openOutputStream(document.uri, "wt")!!.use {
            it.write("必须保留".toByteArray(Charsets.UTF_8))
        }
        TestWorkspaceDocuments.setDeleteFailure(resolver, true)

        val result = runCatching {
            trash.moveToTrash(TestWorkspaceDocuments.treeUri, document)
        }

        assertTrue(result.isFailure)
        assertEquals(listOf("keep.md"), workspace.listChildren(TestWorkspaceDocuments.treeUri, root.uri).map { it.name })
        assertTrue(trash.list().isEmpty())
        val preserved = resolver.openInputStream(document.uri)!!.use {
            it.readBytes().toString(Charsets.UTF_8)
        }
        assertEquals("必须保留", preserved)
    }

    @Test
    fun failedRestoreVerificationKeepsArchiveAndRemovesPartialCopy() = runBlocking {
        val tree = TestWorkspaceDocuments.treeUri
        val root = workspace.openWorkspace(tree)
        val document = workspace.createFile(tree, root.uri, "verify.md")
        resolver.openOutputStream(document.uri, "wt")!!.use { it.write("abc".toByteArray()) }
        val entry = trash.moveToTrash(tree, document)
        val archive = File(context.filesDir, "library_trash/${entry.id}.mde-trash")
        val manifest = ZipFile(archive).use { zip ->
            zip.getInputStream(zip.getEntry("manifest.bin")).use { it.readBytes() }
        }
        // A readable zip with a valid CRC and equal length, but the wrong payload.
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("payload/0"))
            zip.write("xyz".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("manifest.bin"))
            zip.write(manifest)
            zip.closeEntry()
        }
        val result = runCatching { trash.restore(entry) }
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("不一致"))
        assertTrue(workspace.listChildren(tree, root.uri).isEmpty())
        assertEquals(listOf(entry), trash.list())
    }

    @Test
    fun permanentlyDeletingTrashEntryRemovesPrivateCopy() = runBlocking {
        val root = workspace.openWorkspace(TestWorkspaceDocuments.treeUri)
        val document = workspace.createFile(TestWorkspaceDocuments.treeUri, root.uri, "discard.md")
        val trashed = trash.moveToTrash(TestWorkspaceDocuments.treeUri, document)

        trash.deletePermanently(trashed.id)

        assertTrue(trash.list().isEmpty())
        assertTrue(workspace.listChildren(TestWorkspaceDocuments.treeUri, root.uri).isEmpty())
    }
}

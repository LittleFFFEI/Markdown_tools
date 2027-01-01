package com.example.markdowneditor.data.library

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.core.net.toUri
import com.example.markdowneditor.model.LibraryEntry
import com.example.markdowneditor.model.TrashEntry
import com.example.markdowneditor.model.TrashRestoreResult
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Recoverable trash backed by app-private archives.
 *
 * A complete archive is written and read back with SHA-256 verification before the source SAF
 * document is deleted. A failed copy or verification therefore leaves the source untouched.
 */
class AndroidPrivateTrashRepository(
    context: Context,
    private val contentResolver: ContentResolver,
    private val workspaceRepository: WorkspaceRepository,
) : TrashRepository {
    private val trashDirectory = File(context.filesDir, TRASH_DIRECTORY_NAME)
    private val mutex = Mutex()

    override suspend fun list(): List<TrashEntry> = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureTrashDirectory()
            trashDirectory.listFiles { file -> file.isFile && file.extension == ARCHIVE_EXTENSION }
                .orEmpty()
                .asSequence()
                .mapNotNull { archive -> runCatching { readManifest(archive).toEntry() }.getOrNull() }
                .sortedByDescending(TrashEntry::deletedAt)
                .toList()
        }
    }

    override suspend fun moveToTrash(
        treeUri: Uri,
        entry: LibraryEntry,
    ): TrashEntry = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureTrashDirectory()
            val id = UUID.randomUUID().toString()
            val archive = archiveFile(id)
            val manifest = try {
                writeVerifiedArchive(
                    archive = archive,
                    id = id,
                    treeUri = treeUri,
                    root = entry,
                )
            } catch (error: Throwable) {
                archive.delete()
                throw error
            }

            try {
                workspaceRepository.deletePermanently(entry)
            } catch (error: Throwable) {
                archive.delete()
                throw error
            }
            manifest.toEntry()
        }
    }

    override suspend fun restore(
        entry: TrashEntry,
        targetParentUri: Uri?,
    ): TrashRestoreResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val archive = archiveFile(requireValidId(entry.id))
            val manifest = readManifest(archive)
            val treeUri = manifest.workspaceTreeUri.toUri()
            val originalParent = manifest.originalParentUri?.toUri()
            val resolvedParent = targetParentUri
                ?: originalParent?.takeIf { parent ->
                    runCatching {
                        workspaceRepository.getEntry(treeUri, parent).isDirectory
                    }.getOrDefault(false)
                }
                ?: workspaceRepository.openWorkspace(treeUri).uri
            val restoredToOriginal = originalParent != null && resolvedParent == originalParent

            val rootNode = manifest.nodes.single { it.id == manifest.rootNodeId }
            val existingNames = workspaceRepository.listChildren(treeUri, resolvedParent)
                .map(LibraryEntry::name)
            val restoredName = LibraryNamePolicy.restoredName(rootNode.name, existingNames)
            var createdRoot: LibraryEntry? = null
            try {
                ZipFile(archive).use { zip ->
                    createdRoot = restoreNode(
                        zip = zip,
                        children = manifest.nodes.groupBy { it.parentId },
                        buffer = ByteArray(DEFAULT_BUFFER_SIZE),
                        node = rootNode,
                        treeUri = treeUri,
                        parentUri = resolvedParent,
                        overrideName = restoredName,
                        onCreated = { restored -> createdRoot = restored },
                    )
                }
            } catch (error: Throwable) {
                createdRoot?.let { partial ->
                    runCatching { workspaceRepository.deletePermanently(partial) }
                }
                throw error
            }

            check(archive.delete()) { "文件已恢复，但无法清理废纸篓副本" }
            TrashRestoreResult(
                entry = requireNotNull(createdRoot),
                restoredToOriginalParent = restoredToOriginal,
            )
        }
    }

    override suspend fun deletePermanently(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val archive = archiveFile(requireValidId(id))
            if (!archive.exists()) return@withLock
            check(archive.delete()) { "无法永久删除废纸篓项目" }
        }
    }

    private suspend fun writeVerifiedArchive(
        archive: File,
        id: String,
        treeUri: Uri,
        root: LibraryEntry,
    ): TrashManifest {
        val nodes = mutableListOf<ArchivedNode>()
        val atomicFile = AtomicFile(archive)
        var output: FileOutputStream? = null
        try {
            output = atomicFile.startWrite()
            // Finish and close the deflater before AtomicFile syncs its own file descriptor.
            val sink = object : FilterOutputStream(output) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() = flush()
            }
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            val manifest = ZipOutputStream(sink).use { zip ->
                archiveEntry(zip, treeUri, root, null, nodes, buffer)
                val metadata = TrashManifest(
                    id = id,
                    sourceUri = root.uri.toString(),
                    originalParentUri = root.parentUri?.toString(),
                    workspaceTreeUri = treeUri.toString(),
                    deletedAt = System.currentTimeMillis(),
                    rootNodeId = nodes.first().id,
                    nodes = nodes,
                )
                zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                writeManifest(metadata, zip)
                zip.closeEntry()
                metadata
            }
            atomicFile.finishWrite(output)
            output = null
            verifyArchive(archive, manifest, buffer)
            return manifest
        } catch (error: Throwable) {
            output?.let(atomicFile::failWrite)
            throw error
        }
    }

    private suspend fun archiveEntry(
        zip: ZipOutputStream,
        treeUri: Uri,
        entry: LibraryEntry,
        parentNodeId: String?,
        nodes: MutableList<ArchivedNode>,
        buffer: ByteArray,
    ) {
        check(nodes.size < MAX_ARCHIVED_NODES) { "文件夹项目过多，无法移入废纸篓" }
        val nodeId = nodes.size.toString()
        if (entry.isDirectory) {
            nodes += ArchivedNode(
                id = nodeId,
                parentId = parentNodeId,
                name = entry.name,
                mimeType = entry.mimeType,
                isDirectory = true,
                byteSize = 0L,
                sha256 = "",
            )
            workspaceRepository.listChildren(treeUri, entry.uri).forEach { child ->
                archiveEntry(zip, treeUri, child, nodeId, nodes, buffer)
            }
        } else {
            zip.putNextEntry(ZipEntry(payloadEntry(nodeId)))
            val input = contentResolver.openInputStream(entry.uri)
                ?: throw FileNotFoundException("无法读取 ${entry.name}")
            val digest = input.use { it.digestContents(buffer, zip) }
            zip.closeEntry()
            nodes += ArchivedNode(
                id = nodeId,
                parentId = parentNodeId,
                name = entry.name,
                mimeType = entry.mimeType,
                isDirectory = false,
                byteSize = digest.byteSize,
                sha256 = digest.sha256,
            )
        }
    }

    private fun verifyArchive(archive: File, manifest: TrashManifest, buffer: ByteArray) {
        ZipFile(archive).use { zip ->
            manifest.nodes.asSequence().filterNot(ArchivedNode::isDirectory).forEach { node ->
                val entry = zip.getEntry(payloadEntry(node.id))
                    ?: error("废纸篓归档缺少 ${node.name}")
                val digest = zip.getInputStream(entry).use { it.digestContents(buffer) }
                check(digest == ContentDigest(node.byteSize, node.sha256)) {
                    "废纸篓归档校验失败：${node.name}"
                }
            }
        }
    }

    private suspend fun restoreNode(
        zip: ZipFile,
        children: Map<String?, List<ArchivedNode>>,
        buffer: ByteArray,
        node: ArchivedNode,
        treeUri: Uri,
        parentUri: Uri,
        overrideName: String? = null,
        onCreated: (LibraryEntry) -> Unit = {},
    ): LibraryEntry {
        val name = overrideName ?: node.name
        val created = if (node.isDirectory) {
            workspaceRepository.createDirectory(treeUri, parentUri, name)
        } else {
            workspaceRepository.createFile(treeUri, parentUri, name, node.mimeType)
        }
        onCreated(created)
        if (node.isDirectory) {
            children[node.id].orEmpty().forEach { child ->
                restoreNode(zip, children, buffer, child, treeUri, created.uri)
            }
        } else {
            val payload = zip.getEntry(payloadEntry(node.id))
                ?: error("废纸篓归档缺少 ${node.name}")
            zip.getInputStream(payload).use { input ->
                val output = contentResolver.openOutputStream(created.uri, "wt")
                    ?: throw FileNotFoundException("无法恢复 ${node.name}")
                output.use { destination -> input.copyTo(destination) }
            }
            contentResolver.verifyContents(created.uri, ContentDigest(node.byteSize, node.sha256), buffer)
        }
        return created
    }

    private fun readManifest(archive: File): TrashManifest {
        if (!archive.isFile) throw FileNotFoundException("废纸篓项目不存在")
        ZipFile(archive).use { zip ->
            val manifestEntry = zip.getEntry(MANIFEST_ENTRY)
                ?: error("废纸篓元数据损坏")
            return decodeManifest(zip.getInputStream(manifestEntry))
        }
    }

    private fun writeManifest(manifest: TrashManifest, zip: ZipOutputStream) {
        val output = DataOutputStream(zip.buffered())
        output.writeInt(MANIFEST_MAGIC)
        output.writeInt(MANIFEST_VERSION)
        output.writeUTF(manifest.id)
        output.writeUTF(manifest.sourceUri)
        output.writeNullableUtf(manifest.originalParentUri)
        output.writeUTF(manifest.workspaceTreeUri)
        output.writeLong(manifest.deletedAt)
        output.writeUTF(manifest.rootNodeId)
        output.writeInt(manifest.nodes.size)
        manifest.nodes.forEach { node ->
            output.writeUTF(node.id)
            output.writeNullableUtf(node.parentId)
            output.writeUTF(node.name)
            output.writeUTF(node.mimeType)
            output.writeBoolean(node.isDirectory)
            output.writeLong(node.byteSize)
            output.writeUTF(node.sha256)
        }
        output.flush()
    }

    private fun decodeManifest(stream: InputStream): TrashManifest =
        DataInputStream(stream.buffered()).use { input ->
            check(input.readInt() == MANIFEST_MAGIC) { "废纸篓元数据无效" }
            check(input.readInt() == MANIFEST_VERSION) { "废纸篓版本不受支持" }
            val id = requireValidId(input.readUTF())
            val sourceUri = input.readUTF()
            val originalParentUri = input.readNullableUtf()
            val workspaceTreeUri = input.readUTF()
            val deletedAt = input.readLong()
            val rootNodeId = input.readUTF()
            val count = input.readInt()
            require(count in 1..MAX_ARCHIVED_NODES) { "废纸篓目录项目数量无效" }
            val nodes = List(count) {
                ArchivedNode(
                    id = input.readUTF(),
                    parentId = input.readNullableUtf(),
                    name = input.readUTF(),
                    mimeType = input.readUTF(),
                    isDirectory = input.readBoolean(),
                    byteSize = input.readLong(),
                    sha256 = input.readUTF(),
                )
            }
            TrashManifest(
                id = id,
                sourceUri = sourceUri,
                originalParentUri = originalParentUri,
                workspaceTreeUri = workspaceTreeUri,
                deletedAt = deletedAt,
                rootNodeId = rootNodeId,
                nodes = nodes,
            )
        }

    private fun ensureTrashDirectory() {
        check(trashDirectory.exists() || trashDirectory.mkdirs()) { "无法创建应用废纸篓" }
    }

    private fun archiveFile(id: String): File =
        File(trashDirectory, "$id.$ARCHIVE_EXTENSION")

    private fun requireValidId(id: String): String = UUID.fromString(id).toString()

    private data class TrashManifest(
        val id: String,
        val sourceUri: String,
        val originalParentUri: String?,
        val workspaceTreeUri: String,
        val deletedAt: Long,
        val rootNodeId: String,
        val nodes: List<ArchivedNode>,
    ) {
        fun toEntry(): TrashEntry {
            val root = nodes.single { it.id == rootNodeId }
            return TrashEntry(
                id = id,
                originalName = root.name,
                originalParentUri = originalParentUri,
                workspaceTreeUri = workspaceTreeUri,
                mimeType = root.mimeType,
                isDirectory = root.isDirectory,
                deletedAt = deletedAt,
                byteSize = nodes.sumOf(ArchivedNode::byteSize),
            )
        }
    }

    private data class ArchivedNode(
        val id: String,
        val parentId: String?,
        val name: String,
        val mimeType: String,
        val isDirectory: Boolean,
        val byteSize: Long,
        val sha256: String,
    )

    companion object {
        private const val TRASH_DIRECTORY_NAME = "library_trash"
        private const val ARCHIVE_EXTENSION = "mde-trash"
        private const val MANIFEST_ENTRY = "manifest.bin"
        private const val MANIFEST_MAGIC = 0x4D445452
        private const val MANIFEST_VERSION = 1
        private const val MAX_ARCHIVED_NODES = 100_000

        private fun payloadEntry(id: String): String = "payload/$id"
    }
}

private fun DataOutputStream.writeNullableUtf(value: String?) {
    writeBoolean(value != null)
    if (value != null) writeUTF(value)
}

private fun DataInputStream.readNullableUtf(): String? =
    if (readBoolean()) readUTF() else null

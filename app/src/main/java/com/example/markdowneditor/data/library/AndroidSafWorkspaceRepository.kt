package com.example.markdowneditor.data.library

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.markdowneditor.model.LibraryEntry
import com.example.markdowneditor.model.LibraryLocation
import java.io.FileNotFoundException
import java.util.ArrayDeque
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class AndroidSafWorkspaceRepository(
    private val contentResolver: ContentResolver,
) : WorkspaceRepository {
    override suspend fun openWorkspace(treeUri: Uri): LibraryLocation =
        withContext(Dispatchers.IO) {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            val root = queryEntry(rootUri, parentUri = null)
            require(root.isDirectory) { "所选位置不是文件夹" }
            LibraryLocation(root.uri, root.name)
        }

    override suspend fun getEntry(
        treeUri: Uri,
        uri: Uri,
        parentUri: Uri?,
    ): LibraryEntry = withContext(Dispatchers.IO) {
        requireBelongsToTree(treeUri, uri)
        queryEntry(uri, parentUri)
    }

    override suspend fun listChildren(
        treeUri: Uri,
        parentUri: Uri,
    ): List<LibraryEntry> = withContext(Dispatchers.IO) {
        requireBelongsToTree(treeUri, parentUri)
        suspendCancellableCoroutine { result ->
            val signal = CancellationSignal()
            result.invokeOnCancellation { signal.cancel() }
            val rows = runCatching {
                listChildrenBlocking(treeUri, parentUri, signal).apply {
                    signal.throwIfCanceled()
                    sortWith(ENTRY_ORDER)
                }
            }
            if (result.isActive) result.resumeWith(rows)
        }
    }

    override suspend fun createDirectory(
        treeUri: Uri,
        parentUri: Uri,
        name: String,
    ): LibraryEntry = withContext(Dispatchers.IO) {
        createEntryBlocking(
            treeUri = treeUri,
            parentUri = parentUri,
            name = LibraryNamePolicy.requireValidName(name),
            mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
        )
    }

    override suspend fun createFile(
        treeUri: Uri,
        parentUri: Uri,
        name: String,
        mimeType: String,
    ): LibraryEntry = withContext(Dispatchers.IO) {
        val validName = LibraryNamePolicy.requireValidName(name)
        val normalizedName = if (
            mimeType == WorkspaceRepository.MARKDOWN_MIME_TYPE &&
            !validName.hasSupportedTextExtension()
        ) {
            "$validName.md"
        } else {
            validName
        }
        createEntryBlocking(treeUri, parentUri, normalizedName, mimeType)
    }

    override suspend fun importFile(
        treeUri: Uri,
        parentUri: Uri,
        sourceUri: Uri,
        preferredName: String?,
    ): LibraryEntry = withContext(Dispatchers.IO) {
        val sourceName = preferredName?.takeIf(String::isNotBlank)
            ?: queryOpenableDisplayName(sourceUri)
            ?: Uri.decode(sourceUri.lastPathSegment ?: "导入文档.md")
        require(sourceName.hasSupportedTextExtension()) {
            "仅支持 .md、.markdown 和 .txt 文件"
        }
        val existingNames = buildList {
            forEachChildName(treeUri, parentUri) { _, name -> add(name) }
        }
        val targetName = LibraryNamePolicy.availableCopyName(sourceName, existingNames)
        val mimeType = contentResolver.getType(sourceUri)
            ?.takeUnless { it == "application/octet-stream" }
            ?: if (sourceName.lowercase(Locale.ROOT).endsWith(".txt")) {
                "text/plain"
            } else {
                WorkspaceRepository.MARKDOWN_MIME_TYPE
            }
        val created = createEntryBlocking(treeUri, parentUri, targetName, mimeType)
        try {
            copyContent(sourceUri, created.uri)
            queryEntry(created.uri, parentUri)
        } catch (error: Throwable) {
            runCatching { DocumentsContract.deleteDocument(contentResolver, created.uri) }
            throw error
        }
    }

    override suspend fun rename(
        treeUri: Uri,
        entry: LibraryEntry,
        newName: String,
    ): LibraryEntry = withContext(Dispatchers.IO) {
        val validName = LibraryNamePolicy.requireValidName(newName)
        val parentUri = requireNotNull(entry.parentUri) { "文档库根目录不能重命名" }
        ensureNoSiblingNamed(treeUri, parentUri, validName, exceptUri = entry.uri)
        val renamedUri = DocumentsContract.renameDocument(
            contentResolver,
            entry.uri,
            validName,
        ) ?: throw FileNotFoundException("此存储位置不支持重命名")
        queryEntry(renamedUri, parentUri)
    }

    override suspend fun move(
        treeUri: Uri,
        entry: LibraryEntry,
        targetParentUri: Uri,
    ): LibraryEntry = withContext(Dispatchers.IO) {
        val sourceParentUri = requireNotNull(entry.parentUri) { "文档库根目录不能移动" }
        if (sourceParentUri == targetParentUri) return@withContext entry
        requireBelongsToTree(treeUri, targetParentUri)
        val target = queryEntry(targetParentUri, parentUri = null)
        require(target.isDirectory) { "目标位置不是文件夹" }
        if (entry.isDirectory) {
            require(!containsDescendant(treeUri, entry.uri, targetParentUri)) {
                "不能把文件夹移动到它自身或其子文件夹中"
            }
        }
        ensureNoSiblingNamed(treeUri, targetParentUri, entry.name)

        val movedUri = runCatching {
            DocumentsContract.moveDocument(
                contentResolver,
                entry.uri,
                sourceParentUri,
                targetParentUri,
            )
        }.getOrNull()
        if (movedUri != null) {
            return@withContext queryEntry(movedUri, targetParentUri)
        }

        val copied = copyEntryRecursively(treeUri, entry, targetParentUri, entry.name)
        try {
            check(DocumentsContract.deleteDocument(contentResolver, entry.uri)) {
                "复制完成，但无法删除原文件"
            }
        } catch (error: Throwable) {
            runCatching { DocumentsContract.deleteDocument(contentResolver, copied.uri) }
            throw error
        }
        copied
    }

    override suspend fun deletePermanently(entry: LibraryEntry) =
        withContext(Dispatchers.IO) {
            check(DocumentsContract.deleteDocument(contentResolver, entry.uri)) {
                "此存储位置拒绝删除 ${entry.name}"
            }
        }

    private fun queryChildren(
        treeUri: Uri,
        parentUri: Uri,
        columns: Array<String>,
        signal: CancellationSignal? = null,
    ): Cursor {
        val parentId = DocumentsContract.getDocumentId(parentUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        return contentResolver.query(childrenUri, columns, null, null, null, signal)
            ?: throw FileNotFoundException("无法读取文件夹内容")
    }

    private fun listChildrenBlocking(
        treeUri: Uri,
        parentUri: Uri,
        signal: CancellationSignal? = null,
    ): MutableList<LibraryEntry> {
        val entries = mutableListOf<LibraryEntry>()
        queryChildren(treeUri, parentUri, DOCUMENT_PROJECTION, signal).use { cursor ->
            while (cursor.moveToNext()) {
                if (entries.size and 63 == 0) signal?.throwIfCanceled()
                val documentId = cursor.requiredString(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                entries.add(cursor.toEntry(uri, parentUri))
            }
        }
        return entries
    }

    private inline fun forEachChildName(
        treeUri: Uri,
        parentUri: Uri,
        action: (String, String) -> Unit,
    ) {
        queryChildren(treeUri, parentUri, NAME_PROJECTION).use { cursor ->
            while (cursor.moveToNext()) {
                action(
                    cursor.requiredString(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                    cursor.requiredString(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                )
            }
        }
    }

    private fun queryEntry(uri: Uri, parentUri: Uri?): LibraryEntry {
        val cursor = contentResolver.query(uri, DOCUMENT_PROJECTION, null, null, null)
            ?: throw FileNotFoundException("文件不可访问")
        cursor.use {
            if (!it.moveToFirst()) throw FileNotFoundException("文件不存在或权限已失效")
            return it.toEntry(uri, parentUri)
        }
    }

    private fun createEntryBlocking(
        treeUri: Uri,
        parentUri: Uri,
        name: String,
        mimeType: String,
    ): LibraryEntry {
        requireBelongsToTree(treeUri, parentUri)
        val parent = queryEntry(parentUri, parentUri = null)
        require(parent.isDirectory) { "目标位置不是文件夹" }
        require(parent.canCreateChildren) { "此存储位置不允许新建内容" }
        ensureNoSiblingNamed(treeUri, parentUri, name)
        val createdUri = DocumentsContract.createDocument(
            contentResolver,
            parentUri,
            mimeType,
            name,
        ) ?: throw FileNotFoundException("创建 $name 失败")
        return queryEntry(createdUri, parentUri)
    }

    private fun copyEntryRecursively(
        treeUri: Uri,
        source: LibraryEntry,
        targetParentUri: Uri,
        targetName: String,
    ): LibraryEntry {
        val created = createEntryBlocking(
            treeUri = treeUri,
            parentUri = targetParentUri,
            name = targetName,
            mimeType = source.mimeType,
        )
        try {
            if (source.isDirectory) {
                listChildrenBlocking(treeUri, source.uri).forEach { child ->
                    copyEntryRecursively(treeUri, child, created.uri, child.name)
                }
            } else {
                copyContent(source.uri, created.uri, verify = true)
            }
            return queryEntry(created.uri, targetParentUri)
        } catch (error: Throwable) {
            runCatching { DocumentsContract.deleteDocument(contentResolver, created.uri) }
            throw error
        }
    }

    private fun copyContent(sourceUri: Uri, targetUri: Uri, verify: Boolean = false) {
        val input = contentResolver.openInputStream(sourceUri)
            ?: throw FileNotFoundException("无法读取源文件")
        input.use { source ->
            val output = contentResolver.openOutputStream(targetUri, "wt")
                ?: throw FileNotFoundException("无法写入目标文件")
            if (verify) {
                // A fallback move deletes the original. Do that only after a verified copy.
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                val expected = output.use { target -> source.digestContents(buffer, target) }
                contentResolver.verifyContents(targetUri, expected, buffer)
            } else {
                output.use { target -> source.copyTo(target) }
            }
        }
    }

    private fun ensureNoSiblingNamed(
        treeUri: Uri,
        parentUri: Uri,
        name: String,
        exceptUri: Uri? = null,
    ) {
        val normalized = name.lowercase(Locale.ROOT)
        val exceptId = exceptUri?.let(DocumentsContract::getDocumentId)
        forEachChildName(treeUri, parentUri) { id, other ->
            require(id == exceptId || other.lowercase(Locale.ROOT) != normalized) {
                "同一文件夹中已存在“$name”"
            }
        }
    }

    private fun containsDescendant(
        treeUri: Uri,
        ancestorUri: Uri,
        candidateUri: Uri,
    ): Boolean {
        if (ancestorUri == candidateUri) return true
        val queue = ArrayDeque<Uri>()
        queue.add(ancestorUri)
        val visited = HashSet<Uri>()
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            listChildrenBlocking(treeUri, current)
                .asSequence()
                .filter(LibraryEntry::isDirectory)
                .forEach { child ->
                    if (child.uri == candidateUri) return true
                    queue.add(child.uri)
                }
        }
        return false
    }

    private fun queryOpenableDisplayName(uri: Uri): String? =
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && !cursor.isNull(index)) cursor.getString(index) else null
        }

    private fun requireBelongsToTree(treeUri: Uri, documentUri: Uri) {
        require(treeUri.authority == documentUri.authority) { "文件不属于当前文档库" }
        DocumentsContract.getDocumentId(documentUri)
    }

    private fun Cursor.toEntry(uri: Uri, parentUri: Uri?): LibraryEntry {
        val mimeType = requiredString(DocumentsContract.Document.COLUMN_MIME_TYPE)
        return LibraryEntry(
            uri = uri,
            parentUri = parentUri,
            name = requiredString(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            mimeType = mimeType,
            isDirectory = mimeType == DocumentsContract.Document.MIME_TYPE_DIR,
            lastModified = optionalLong(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
            size = optionalLong(DocumentsContract.Document.COLUMN_SIZE),
            flags = optionalInt(DocumentsContract.Document.COLUMN_FLAGS) ?: 0,
        )
    }

    private fun Cursor.requiredString(column: String): String {
        val index = getColumnIndexOrThrow(column)
        if (isNull(index)) throw FileNotFoundException("文件元数据缺少 $column")
        return getString(index)
    }

    private fun Cursor.optionalLong(column: String): Long? {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getLong(index).takeIf { it >= 0L } else null
    }

    private fun Cursor.optionalInt(column: String): Int? {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getInt(index) else null
    }

    companion object {
        private val ENTRY_ORDER = compareByDescending<LibraryEntry> { it.isDirectory }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            .thenBy { it.name }
        private val NAME_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )
        private val DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_FLAGS,
        )
    }
}

private fun String.hasSupportedTextExtension(): Boolean {
    val normalized = lowercase(Locale.ROOT)
    return normalized.endsWith(".md") ||
        normalized.endsWith(".markdown") ||
        normalized.endsWith(".txt")
}

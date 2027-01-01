package com.example.markdowneditor.data.library

import android.database.Cursor
import android.database.MatrixCursor
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException

/**
 * Stateful DocumentsProvider used by workspace repository instrumentation tests.
 *
 * Document IDs are intentionally independent from display names and parents. This mirrors providers
 * whose URIs remain stable across rename and move operations and catches code that incorrectly
 * treats a document URI as a filesystem path.
 */
class TestWorkspaceDocumentsProvider : DocumentsProvider() {
    private val lock = Any()
    private val nodes = linkedMapOf<String, Node>()
    private var nextId = 1L
    private var failDeletes = false
    private var deleteAttempts = 0

    private val backingDirectory: File
        get() = File(requireNotNull(context).cacheDir, BACKING_DIRECTORY_NAME)

    override fun onCreate(): Boolean {
        reset()
        return true
    }

    override fun queryRoots(projection: Array<out String>?): Cursor = synchronized(lock) {
        MatrixCursor(resolveRootProjection(projection)).apply {
            val row = newRow()
            columnNames.forEach { column ->
                when (column) {
                    DocumentsContract.Root.COLUMN_ROOT_ID -> row.add(ROOT_ID)
                    DocumentsContract.Root.COLUMN_DOCUMENT_ID -> row.add(ROOT_DOCUMENT_ID)
                    DocumentsContract.Root.COLUMN_TITLE -> row.add(ROOT_TITLE)
                    DocumentsContract.Root.COLUMN_SUMMARY -> row.add(ROOT_SUMMARY)
                    DocumentsContract.Root.COLUMN_FLAGS -> row.add(
                        DocumentsContract.Root.FLAG_SUPPORTS_CREATE or
                            DocumentsContract.Root.FLAG_SUPPORTS_IS_CHILD,
                    )
                    DocumentsContract.Root.COLUMN_MIME_TYPES -> row.add(SUPPORTED_MIME_TYPES)
                    DocumentsContract.Root.COLUMN_AVAILABLE_BYTES -> row.add(Long.MAX_VALUE)
                    else -> row.add(null)
                }
            }
        }
    }

    override fun queryDocument(
        documentId: String,
        projection: Array<out String>?,
    ): Cursor = synchronized(lock) {
        MatrixCursor(resolveDocumentProjection(projection)).also { cursor ->
            includeNode(cursor, requireNode(documentId))
        }
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor = synchronized(lock) {
        requireDirectory(parentDocumentId)
        MatrixCursor(resolveDocumentProjection(projection)).also { cursor ->
            nodes.values
                .asSequence()
                .filter { it.parentId == parentDocumentId }
                .sortedWith(compareBy<Node>({ !it.isDirectory }, { it.displayName.lowercase() }))
                .forEach { includeNode(cursor, it) }
        }
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String,
    ): String = synchronized(lock) {
        requireDirectory(parentDocumentId)
        require(displayName.isNotBlank()) { "Display name may not be blank" }
        check(
            nodes.values.none {
                it.parentId == parentDocumentId && it.displayName == displayName
            },
        ) { "A sibling named $displayName already exists" }

        val id = "document-${nextId++}"
        val node = Node(
            id = id,
            parentId = parentDocumentId,
            displayName = displayName,
            mimeType = mimeType,
            lastModified = System.currentTimeMillis(),
        )
        nodes[id] = node
        if (!node.isDirectory) {
            backingFile(id).apply {
                parentFile?.mkdirs()
                createNewFile()
            }
        }
        id
    }

    override fun renameDocument(documentId: String, displayName: String): String =
        synchronized(lock) {
            require(documentId != ROOT_DOCUMENT_ID) { "The root cannot be renamed" }
            require(displayName.isNotBlank()) { "Display name may not be blank" }
            val node = requireNode(documentId)
            check(
                nodes.values.none {
                    it.id != documentId &&
                        it.parentId == node.parentId &&
                        it.displayName == displayName
                },
            ) { "A sibling named $displayName already exists" }
            node.displayName = displayName
            node.lastModified = System.currentTimeMillis()
            documentId
        }

    override fun moveDocument(
        sourceDocumentId: String,
        sourceParentDocumentId: String,
        targetParentDocumentId: String,
    ): String = synchronized(lock) {
        require(sourceDocumentId != ROOT_DOCUMENT_ID) { "The root cannot be moved" }
        val source = requireNode(sourceDocumentId)
        require(source.parentId == sourceParentDocumentId) {
            "$sourceDocumentId is not a child of $sourceParentDocumentId"
        }
        requireDirectory(targetParentDocumentId)
        require(!isDescendant(sourceDocumentId, targetParentDocumentId)) {
            "A directory cannot be moved into its descendant"
        }
        check(
            nodes.values.none {
                it.id != sourceDocumentId &&
                    it.parentId == targetParentDocumentId &&
                    it.displayName == source.displayName
            },
        ) { "The target already contains ${source.displayName}" }
        source.parentId = targetParentDocumentId
        source.lastModified = System.currentTimeMillis()
        sourceDocumentId
    }

    override fun deleteDocument(documentId: String) {
        synchronized(lock) {
            deleteAttempts++
            if (failDeletes) {
                throw FileNotFoundException("simulated delete failure")
            }
            require(documentId != ROOT_DOCUMENT_ID) { "The root cannot be deleted" }
            requireNode(documentId)
            descendantIds(documentId)
                .asReversed()
                .forEach(::removeNode)
            removeNode(documentId)
        }
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor = synchronized(lock) {
        signal?.throwIfCanceled()
        val node = requireNode(documentId)
        if (node.isDirectory) {
            throw FileNotFoundException("Cannot open a directory: $documentId")
        }
        ParcelFileDescriptor.open(backingFile(documentId), ParcelFileDescriptor.parseMode(mode))
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        synchronized(lock) {
            if (parentDocumentId == documentId) return@synchronized false
            var current = nodes[documentId]?.parentId
            while (current != null) {
                if (current == parentDocumentId) return@synchronized true
                current = nodes[current]?.parentId
            }
            false
        }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        synchronized(lock) {
            when (method) {
                METHOD_RESET -> reset()
                METHOD_SET_DELETE_FAILURE -> failDeletes = arg.toBoolean()
                METHOD_GET_STATE -> Unit
                else -> return super.call(method, arg, extras)
            }
            Bundle().apply {
                putInt(KEY_DOCUMENT_COUNT, nodes.size)
                putInt(KEY_DELETE_ATTEMPTS, deleteAttempts)
                putBoolean(KEY_DELETE_FAILURE_ENABLED, failDeletes)
            }
        }

    private fun reset() {
        synchronized(lock) {
            backingDirectory.deleteRecursively()
            backingDirectory.mkdirs()
            nodes.clear()
            nodes[ROOT_DOCUMENT_ID] = Node(
                id = ROOT_DOCUMENT_ID,
                parentId = null,
                displayName = ROOT_TITLE,
                mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
                lastModified = System.currentTimeMillis(),
            )
            nextId = 1L
            failDeletes = false
            deleteAttempts = 0
        }
    }

    private fun includeNode(cursor: MatrixCursor, node: Node) {
        val row = cursor.newRow()
        cursor.columnNames.forEach { column ->
            when (column) {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID -> row.add(node.id)
                DocumentsContract.Document.COLUMN_DISPLAY_NAME -> row.add(node.displayName)
                DocumentsContract.Document.COLUMN_MIME_TYPE -> row.add(node.mimeType)
                DocumentsContract.Document.COLUMN_LAST_MODIFIED -> row.add(node.lastModified)
                DocumentsContract.Document.COLUMN_SIZE -> row.add(
                    if (node.isDirectory) null else backingFile(node.id).length(),
                )
                DocumentsContract.Document.COLUMN_FLAGS -> row.add(flagsFor(node))
                else -> row.add(null)
            }
        }
    }

    private fun flagsFor(node: Node): Int = if (node.id == ROOT_DOCUMENT_ID) {
        DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE
    } else if (node.isDirectory) {
        DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE or
            DocumentsContract.Document.FLAG_SUPPORTS_DELETE or
            DocumentsContract.Document.FLAG_SUPPORTS_MOVE or
            DocumentsContract.Document.FLAG_SUPPORTS_RENAME
    } else {
        DocumentsContract.Document.FLAG_SUPPORTS_WRITE or
            DocumentsContract.Document.FLAG_SUPPORTS_DELETE or
            DocumentsContract.Document.FLAG_SUPPORTS_MOVE or
            DocumentsContract.Document.FLAG_SUPPORTS_RENAME
    }

    private fun requireNode(documentId: String): Node =
        nodes[documentId] ?: throw FileNotFoundException("Unknown document: $documentId")

    private fun requireDirectory(documentId: String): Node = requireNode(documentId).also {
        if (!it.isDirectory) throw FileNotFoundException("Not a directory: $documentId")
    }

    private fun isDescendant(ancestorId: String, candidateId: String): Boolean {
        var current: String? = candidateId
        while (current != null) {
            if (current == ancestorId) return true
            current = nodes[current]?.parentId
        }
        return false
    }

    private fun descendantIds(parentId: String): List<String> = buildList {
        nodes.values.filter { it.parentId == parentId }.forEach { child ->
            add(child.id)
            addAll(descendantIds(child.id))
        }
    }

    private fun removeNode(documentId: String) {
        val removed = nodes.remove(documentId) ?: return
        if (!removed.isDirectory) backingFile(documentId).delete()
    }

    private fun backingFile(documentId: String): File =
        File(backingDirectory, "$documentId.content")

    private data class Node(
        val id: String,
        var parentId: String?,
        var displayName: String,
        val mimeType: String,
        var lastModified: Long,
    ) {
        val isDirectory: Boolean
            get() = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
    }

    companion object {
        const val AUTHORITY = "markdown-editor-workspace-test"
        const val ROOT_ID = "workspace-root"
        const val ROOT_DOCUMENT_ID = "root"

        const val METHOD_RESET = "reset"
        const val METHOD_SET_DELETE_FAILURE = "set-delete-failure"
        const val METHOD_GET_STATE = "get-state"

        const val KEY_DOCUMENT_COUNT = "document-count"
        const val KEY_DELETE_ATTEMPTS = "delete-attempts"
        const val KEY_DELETE_FAILURE_ENABLED = "delete-failure-enabled"

        private const val ROOT_TITLE = "Test workspace"
        private const val ROOT_SUMMARY = "Instrumentation-only hierarchical workspace"
        private const val BACKING_DIRECTORY_NAME = "test-workspace-documents-provider"
        private const val SUPPORTED_MIME_TYPES = "text/markdown\ntext/plain"

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            DocumentsContract.Root.COLUMN_ROOT_ID,
            DocumentsContract.Root.COLUMN_DOCUMENT_ID,
            DocumentsContract.Root.COLUMN_TITLE,
            DocumentsContract.Root.COLUMN_SUMMARY,
            DocumentsContract.Root.COLUMN_FLAGS,
            DocumentsContract.Root.COLUMN_MIME_TYPES,
            DocumentsContract.Root.COLUMN_AVAILABLE_BYTES,
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_SIZE,
        )

        private fun resolveRootProjection(projection: Array<out String>?): Array<String> =
            projection?.map(String::toString)?.toTypedArray() ?: DEFAULT_ROOT_PROJECTION

        private fun resolveDocumentProjection(projection: Array<out String>?): Array<String> =
            projection?.map(String::toString)?.toTypedArray() ?: DEFAULT_DOCUMENT_PROJECTION
    }
}

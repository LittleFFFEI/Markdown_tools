package com.example.markdowneditor.model

import android.net.Uri
import android.provider.DocumentsContract

enum class LibrarySection {
    FILES,
    RECENT,
    TRASH,
}

data class LibraryEntry(
    val uri: Uri,
    val parentUri: Uri?,
    val name: String,
    val mimeType: String,
    val isDirectory: Boolean,
    val lastModified: Long?,
    val size: Long?,
    val flags: Int,
) {
    val canCreateChildren: Boolean
        get() = isDirectory && flags.hasFlag(DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE)

    val canRename: Boolean
        get() = flags.hasFlag(DocumentsContract.Document.FLAG_SUPPORTS_RENAME)

    val canMove: Boolean
        get() = flags.hasFlag(DocumentsContract.Document.FLAG_SUPPORTS_MOVE)

    val canDelete: Boolean
        get() = flags.hasFlag(DocumentsContract.Document.FLAG_SUPPORTS_DELETE)

    val canWrite: Boolean
        get() = flags.hasFlag(DocumentsContract.Document.FLAG_SUPPORTS_WRITE)
}

data class LibraryLocation(
    val uri: Uri,
    val name: String,
)

data class RecentDocument(
    val uri: String,
    val displayName: String,
    val lastOpenedAt: Long,
    val workspaceTreeUri: String?,
)

data class TrashEntry(
    val id: String,
    val originalName: String,
    val originalParentUri: String?,
    val workspaceTreeUri: String,
    val mimeType: String,
    val isDirectory: Boolean,
    val deletedAt: Long,
    val byteSize: Long,
)

data class TrashRestoreResult(
    val entry: LibraryEntry,
    val restoredToOriginalParent: Boolean,
)

private fun Int.hasFlag(flag: Int): Boolean = this and flag != 0

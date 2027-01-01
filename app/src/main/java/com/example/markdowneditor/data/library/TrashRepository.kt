package com.example.markdowneditor.data.library

import android.net.Uri
import com.example.markdowneditor.model.LibraryEntry
import com.example.markdowneditor.model.TrashEntry
import com.example.markdowneditor.model.TrashRestoreResult

interface TrashRepository {
    suspend fun list(): List<TrashEntry>

    suspend fun moveToTrash(treeUri: Uri, entry: LibraryEntry): TrashEntry

    suspend fun restore(
        entry: TrashEntry,
        targetParentUri: Uri? = null,
    ): TrashRestoreResult

    suspend fun deletePermanently(id: String)
}

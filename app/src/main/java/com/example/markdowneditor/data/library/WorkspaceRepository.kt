package com.example.markdowneditor.data.library

import android.net.Uri
import com.example.markdowneditor.model.LibraryEntry
import com.example.markdowneditor.model.LibraryLocation

interface WorkspaceRepository {
    suspend fun openWorkspace(treeUri: Uri): LibraryLocation

    suspend fun getEntry(
        treeUri: Uri,
        uri: Uri,
        parentUri: Uri? = null,
    ): LibraryEntry

    suspend fun listChildren(treeUri: Uri, parentUri: Uri): List<LibraryEntry>

    suspend fun createDirectory(
        treeUri: Uri,
        parentUri: Uri,
        name: String,
    ): LibraryEntry

    suspend fun createFile(
        treeUri: Uri,
        parentUri: Uri,
        name: String,
        mimeType: String = MARKDOWN_MIME_TYPE,
    ): LibraryEntry

    suspend fun importFile(
        treeUri: Uri,
        parentUri: Uri,
        sourceUri: Uri,
        preferredName: String? = null,
    ): LibraryEntry

    suspend fun rename(
        treeUri: Uri,
        entry: LibraryEntry,
        newName: String,
    ): LibraryEntry

    suspend fun move(
        treeUri: Uri,
        entry: LibraryEntry,
        targetParentUri: Uri,
    ): LibraryEntry

    suspend fun deletePermanently(entry: LibraryEntry)

    companion object {
        const val MARKDOWN_MIME_TYPE = "text/markdown"
    }
}

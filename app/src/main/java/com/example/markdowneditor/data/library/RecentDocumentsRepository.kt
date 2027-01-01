package com.example.markdowneditor.data.library

import android.net.Uri
import com.example.markdowneditor.model.RecentDocument

interface RecentDocumentsRepository {
    suspend fun list(): List<RecentDocument>

    suspend fun record(document: RecentDocument): List<RecentDocument>

    suspend fun relocate(oldUri: Uri, newUri: Uri, treeUri: Uri, displayName: String)

    suspend fun remove(uri: String): List<RecentDocument>

    suspend fun clear()

    suspend fun migrateLegacyUriOnce(uri: String?): List<RecentDocument>
}

package com.example.markdowneditor

import android.content.Context
import com.example.markdowneditor.data.AndroidDocumentRepository
import com.example.markdowneditor.data.AndroidDraftRepository
import com.example.markdowneditor.data.DocumentRepository
import com.example.markdowneditor.data.DraftRepository
import com.example.markdowneditor.data.SettingsRepository
import com.example.markdowneditor.data.library.AndroidPrivateTrashRepository
import com.example.markdowneditor.data.library.AndroidRecentDocumentsRepository
import com.example.markdowneditor.data.library.AndroidSafWorkspaceRepository
import com.example.markdowneditor.data.library.RecentDocumentsRepository
import com.example.markdowneditor.data.library.TrashRepository
import com.example.markdowneditor.data.library.WorkspaceRepository

class AppContainer(context: Context) {
    val documentRepository: DocumentRepository =
        AndroidDocumentRepository(context.contentResolver)
    val draftRepository: DraftRepository = AndroidDraftRepository(context)
    val settingsRepository = SettingsRepository(context)
    val workspaceRepository: WorkspaceRepository =
        AndroidSafWorkspaceRepository(context.contentResolver)
    val recentDocumentsRepository: RecentDocumentsRepository =
        AndroidRecentDocumentsRepository(context)
    val trashRepository: TrashRepository = AndroidPrivateTrashRepository(
        context = context,
        contentResolver = context.contentResolver,
        workspaceRepository = workspaceRepository,
    )
}

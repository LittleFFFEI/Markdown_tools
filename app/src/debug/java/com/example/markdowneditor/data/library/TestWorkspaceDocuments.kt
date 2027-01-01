package com.example.markdowneditor.data.library

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract

/** Small client used by repository tests to control TestWorkspaceDocumentsProvider. */
object TestWorkspaceDocuments {
    val treeUri: Uri = DocumentsContract.buildTreeDocumentUri(
        TestWorkspaceDocumentsProvider.AUTHORITY,
        TestWorkspaceDocumentsProvider.ROOT_DOCUMENT_ID,
    )

    val rootUri: Uri = DocumentsContract.buildDocumentUriUsingTree(
        treeUri,
        TestWorkspaceDocumentsProvider.ROOT_DOCUMENT_ID,
    )

    fun reset(resolver: ContentResolver): Bundle =
        requireNotNull(
            resolver.call(
                TestWorkspaceDocumentsProvider.AUTHORITY,
                TestWorkspaceDocumentsProvider.METHOD_RESET,
                null,
                null,
            ),
        )

    fun setDeleteFailure(resolver: ContentResolver, enabled: Boolean): Bundle =
        requireNotNull(
            resolver.call(
                TestWorkspaceDocumentsProvider.AUTHORITY,
                TestWorkspaceDocumentsProvider.METHOD_SET_DELETE_FAILURE,
                enabled.toString(),
                null,
            ),
        )

    fun state(resolver: ContentResolver): Bundle =
        requireNotNull(
            resolver.call(
                TestWorkspaceDocumentsProvider.AUTHORITY,
                TestWorkspaceDocumentsProvider.METHOD_GET_STATE,
                null,
                null,
            ),
        )

    fun childUri(parentDocumentId: String): Uri =
        DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            parentDocumentId,
        )
}

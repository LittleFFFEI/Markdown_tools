package com.example.markdowneditor.data

import android.net.Uri
import android.provider.DocumentsContract

/** A single-file grant and a tree grant can identify the very same provider document.
 * The normalized URI is for comparison only. Keep the original grant when opening a file.
 */
internal fun Uri.documentIdentity(): Uri {
    if (scheme != "content") return this
    val provider = authority ?: return this
    val parts = pathSegments
    val id = when {
        parts.size == 2 && parts[0] == "document" -> parts[1]
        parts.size == 4 && parts[0] == "tree" && parts[2] == "document" -> parts[3]
        else -> return this
    }
    return DocumentsContract.buildDocumentUri(provider, id)
}

internal fun Uri?.sameDocumentAs(other: Uri): Boolean =
    this != null && (this == other || documentIdentity() == other.documentIdentity())

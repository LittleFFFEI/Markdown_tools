package com.example.markdowneditor.data.library

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.core.net.toUri
import com.example.markdowneditor.data.documentIdentity
import com.example.markdowneditor.model.RecentDocument
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AndroidRecentDocumentsRepository(
    context: Context,
) : RecentDocumentsRepository {
    private val applicationContext = context.applicationContext
    private val storageFile = AtomicFile(
        File(applicationContext.filesDir, "library/recent_documents.bin"),
    )
    private val mutex = Mutex()
    private var cachedState: StoredRecentState? = null

    override suspend fun list(): List<RecentDocument> = withState { state ->
        RecentDocumentPolicy.normalize(state.documents)
    }

    override suspend fun record(document: RecentDocument): List<RecentDocument> =
        mutate { state ->
            val key = document.uri.toUri().documentIdentity()
            val previous = state.documents.filterNot { it.uri.toUri().documentIdentity() == key }
            state.copy(documents = RecentDocumentPolicy.record(previous, document))
        }.documents

    override suspend fun relocate(oldUri: Uri, newUri: Uri, treeUri: Uri, displayName: String) {
        val key = oldUri.documentIdentity()
        mutate { state ->
            val moved = state.documents.map { document ->
                if (document.uri.toUri().documentIdentity() != key) document
                else document.copy(
                    uri = newUri.toString(), displayName = displayName, workspaceTreeUri = treeUri.toString(),
                )
            }
            state.copy(documents = moved.distinctBy { it.uri.toUri().documentIdentity() })
        }
    }

    override suspend fun remove(uri: String): List<RecentDocument> =
        mutate { state ->
            val key = uri.toUri().documentIdentity()
            state.copy(documents = state.documents.filterNot { it.uri.toUri().documentIdentity() == key })
        }.documents

    override suspend fun clear() {
        mutate { state -> state.copy(documents = emptyList()) }
    }

    override suspend fun migrateLegacyUriOnce(uri: String?): List<RecentDocument> =
        mutate { state ->
            if (state.legacyMigrationComplete) {
                state
            } else {
                val migrated = uri
                    ?.takeIf { it.isNotBlank() && state.documents.isEmpty() }
                    ?.let { value ->
                        RecentDocument(
                            uri = value,
                            displayName = resolveDisplayName(value),
                            lastOpenedAt = System.currentTimeMillis(),
                            workspaceTreeUri = null,
                        )
                    }
                state.copy(
                    legacyMigrationComplete = true,
                    documents = migrated?.let {
                        RecentDocumentPolicy.record(state.documents, it)
                    } ?: state.documents,
                )
            }
        }.documents

    private suspend fun <T> withState(
        block: (StoredRecentState) -> T,
    ): T = withContext(Dispatchers.IO) {
        mutex.withLock { block(loadState()) }
    }

    private suspend fun mutate(
        transform: (StoredRecentState) -> StoredRecentState,
    ): StoredRecentState = withContext(Dispatchers.IO) {
        mutex.withLock {
            val previous = loadState()
            val transformed = transform(previous)
            val updated = transformed.copy(
                documents = RecentDocumentPolicy.normalize(transformed.documents),
            )
            if (previous != updated) writeState(updated)
            cachedState = updated
            updated
        }
    }

    private fun loadState(): StoredRecentState {
        cachedState?.let { return it }
        val state = if (!storageFile.baseFile.exists()) {
            StoredRecentState()
        } else {
            runCatching { decode(storageFile.readFully()) }
                .getOrElse { StoredRecentState() }
        }
        cachedState = state
        return state
    }

    private fun writeState(state: StoredRecentState) {
        storageFile.baseFile.parentFile?.let { directory ->
            check(directory.exists() || directory.mkdirs()) {
                "无法创建最近文件存储目录"
            }
        }
        val bytes = encode(state)
        var output: FileOutputStream? = null
        try {
            output = storageFile.startWrite()
            output.write(bytes)
            output.flush()
            storageFile.finishWrite(output)
            output = null
        } catch (error: Throwable) {
            output?.let(storageFile::failWrite)
            throw error
        }
    }

    private fun resolveDisplayName(uriValue: String): String {
        val uri = uriValue.toUri()
        runCatching {
            applicationContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0 && !cursor.isNull(index)) {
                        cursor.getString(index)?.takeIf(String::isNotBlank)?.let { return it }
                    }
                }
            }
        }
        return Uri.decode(uri.lastPathSegment ?: "最近文档")
    }

    private fun encode(state: StoredRecentState): ByteArray =
        ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(VERSION)
                output.writeBoolean(state.legacyMigrationComplete)
                output.writeInt(state.documents.size)
                state.documents.forEach { document ->
                    output.writeUTF(document.uri)
                    output.writeUTF(document.displayName)
                    output.writeLong(document.lastOpenedAt)
                    output.writeBoolean(document.workspaceTreeUri != null)
                    document.workspaceTreeUri?.let(output::writeUTF)
                }
            }
            bytes.toByteArray()
        }

    private fun decode(bytes: ByteArray): StoredRecentState =
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            check(input.readInt() == MAGIC) { "最近文件数据无效" }
            check(input.readInt() == VERSION) { "最近文件数据版本不受支持" }
            val migrated = input.readBoolean()
            val count = input.readInt()
            require(count in 0..MAX_STORED_RECORDS) { "最近文件数量无效" }
            val documents = List(count) {
                RecentDocument(
                    uri = input.readUTF(),
                    displayName = input.readUTF(),
                    lastOpenedAt = input.readLong(),
                    workspaceTreeUri = if (input.readBoolean()) input.readUTF() else null,
                )
            }
            StoredRecentState(
                legacyMigrationComplete = migrated,
                documents = RecentDocumentPolicy.normalize(documents)
                    .distinctBy { it.uri.toUri().documentIdentity() },
            )
        }

    private data class StoredRecentState(
        val legacyMigrationComplete: Boolean = false,
        val documents: List<RecentDocument> = emptyList(),
    )

    companion object {
        private const val MAGIC = 0x4D445243
        private const val VERSION = 1
        private const val MAX_STORED_RECORDS = 1_000
    }
}

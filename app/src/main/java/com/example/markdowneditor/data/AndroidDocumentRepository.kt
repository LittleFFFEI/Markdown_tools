package com.example.markdowneditor.data

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import com.example.markdowneditor.model.DocumentSnapshot
import com.example.markdowneditor.model.LineEnding
import com.example.markdowneditor.model.SaveOutcome
import com.example.markdowneditor.model.SaveRequest
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AndroidDocumentRepository(
    private val contentResolver: ContentResolver,
) : DocumentRepository {
    override suspend fun open(uri: Uri): DocumentSnapshot = withContext(Dispatchers.IO) {
        val metadata = queryMetadata(uri)
        require(isSupportedName(metadata.displayName)) {
            "仅支持 .md、.markdown 和 .txt 文件"
        }
        val decoded = readFile(uri) { TextCodec.readDocument(it) }
        DocumentSnapshot(
            uri = uri,
            displayName = metadata.displayName,
            text = decoded.text,
            lineEnding = decoded.lineEnding,
            lastModified = metadata.lastModified,
            contentHash = TextCodec.sha256(decoded.text),
        )
    }

    override suspend fun save(uri: Uri, request: SaveRequest): SaveOutcome =
        withContext(Dispatchers.IO) {
            try {
                if (!request.force) {
                    val actual = queryMetadata(uri).lastModified
                    val changed = request.expectedContentHash?.let {
                        readFile(uri) { stream -> TextCodec.hashDocument(stream) } != it
                    } ?: (request.expectedLastModified != null && actual != null &&
                        request.expectedLastModified != actual)
                    if (changed) return@withContext SaveOutcome.Conflict(actual)
                }

                val normalized = TextCodec.normalizeLineEndings(request.text)
                // Match readDocument's BOM and newline handling, including pasted Windows text.
                val hash = TextCodec.sha256(normalized.removePrefix("\uFEFF"))
                writeTruncated(uri, normalized, request.lineEnding)
                val after = queryMetadata(uri)
                SaveOutcome.Success(
                    lastModified = after.lastModified,
                    contentHash = hash,
                    displayName = after.displayName,
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                SaveOutcome.Failure(
                    message = if (error is CharacterCodingException) "文本包含不完整字符，未写入文件"
                        else error.message ?: "保存文件失败",
                    cause = error,
                )
            }
        }

    private inline fun <T : Any> readFile(uri: Uri, read: (InputStream) -> T): T = try {
        contentResolver.openInputStream(uri)?.use(read)
            ?: throw FileNotFoundException("无法读取文件")
    } catch (error: CharacterCodingException) {
        throw IOException("文件不是有效的 UTF-8 文本", error)
    }

    private fun writeTruncated(uri: Uri, normalized: String, lineEnding: LineEnding) {
        val descriptor = try {
            contentResolver.openFileDescriptor(uri, "rwt")
        } catch (_: FileNotFoundException) {
            contentResolver.openFileDescriptor(uri, "wt")
        } ?: throw FileNotFoundException("无法写入所选文件")

        descriptor.use {
            FileOutputStream(it.fileDescriptor).use { output ->
                TextCodec.writeDocument(output, normalized, lineEnding)
                output.fd.sync()
            }
        }
    }

    private fun queryMetadata(uri: Uri): Metadata {
        var name: String? = null
        var lastModified: Long? = null
        contentResolver.query(
            uri,
            arrayOf(
                OpenableColumns.DISPLAY_NAME,
                "last_modified",
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                name = cursor.stringOrNull(OpenableColumns.DISPLAY_NAME)
                lastModified = cursor.longOrNull("last_modified")?.takeIf { it > 0L }
            }
        }
        return Metadata(
            displayName = name ?: uri.lastPathSegment ?: "未命名.md",
            lastModified = lastModified,
        )
    }

    private fun Cursor.stringOrNull(columnName: String): String? {
        val index = getColumnIndex(columnName)
        return if (index >= 0 && !isNull(index)) getString(index) else null
    }

    private fun Cursor.longOrNull(columnName: String): Long? {
        val index = getColumnIndex(columnName)
        return if (index >= 0 && !isNull(index)) getLong(index) else null
    }

    private fun isSupportedName(name: String): Boolean {
        val normalized = name.lowercase()
        return normalized.endsWith(".md") ||
            normalized.endsWith(".markdown") ||
            normalized.endsWith(".txt")
    }

    private data class Metadata(
        val displayName: String,
        val lastModified: Long?,
    )
}

package com.example.markdowneditor.data

import android.content.Context
import android.util.AtomicFile
import android.util.JsonWriter
import com.example.markdowneditor.model.DraftSnapshot
import com.example.markdowneditor.model.LineEnding
import com.example.markdowneditor.model.PreviewMode
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

class AndroidDraftRepository(context: Context) : DraftRepository {
    private val draftDirectory = File(context.filesDir, "drafts")
    private val atomicFile = AtomicFile(File(draftDirectory, "current.json"))

    private val mutex = Mutex()
    private var unreadableDraft = false

    private suspend fun <T> access(block: () -> T): T =
        withContext(Dispatchers.IO) { mutex.withLock { block() } }

    override suspend fun load(): DraftSnapshot? = access {
        val base = atomicFile.baseFile
        if (!base.exists() && !File(base.path + ".bak").exists()) return@access null
        val bytes = atomicFile.readFully()
        try {
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            val text = json.opt("text") as? String ?: throw JSONException("Missing draft text")
            unreadableDraft = false
            DraftSnapshot(
                text = text,
                documentUri = json.optString("documentUri")
                    .takeUnless { it.isBlank() || it == "null" },
                displayName = json.optString("displayName", "未命名.md"),
                lineEnding = enumValueOrDefault(
                    json.optString("lineEnding"),
                    LineEnding.LF,
                ),
                savedContentHash = json.optString("savedContentHash"),
                updatedAt = json.optLong("updatedAt"),
                selectionStart = json.optInt("selectionStart").coerceIn(0, text.length),
                selectionEnd = json.optInt("selectionEnd").coerceIn(0, text.length),
                previewMode = enumValueOrDefault(
                    json.optString("previewMode"),
                    PreviewMode.EDITOR,
                ),
            )
        } catch (error: JSONException) {
            unreadableDraft = true
            throw IOException("草稿格式异常", error)
        }
    }

    override suspend fun save(snapshot: DraftSnapshot): Unit = access {
        draftDirectory.mkdirs()
        if (unreadableDraft && atomicFile.baseFile.exists()) {
            val backup = File(draftDirectory, "unreadable-${System.currentTimeMillis()}.json")
            if (!atomicFile.baseFile.renameTo(backup)) throw IOException("无法保留异常草稿")
            unreadableDraft = false
        }
        val stream = atomicFile.startWrite()
        try {
            // Emit JSON directly to the private file instead of materializing another
            // escaped String and ByteArray of the entire document on every autosave.
            JsonWriter(stream.bufferedWriter(Charsets.UTF_8)).apply {
                beginObject()
                name("version").value(1L)
                name("text").value(snapshot.text)
                name("documentUri").value(snapshot.documentUri)
                name("displayName").value(snapshot.displayName)
                name("lineEnding").value(snapshot.lineEnding.name)
                name("savedContentHash").value(snapshot.savedContentHash)
                name("updatedAt").value(snapshot.updatedAt)
                name("selectionStart").value(snapshot.selectionStart.toLong())
                name("selectionEnd").value(snapshot.selectionEnd.toLong())
                name("previewMode").value(snapshot.previewMode.name)
                endObject()
                flush()
            }
            atomicFile.finishWrite(stream) // AtomicFile syncs and closes the stream.
        } catch (error: Throwable) {
            atomicFile.failWrite(stream)
            throw error
        }
    }

    override suspend fun discard(): Unit = access {
        atomicFile.delete()
        unreadableDraft = false
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(
        value: String,
        default: T,
    ): T = enumValues<T>().firstOrNull { it.name == value } ?: default
}

package com.example.markdowneditor.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.markdowneditor.model.LineEnding
import com.example.markdowneditor.model.SaveOutcome
import com.example.markdowneditor.model.SaveRequest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidDocumentRepositoryTest {
    private lateinit var context: Context
    private lateinit var repository: AndroidDocumentRepository
    private val uri = Uri.parse("content://markdown-editor-test/document/demo.md")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        setReportedLastModified(1000L)
        setWriteFailure(false)
        context.contentResolver.openOutputStream(uri, "wt")!!.use { output ->
            output.write(
                byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
                    "第一行\r\n第二行\r\n".toByteArray(Charsets.UTF_8),
            )
        }
        repository = AndroidDocumentRepository(context.contentResolver)
    }

    @After
    fun tearDown() {
        context.contentResolver.delete(uri, null, null)
    }

    @Test
    fun openUsesStrictUtf8AndDetectsCrlf() = runBlocking {
        val snapshot = repository.open(uri)

        assertEquals("第一行\n第二行\n", snapshot.text)
        assertEquals(LineEnding.CRLF, snapshot.lineEnding)
        assertEquals("demo.md", snapshot.displayName)
    }

    @Test
    fun savePreservesRequestedLineEnding() = runBlocking {
        val outcome = repository.save(
            uri,
            SaveRequest(
                text = "a\nb\n",
                lineEnding = LineEnding.CRLF,
                expectedLastModified = 1000L,
            ),
        )

        assertTrue(outcome is SaveOutcome.Success)
        val saved = context.contentResolver.openInputStream(uri)!!.use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        }
        assertEquals("a\r\nb\r\n", saved)
    }

    @Test
    fun savingPastedLineEndingsTwiceUsesTheSameHashAsReopening() = runBlocking {
        val first = repository.save(uri, SaveRequest(
            text = "甲\r\n乙\r丙\n😀", lineEnding = LineEnding.CRLF, expectedLastModified = 1000L,
        )) as SaveOutcome.Success
        val reopened = repository.open(uri)
        assertEquals("甲\n乙\n丙\n😀", reopened.text)
        val second = repository.save(uri, SaveRequest(
            text = "第二次保存", lineEnding = LineEnding.CRLF, expectedLastModified = 1000L,
            expectedContentHash = first.contentHash,
        ))
        assertTrue("False conflict on second save: $second", second is SaveOutcome.Success)
        assertEquals(reopened.contentHash, first.contentHash)
        assertEquals("第二次保存", repository.open(uri).text)
    }

    @Test
    fun invalidUtf16IsRejectedBeforeTruncation() = runBlocking {
        val original = repository.open(uri)
        val result = repository.save(uri, SaveRequest("中文\uD800", LineEnding.LF, 1000L))
        assertTrue(result is SaveOutcome.Failure)
        assertEquals(original, repository.open(uri))
    }

    @Test
    fun saveDetectsExternalModificationBeforeWriting() = runBlocking {
        val original = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        val expected = 1000L
        setReportedLastModified(1100L)

        val outcome = repository.save(
            uri,
            SaveRequest(
                text = "replacement",
                lineEnding = LineEnding.LF,
                expectedLastModified = expected,
            ),
        )

        assertTrue(outcome is SaveOutcome.Conflict)
        val afterConflict = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        assertTrue(original.contentEquals(afterConflict))
    }

    @Test
    fun saveDetectsChangedContentWhenTimestampIsUnchanged() = runBlocking {
        val opened = repository.open(uri)
        context.contentResolver.openOutputStream(uri, "wt")!!.use { output ->
            output.write("外部内容".toByteArray(Charsets.UTF_8))
        }
        setReportedLastModified(1000L)

        val outcome = repository.save(
            uri,
            SaveRequest(
                text = "编辑器内容",
                lineEnding = LineEnding.LF,
                expectedLastModified = 1000L,
                expectedContentHash = opened.contentHash,
            ),
        )

        assertTrue(outcome is SaveOutcome.Conflict)
        val preserved = context.contentResolver.openInputStream(uri)!!.use {
            it.readBytes().toString(Charsets.UTF_8)
        }
        assertEquals("外部内容", preserved)
    }

    @Test
    fun writeFailureReturnsFailureWithoutChangingContent() = runBlocking {
        val opened = repository.open(uri)
        val original = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        setWriteFailure(true)

        val outcome = repository.save(
            uri,
            SaveRequest(
                text = "不应写入",
                lineEnding = LineEnding.LF,
                expectedLastModified = 1000L,
                expectedContentHash = opened.contentHash,
            ),
        )

        assertTrue(outcome is SaveOutcome.Failure)
        val afterFailure = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        assertTrue(original.contentEquals(afterFailure))
    }

    @Test
    fun openingDeletedDocumentFails() = runBlocking {
        context.contentResolver.delete(uri, null, null)

        val result = runCatching { repository.open(uri) }

        assertTrue(result.isFailure)
    }

    @Test
    fun malformedExternalReplacementIsNotOverwritten() = runBlocking {
        val opened = repository.open(uri)
        val invalid = byteArrayOf(0xC3.toByte(), 0x28)
        context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(invalid) }
        val error = runCatching { repository.open(uri) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("UTF-8"))
        val result = repository.save(uri, SaveRequest("mine", LineEnding.LF, 1000L, opened.contentHash))
        assertTrue(result is SaveOutcome.Failure)
        val preserved = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        assertTrue(invalid.contentEquals(preserved))
    }

    private fun setReportedLastModified(value: Long) {
        context.contentResolver.call(
            uri,
            TestDocumentProvider.METHOD_SET_LAST_MODIFIED,
            value.toString(),
            null,
        )
    }

    private fun setWriteFailure(value: Boolean) {
        context.contentResolver.call(
            uri,
            TestDocumentProvider.METHOD_SET_WRITE_FAILURE,
            value.toString(),
            null,
        )
    }
}

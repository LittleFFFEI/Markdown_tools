package com.example.markdowneditor.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.markdowneditor.model.DraftSnapshot
import com.example.markdowneditor.model.LineEnding
import com.example.markdowneditor.model.PreviewMode
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidDraftRepositoryTest {
    private lateinit var repository: AndroidDraftRepository

    @Before
    fun setUp() = runBlocking {
        repository = AndroidDraftRepository(ApplicationProvider.getApplicationContext())
        repository.discard()
    }

    @After
    fun tearDown() = runBlocking {
        repository.discard()
    }

    @Test
    fun draftRoundTripsAtomically() = runBlocking {
        val expected = DraftSnapshot(
            text = "# 草稿\n\n\$x\$",
            documentUri = "content://test/demo.md",
            displayName = "demo.md",
            lineEnding = LineEnding.CRLF,
            savedContentHash = "abc",
            updatedAt = 1234L,
            selectionStart = 2,
            selectionEnd = 4,
            previewMode = PreviewMode.SPLIT,
        )

        repository.save(expected)

        assertEquals(expected, repository.load())
    }

    @Test
    fun legacyDraftClampsSelectionAndRoundTripsLargeUnicodeText() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.filesDir, "drafts/current.json")
        file.parentFile!!.mkdirs()
        file.writeText("""{"version":1,"text":"旧稿","selectionStart":-1,"selectionEnd":999}""")
        val legacy = checkNotNull(repository.load())
        assertEquals(0, legacy.selectionStart)
        assertEquals(2, legacy.selectionEnd)
        assertEquals(PreviewMode.EDITOR, legacy.previewMode)
        val body = "甲😀\t\\\"<公式>&\u2028\n".repeat(65_536)
        val updated = legacy.copy(text = body, selectionStart = body.length, selectionEnd = body.length)
        repository.save(updated)
        assertEquals(updated, repository.load())
    }

    @Test
    fun corruptedDraftIsReportedAndRetainedWhenWritingANewOne() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "drafts").apply { mkdirs() }
        val current = File(directory, "current.json")
        current.writeText("{broken")
        val prior = directory.listFiles().orEmpty().toSet()
        assertTrue(runCatching { repository.load() }.isFailure)
        assertEquals("{broken", current.readText())
        val next = DraftSnapshot("下一稿", null, "新文档.md", LineEnding.LF, "", 2L, 0, 0, PreviewMode.EDITOR)
        repository.save(next)
        val backup = directory.listFiles().orEmpty().single {
            it !in prior && it.name.startsWith("unreadable-")
        }
        try {
            assertEquals("{broken", backup.readText())
            assertEquals(next, repository.load())
        } finally {
            backup.delete()
        }
    }

    @Test
    fun discardRemovesDraft() = runBlocking {
        repository.save(
            DraftSnapshot(
                text = "text",
                documentUri = null,
                displayName = "Untitled.md",
                lineEnding = LineEnding.LF,
                savedContentHash = "",
                updatedAt = 1L,
                selectionStart = 0,
                selectionEnd = 0,
                previewMode = PreviewMode.EDITOR,
            ),
        )

        repository.discard()

        assertNull(repository.load())
    }
}

package com.example.markdowneditor.data.library

import com.example.markdowneditor.model.RecentDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LibraryPoliciesTest {
    @Test
    fun namePolicyTrimsNamesAndRejectsPathSegments() {
        assertEquals("研究笔记", LibraryNamePolicy.requireValidName("  研究笔记  "))

        listOf("", "   ", ".", "..", "a/b", "a\\b", "a\u0000b").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                LibraryNamePolicy.requireValidName(invalid)
            }
        }
    }

    @Test
    fun restoredNamePreservesExtensionAndAvoidsCaseInsensitiveConflicts() {
        val result = LibraryNamePolicy.restoredName(
            originalName = "Proof.MD",
            existingNames = listOf("proof.md", "Proof（恢复 1）.MD"),
        )

        assertEquals("Proof（恢复 2）.MD", result)
    }

    @Test
    fun availableCopyNameUsesTheFirstUnusedSuffix() {
        val result = LibraryNamePolicy.availableCopyName(
            originalName = "notes.markdown",
            existingNames = listOf("notes.markdown", "notes (1).markdown"),
        )

        assertEquals("notes (2).markdown", result)
    }

    @Test
    fun recordingRecentDocumentDeduplicatesAndMovesItToTheFront() {
        val existing = listOf(
            recent("content://test/first", "First.md", 100),
            recent("content://test/second", "Old name.md", 200),
        )

        val updated = RecentDocumentPolicy.record(
            existing,
            recent("content://test/second", "New name.md", 300),
        )

        assertEquals(
            listOf("content://test/second", "content://test/first"),
            updated.map(RecentDocument::uri),
        )
        assertEquals("New name.md", updated.first().displayName)
    }

    @Test
    fun normalizedRecentDocumentsAreSortedDeduplicatedAndCapped() {
        val source = buildList {
            repeat(25) { index ->
                add(recent("content://test/$index", "$index.md", index.toLong()))
            }
            add(recent("content://test/24", "latest.md", 1000))
        }

        val normalized = RecentDocumentPolicy.normalize(source)

        assertEquals(RecentDocumentPolicy.MAX_RECENT_DOCUMENTS, normalized.size)
        assertEquals("content://test/24", normalized.first().uri)
        assertEquals("latest.md", normalized.first().displayName)
        assertEquals(normalized.size, normalized.map(RecentDocument::uri).toSet().size)
    }

    @Test
    fun recentPolicyRejectsAZeroLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            RecentDocumentPolicy.normalize(emptyList(), limit = 0)
        }
    }

    private fun recent(
        uri: String,
        name: String,
        openedAt: Long,
    ): RecentDocument = RecentDocument(
        uri = uri,
        displayName = name,
        lastOpenedAt = openedAt,
        workspaceTreeUri = "content://test/tree/root",
    )
}

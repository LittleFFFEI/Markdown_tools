package com.example.markdowneditor.data.library

import com.example.markdowneditor.model.RecentDocument
import java.util.Locale

object LibraryNamePolicy {
    fun requireValidName(rawName: String): String {
        val name = rawName.trim()
        require(name.isNotEmpty()) { "名称不能为空" }
        require(name != "." && name != "..") { "名称无效" }
        require(name.none { it == '/' || it == '\\' || it.isISOControl() }) {
            "请移除斜杠或控制字符"
        }
        return name
    }

    fun restoredName(originalName: String, existingNames: Collection<String>): String {
        val validName = requireValidName(originalName)
        if (!containsIgnoreCase(existingNames, validName)) return validName

        val (stem, extension) = splitExtension(validName)
        var index = 1
        while (true) {
            val candidate = "$stem（恢复 $index）$extension"
            if (!containsIgnoreCase(existingNames, candidate)) return candidate
            index++
        }
    }

    fun availableCopyName(originalName: String, existingNames: Collection<String>): String {
        val validName = requireValidName(originalName)
        if (!containsIgnoreCase(existingNames, validName)) return validName

        val (stem, extension) = splitExtension(validName)
        var index = 1
        while (true) {
            val candidate = "$stem ($index)$extension"
            if (!containsIgnoreCase(existingNames, candidate)) return candidate
            index++
        }
    }

    private fun containsIgnoreCase(names: Collection<String>, candidate: String): Boolean {
        val normalized = candidate.lowercase(Locale.ROOT)
        return names.any { it.lowercase(Locale.ROOT) == normalized }
    }

    private fun splitExtension(name: String): Pair<String, String> {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.lastIndex) {
            name to ""
        } else {
            name.substring(0, dot) to name.substring(dot)
        }
    }
}

object RecentDocumentPolicy {
    const val MAX_RECENT_DOCUMENTS = 20

    fun record(
        current: List<RecentDocument>,
        document: RecentDocument,
        limit: Int = MAX_RECENT_DOCUMENTS,
    ): List<RecentDocument> {
        require(limit > 0) { "最近文件数量上限必须大于零" }
        return buildList {
            add(document)
            current.asSequence()
                .filterNot { it.uri == document.uri }
                .sortedByDescending(RecentDocument::lastOpenedAt)
                .take(limit - 1)
                .forEach(::add)
        }
    }

    fun normalize(
        documents: List<RecentDocument>,
        limit: Int = MAX_RECENT_DOCUMENTS,
    ): List<RecentDocument> {
        require(limit > 0) { "最近文件数量上限必须大于零" }
        val seen = HashSet<String>()
        return documents.asSequence()
            .sortedByDescending(RecentDocument::lastOpenedAt)
            .filter { seen.add(it.uri) }
            .take(limit)
            .toList()
    }
}

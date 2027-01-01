package com.example.markdowneditor.editor

/** A contiguous edit with UTF-16 offsets. Keep both halves of a supplementary character together. */
internal data class TextChange(val start: Int, val oldEnd: Int, val newEnd: Int) {
    companion object {
        fun between(old: String, new: String): TextChange {
            var start = 0
            val limit = minOf(old.length, new.length)
            while (start < limit && old[start] == new[start]) start++
            var endA = old.length
            var endB = new.length
            while (endA > start && endB > start && old[endA - 1] == new[endB - 1]) {
                endA--
                endB--
            }
            // A shared high surrogate or low surrogate may belong to different code points.
            if (start > 0 && start < limit && new[start].isLowSurrogate() && new[start - 1].isHighSurrogate()) {
                start--
            }
            if (endB in 1 until new.length && new[endB].isLowSurrogate() && new[endB - 1].isHighSurrogate()) {
                endA++
                endB++
            }
            return TextChange(start, endA, endB)
        }
    }
}

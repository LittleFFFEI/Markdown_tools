package com.example.markdowneditor.data

import com.example.markdowneditor.model.DraftSnapshot

interface DraftRepository {
    suspend fun load(): DraftSnapshot?
    suspend fun save(snapshot: DraftSnapshot)
    suspend fun discard()
}

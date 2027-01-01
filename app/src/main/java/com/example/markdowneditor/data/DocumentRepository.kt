package com.example.markdowneditor.data

import android.net.Uri
import com.example.markdowneditor.model.DocumentSnapshot
import com.example.markdowneditor.model.SaveOutcome
import com.example.markdowneditor.model.SaveRequest

interface DocumentRepository {
    suspend fun open(uri: Uri): DocumentSnapshot
    suspend fun save(uri: Uri, request: SaveRequest): SaveOutcome
}

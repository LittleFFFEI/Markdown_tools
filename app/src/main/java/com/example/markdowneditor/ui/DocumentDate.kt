package com.example.markdowneditor.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val documentDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

internal fun formatDocumentDate(timestamp: Long): String =
    documentDate.format(Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()))

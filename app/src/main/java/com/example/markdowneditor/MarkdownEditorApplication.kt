package com.example.markdowneditor

import android.app.Application

class MarkdownEditorApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}

package com.example.markdowneditor.preview

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import com.example.markdowneditor.model.ThemeMode
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow

class PreviewHarnessActivity : ComponentActivity() {
    val markdown = mutableStateOf("")
    @Volatile
    var navigatedSourceLine: Float? = null
    val scrollAnchors = MutableSharedFlow<SourceScrollAnchor>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MarkdownPreview(
                markdown = markdown.value,
                themeMode = ThemeMode.LIGHT,
                fontSizeSp = 16,
                onExternalLink = {},
                scrollAnchors = scrollAnchors,
                onSourceNavigation = { navigatedSourceLine = it },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

package com.example.markdowneditor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable

// The dirty flag can enable a callback after the keyboard has registered its own.
// Leave Back to the IME until it is hidden, including Android's predictive gesture.
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScreenBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled && !WindowInsets.isImeVisible, onBack = onBack)
}

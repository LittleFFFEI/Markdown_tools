package com.example.markdowneditor.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.markdowneditor.model.ThemeMode

private val LightColors = lightColorScheme(
    primary = Color(0xFF116957),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDEFE9),
    onPrimaryContainer = Color(0xFF114F43),
    secondary = Color(0xFF485F58),
    secondaryContainer = Color(0xFFE8EFEB),
    onSecondaryContainer = Color(0xFF28423B),
    background = Color(0xFFFCFCFA),
    onBackground = Color(0xFF202724),
    surface = Color(0xFFFCFCFA),
    onSurface = Color(0xFF202724),
    surfaceVariant = Color(0xFFEFF2EF),
    onSurfaceVariant = Color(0xFF5B6662),
    outline = Color(0xFF78847F),
    outlineVariant = Color(0xFFDFE5E1),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6F7F4),
    surfaceContainer = Color(0xFFF1F4F1),
    surfaceContainerHigh = Color(0xFFF9FAF8),
    surfaceContainerHighest = Color(0xFFE6EBE7),
    inverseSurface = Color(0xFF273530),
    inverseOnSurface = Color(0xFFF3F8F5),
    inversePrimary = Color(0xFF97E1C9),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF84D5BB),
    onPrimary = Color(0xFF07382E),
    primaryContainer = Color(0xFF203F36),
    onPrimaryContainer = Color(0xFFAFEAD7),
    secondary = Color(0xFFB5C9C1),
    secondaryContainer = Color(0xFF2A3934),
    onSecondaryContainer = Color(0xFFDBEAE4),
    background = Color(0xFF161A19),
    onBackground = Color(0xFFE3E9E5),
    surface = Color(0xFF161A19),
    onSurface = Color(0xFFE3E9E5),
    surfaceVariant = Color(0xFF232A27),
    onSurfaceVariant = Color(0xFFA7B4AE),
    outline = Color(0xFF85968D),
    outlineVariant = Color(0xFF333D39),
    surfaceContainerLowest = Color(0xFF111513),
    surfaceContainerLow = Color(0xFF1C211F),
    surfaceContainer = Color(0xFF212825),
    surfaceContainerHigh = Color(0xFF262F2B),
    surfaceContainerHighest = Color(0xFF303A36),
    inverseSurface = Color(0xFFDDE8E2),
    inverseOnSurface = Color(0xFF19211D),
    inversePrimary = Color(0xFF14654F),
)

@Composable
fun MarkdownEditorTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colors = if (dark) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(view, dark) {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(
        colorScheme = colors,
        content = content,
    )
}

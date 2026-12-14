package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.model.ThemeMode

@Immutable
data class SyntaxColors(
    val editorBackground: Color,
    val gutterBackground: Color,
    val lineNumber: Color,
    val activeLineHighlight: Color,
    val breakpointColor: Color,
    val xmlTag: Color,
    val xmlAttribute: Color,
    val xmlValue: Color,
    val comment: Color,
    val smaliDirective: Color,
    val smaliOpcode: Color,
    val smaliRegister: Color,
    val smaliType: Color
)

private val DarkSyntaxColors = SyntaxColors(
    editorBackground = Color(0xFF0D131C),
    gutterBackground = Color(0xFF111A26),
    lineNumber = Color(0xFF5D728A),
    activeLineHighlight = Color(0xFF133342),
    breakpointColor = Color(0xFFFB7185),
    xmlTag = Color(0xFF22D3EE),
    xmlAttribute = Color(0xFFF59E0B),
    xmlValue = Color(0xFF34D399),
    comment = Color(0xFF64748B),
    smaliDirective = Color(0xFFC084FC),
    smaliOpcode = Color(0xFF38BDF8),
    smaliRegister = Color(0xFFFBBF24),
    smaliType = Color(0xFF34D399)
)

private val LightSyntaxColors = SyntaxColors(
    editorBackground = Color(0xFFF8FAFC),
    gutterBackground = Color(0xFFEEF3F8),
    lineNumber = Color(0xFF64748B),
    activeLineHighlight = Color(0xFFBAE6FD),
    breakpointColor = Color(0xFFE11D48),
    xmlTag = Color(0xFF0284C7),
    xmlAttribute = Color(0xFFB45309),
    xmlValue = Color(0xFF047857),
    comment = Color(0xFF64748B),
    smaliDirective = Color(0xFF7E22CE),
    smaliOpcode = Color(0xFF0369A1),
    smaliRegister = Color(0xFFB45309),
    smaliType = Color(0xFF047857)
)

val LocalSyntaxColors = staticCompositionLocalOf { DarkSyntaxColors }

private val RaizanDarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = DarkOnTertiaryContainer,
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkTextMuted,
    surfaceContainerHigh = DarkSurfaceHigh,
    outline = DarkOutline,
    error = DarkError,
    onError = DarkOnError
)

private val RaizanLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary,
    onTertiary = LightOnTertiary,
    tertiaryContainer = LightTertiaryContainer,
    onTertiaryContainer = LightOnTertiaryContainer,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextMuted,
    surfaceContainerHigh = LightSurfaceHigh,
    outline = LightOutline,
    error = LightError,
    onError = LightOnError
)

private val RaizanShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp)
)

@Composable
fun RaizanTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    val colorScheme = if (useDark) RaizanDarkColorScheme else RaizanLightColorScheme
    val syntaxColors = if (useDark) DarkSyntaxColors else LightSyntaxColors

    CompositionLocalProvider(LocalSyntaxColors provides syntaxColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = RaizanShapes,
            content = content
        )
    }
}

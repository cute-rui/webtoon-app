package moe.rui.webtoon.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightScheme = lightColorScheme(
    primary = Green,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCF7E7),
    onPrimaryContainer = Color(0xFF06301B),
    secondary = Color(0xFF3B6FE0),
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFECEFF3),
    onSurfaceVariant = Muted,
    error = Danger,
)

private val DarkScheme = darkColorScheme(
    primary = GreenDark,
    onPrimary = Color(0xFF03210F),
    primaryContainer = GreenContainer,
    onPrimaryContainer = Color(0xFFB8F5D2),
    secondary = Color(0xFF8FB2FF),
    background = Ink,
    onBackground = Color(0xFFE6ECF4),
    surface = InkSoft,
    onSurface = Color(0xFFE6ECF4),
    surfaceVariant = Color(0xFF1B2430),
    onSurfaceVariant = Color(0xFF9AA7B8),
    error = Color(0xFFFF8A8A),
)

/** `theme` 取值：system / light / dark（存在 Rust 侧的设置里） */
@Composable
fun WebtoonTheme(theme: String = "system", content: @Composable () -> Unit) {
    val dark = when (theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        typography = Typography(),
        content = content,
    )
}

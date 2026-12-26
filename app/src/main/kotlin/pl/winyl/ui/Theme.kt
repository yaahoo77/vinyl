package pl.winyl.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

internal object WinylColors {
    val Background = Color(0xFF121212)
    val Surface = Color(0xFF181818)
    val Active = Color(0xFF282828)
    val Text = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB3B3B3)

    /** Tylko stan "gra" i jedna główna akcja na ekranie. */
    val Green = Color(0xFF1ED760)
}

/** Kolor główny Materiala jest biały, żeby zielony nie trafił sam do kursora, suwaka i pól wyboru. */
private val colors = darkColorScheme(
    primary = WinylColors.Text,
    onPrimary = Color.Black,
    background = WinylColors.Background,
    onBackground = WinylColors.Text,
    surface = WinylColors.Background,
    onSurface = WinylColors.Text,
    surfaceVariant = WinylColors.Active,
    onSurfaceVariant = WinylColors.TextSecondary,
)

private fun textStyle(size: Int, lineHeight: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontSize = size.sp, lineHeight = lineHeight.sp, fontWeight = weight)

private val typography = Typography(
    headlineMedium = textStyle(28, 36, FontWeight.Bold),
    titleLarge = textStyle(20, 28, FontWeight.Bold),
    titleMedium = textStyle(16, 24, FontWeight.SemiBold),
    titleSmall = textStyle(14, 20, FontWeight.SemiBold),
    bodyLarge = textStyle(16, 24),
    bodyMedium = textStyle(14, 20),
    labelLarge = textStyle(16, 24, FontWeight.SemiBold),
    labelSmall = textStyle(12, 16),
)

@Composable
fun WinylTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography) {
        CompositionLocalProvider(LocalContentColor provides WinylColors.Text, content = content)
    }
}

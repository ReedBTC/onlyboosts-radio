package social.onlyboosts.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The website's tokens (onlyboosts-web assets/css/theme.css). A filled brand button uses
// --brand-dd, never --brand, for contrast with white text.
val Brand = Color(0xFF00AFF0)
val BrandDd = Color(0xFF0A6FA8)
val BrandDarkMode = Color(0xFF3CC0F5)

private val Light = lightColorScheme(
    primary = BrandDd,
    onPrimary = Color.White,
    secondary = Brand,
    background = Color(0xFFE2EEF7),
    onBackground = Color(0xFF0F2733),
    surface = Color.White,
    onSurface = Color(0xFF0F2733),
    surfaceVariant = Color(0xFFEFF5FA),
    onSurfaceVariant = Color(0xFF5A7488),
    secondaryContainer = Color(0x1F00AFF0),
    onSecondaryContainer = Color(0xFF0F2733),
)

private val Dark = darkColorScheme(
    primary = BrandDd,
    onPrimary = Color.White,
    secondary = BrandDarkMode,
    background = Color(0xFF111417),
    onBackground = Color(0xFFE4E8EC),
    surface = Color(0xFF15181C),
    onSurface = Color(0xFFE4E8EC),
    surfaceVariant = Color(0xFF1C2025),
    onSurfaceVariant = Color(0xFF939CA4),
    secondaryContainer = Color(0x2900AFF0),
    onSecondaryContainer = Color(0xFFE4E8EC),
)

@Composable
fun OnlyBoostsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

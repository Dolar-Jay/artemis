package dev.artemis.voice

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Named app spacing tokens; component geometry still comes from standard Material controls. */
internal object Space {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val section = 32.dp
    val touch = 48.dp
}

@Composable
internal fun ArtemisTheme(dynamic: Boolean = false, dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    val palette = if (dark) BrandPalette.dark else BrandPalette.light
    fun c(role: String) = Color(palette.getValue(role))
    // These stable role names are from the existing Material 3 API baseline, not newer Expressive APIs.
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val branded = base.copy(
        primary = c("primary"), onPrimary = c("onPrimary"), primaryContainer = c("primaryContainer"), onPrimaryContainer = c("onPrimaryContainer"),
        secondary = c("secondary"), onSecondary = c("onSecondary"), secondaryContainer = c("secondaryContainer"), onSecondaryContainer = c("onSecondaryContainer"),
        tertiary = c("tertiary"), onTertiary = c("onTertiary"), tertiaryContainer = c("tertiaryContainer"), onTertiaryContainer = c("onTertiaryContainer"),
        error = c("error"), onError = c("onError"), errorContainer = c("errorContainer"), onErrorContainer = c("onErrorContainer"),
        background = c("background"), onBackground = c("onBackground"), surface = c("surface"), onSurface = c("onSurface"),
        surfaceVariant = c("surfaceVariant"), onSurfaceVariant = c("onSurfaceVariant"), outline = c("outline"), outlineVariant = c("outlineVariant"),
        inverseSurface = c("inverseSurface"), inverseOnSurface = c("inverseOnSurface"), inversePrimary = c("inversePrimary"), scrim = c("scrim"),
        surfaceTint = c("primary"), surfaceBright = c("surfaceBright"), surfaceDim = c("surfaceDim"),
        surfaceContainerLowest = c("surfaceContainerLowest"), surfaceContainerLow = c("surfaceContainerLow"),
        surfaceContainer = c("surfaceContainer"), surfaceContainerHigh = c("surfaceContainerHigh"), surfaceContainerHighest = c("surfaceContainerHighest"),
    )
    val scheme = if (dynamic) { if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context) } else branded
    // System sans-serif retains OS font fallback for Indic/RTL text; sizes remain scaled sp values.
    val defaults = Typography()
    MaterialTheme(colorScheme = scheme, typography = defaults.copy(
        headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 32.sp, lineHeight = 40.sp),
        headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 36.sp),
        titleLarge = defaults.titleLarge.copy(fontWeight = FontWeight.Medium),
        bodyLarge = defaults.bodyLarge.copy(lineHeight = 26.sp),
    ), shapes = Shapes(extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp),
        large = RoundedCornerShape(28.dp), extraLarge = RoundedCornerShape(32.dp)), content = content)
}

package dev.artemis.voice

/** Content-driven layout and validation rules, shared by Compose and executable JVM checks. */
enum class NavigationStyle { BAR, RAIL, MENU }
data class UiLayout(val navigation: NavigationStyle, val twoPanes: Boolean, val gutter: Int)
object UiPolicy {
    fun layout(width: Float, height: Float, fontScale: Float): UiLayout {
        require(width > 0 && height > 0 && fontScale > 0)
        val navigation = when {
            width < 360 || height < 400 || fontScale >= 1.6f -> NavigationStyle.MENU
            width >= 600 && height >= 480 -> NavigationStyle.RAIL
            else -> NavigationStyle.BAR
        }
        val gutter = if (width >= 600) 32 else 20
        val content = width - gutter * 2 - if (navigation == NavigationStyle.RAIL) 96 else 0
        return UiLayout(navigation, content >= 760 * fontScale.coerceAtLeast(1f) && height >= 480, gutter)
    }
    fun validModel(value: String, provider: String, optional: Boolean = false): Boolean {
        val text = value.trim()
        if (optional && text.isEmpty()) return true
        val pattern = if (provider == "GEMINI") "[A-Za-z0-9._-]{1,120}" else "[A-Za-z0-9._:/-]{1,120}"
        return Regex(pattern).matches(text)
    }
    fun validOutputBudget(value: String): Boolean = value.toIntOrNull()?.let { it in 256..65536 } == true
    fun validBudget(value: String): Boolean = value.toIntOrNull()?.let { it >= 0 } == true
    fun matchesApp(label: String, packageName: String, query: String): Boolean {
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return terms.all { label.contains(it, ignoreCase = true) || packageName.contains(it, ignoreCase = true) }
    }
}

/** App-owned color tokens, not fabricated Material API names. All roles map in ArtemisTheme. */
object BrandPalette {
    val light = mapOf(
        "primary" to 0xFF4355A2, "onPrimary" to 0xFFFFFFFF,
        "primaryContainer" to 0xFFDFE0FF, "onPrimaryContainer" to 0xFF001257,
        "secondary" to 0xFF585D72, "onSecondary" to 0xFFFFFFFF,
        "secondaryContainer" to 0xFFDCE1F9, "onSecondaryContainer" to 0xFF151B2C,
        "tertiary" to 0xFF76546D, "onTertiary" to 0xFFFFFFFF,
        "tertiaryContainer" to 0xFFFFD7F0, "onTertiaryContainer" to 0xFF2D1227,
        "error" to 0xFFBA1A1A, "onError" to 0xFFFFFFFF,
        "errorContainer" to 0xFFFFDAD6, "onErrorContainer" to 0xFF410002,
        "background" to 0xFFFBF8FF, "onBackground" to 0xFF1B1B23,
        "surface" to 0xFFFBF8FF, "onSurface" to 0xFF1B1B23,
        "surfaceVariant" to 0xFFE3E1EC, "onSurfaceVariant" to 0xFF46464F,
        "outline" to 0xFF767680, "outlineVariant" to 0xFFC7C5D0,
        "inverseSurface" to 0xFF303038, "inverseOnSurface" to 0xFFF2F0FA,
        "inversePrimary" to 0xFFBAC3FF, "scrim" to 0xFF000000,
        "surfaceBright" to 0xFFFBF8FF, "surfaceDim" to 0xFFDBD9E3,
        "surfaceContainerLowest" to 0xFFFFFFFF, "surfaceContainerLow" to 0xFFF5F2FC,
        "surfaceContainer" to 0xFFEFECF6, "surfaceContainerHigh" to 0xFFE9E7F0,
        "surfaceContainerHighest" to 0xFFE4E1EB,
    )
    val dark = mapOf(
        "primary" to 0xFFBAC3FF, "onPrimary" to 0xFF11246F,
        "primaryContainer" to 0xFF2A3C88, "onPrimaryContainer" to 0xFFDFE0FF,
        "secondary" to 0xFFC0C5DD, "onSecondary" to 0xFF2A3042,
        "secondaryContainer" to 0xFF404659, "onSecondaryContainer" to 0xFFDCE1F9,
        "tertiary" to 0xFFE5BAD5, "onTertiary" to 0xFF45263D,
        "tertiaryContainer" to 0xFF5D3C54, "onTertiaryContainer" to 0xFFFFD7F0,
        "error" to 0xFFFFB4AB, "onError" to 0xFF690005,
        "errorContainer" to 0xFF93000A, "onErrorContainer" to 0xFFFFDAD6,
        "background" to 0xFF13131B, "onBackground" to 0xFFE4E1EB,
        "surface" to 0xFF13131B, "onSurface" to 0xFFE4E1EB,
        "surfaceVariant" to 0xFF46464F, "onSurfaceVariant" to 0xFFC7C5D0,
        "outline" to 0xFF90909B, "outlineVariant" to 0xFF46464F,
        "inverseSurface" to 0xFFE4E1EB, "inverseOnSurface" to 0xFF303038,
        "inversePrimary" to 0xFF4355A2, "scrim" to 0xFF000000,
        "surfaceBright" to 0xFF393941, "surfaceDim" to 0xFF13131B,
        "surfaceContainerLowest" to 0xFF0E0E15, "surfaceContainerLow" to 0xFF1B1B23,
        "surfaceContainer" to 0xFF1F1F27, "surfaceContainerHigh" to 0xFF292931,
        "surfaceContainerHighest" to 0xFF34343C,
    )
}

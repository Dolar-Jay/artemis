package dev.artemis.voice

import kotlin.math.pow

/** Real presentation policy/token checks. Not a screenshot, TalkBack or Compose runtime audit. */
object UiContractChecks {
    fun runAll(): Int {
        var passed = 0
        fun test(name: String, body: () -> Unit) { body(); passed++; println("PASS UI $name") }
        test("compact navigation does not squeeze four labels into very narrow or large-text windows") {
            check(UiPolicy.layout(320f, 800f, 1f).navigation == NavigationStyle.MENU)
            check(UiPolicy.layout(412f, 800f, 2f).navigation == NavigationStyle.MENU)
            check(UiPolicy.layout(412f, 800f, 1f).navigation == NavigationStyle.BAR)
        }
        test("rail requires useful width and height, landscape can recover content space") {
            check(UiPolicy.layout(600f, 800f, 1f).navigation == NavigationStyle.RAIL)
            check(UiPolicy.layout(900f, 360f, 1f).navigation == NavigationStyle.MENU)
            check(!UiPolicy.layout(840f, 800f, 1f).twoPanes)
            check(UiPolicy.layout(1000f, 800f, 1f).twoPanes)
            check(!UiPolicy.layout(1000f, 800f, 1.5f).twoPanes)
        }
        test("model validation matches configured provider constraints without erasing entered text") {
            check(UiPolicy.validModel(" gpt-4o-mini ", "OPENAI"))
            check(UiPolicy.validModel("gemini-2.5-flash", "GEMINI"))
            check(!UiPolicy.validModel("https://anything", "GEMINI"))
            check(!UiPolicy.validModel("model with spaces", "OPENAI"))
            check(!UiPolicy.validModel("", "OPENAI"))
            check(UiPolicy.validModel("", "OPENAI", optional = true))
        }
        test("budget validation makes zero unlimited explicit and rejects fractions and overflow") {
            check(UiPolicy.validBudget("0") && UiPolicy.validBudget("300"))
            check(!UiPolicy.validBudget("-1") && !UiPolicy.validBudget("2.5") && !UiPolicy.validBudget("999999999999"))
        }
        test("app search is multi-term and matches labels or identifiers case-insensitively") {
            check(UiPolicy.matchesApp("Android Settings", "com.android.settings", "ANDROID setting"))
            check(UiPolicy.matchesApp("Settings", "com.android.settings", "com.android"))
            check(!UiPolicy.matchesApp("Settings", "com.android.settings", "camera"))
            check(UiPolicy.matchesApp("Settings", "com.android.settings", "  "))
        }
        test("brand palettes explicitly define the same semantic roles") {
            check(BrandPalette.light.keys == BrandPalette.dark.keys)
            check(BrandPalette.light.size == 35)
        }
        test("all branded text role pairings meet 4.5 to 1 without runtime alpha") {
            val pairs = listOf("onPrimary" to "primary", "onPrimaryContainer" to "primaryContainer",
                "onSecondary" to "secondary", "onSecondaryContainer" to "secondaryContainer",
                "onTertiary" to "tertiary", "onTertiaryContainer" to "tertiaryContainer",
                "onError" to "error", "onErrorContainer" to "errorContainer",
                "onBackground" to "background", "onSurface" to "surface", "onSurfaceVariant" to "surfaceVariant",
                "inverseOnSurface" to "inverseSurface", "inversePrimary" to "inverseSurface") +
                listOf("surfaceContainerLowest", "surfaceContainerLow", "surfaceContainer", "surfaceContainerHigh", "surfaceContainerHighest").flatMap {
                    listOf("onSurface" to it, "onSurfaceVariant" to it)
                }
            for (palette in listOf(BrandPalette.light, BrandPalette.dark)) for ((foreground, background) in pairs) {
                val ratio = contrast(palette.getValue(foreground), palette.getValue(background))
                check(ratio >= 4.5) { "$foreground/$background contrast is $ratio" }
            }
        }
        test("branded button outlines contrast against surfaces by at least 3 to 1") {
            for (palette in listOf(BrandPalette.light, BrandPalette.dark)) {
                for (surface in listOf("surface", "surfaceContainerLow", "surfaceContainerHigh")) {
                    check(contrast(palette.getValue("outline"), palette.getValue(surface)) >= 3.0)
                }
            }
        }
        return passed
    }
    private fun contrast(a: Long, b: Long): Double {
        fun luminance(color: Long): Double {
            fun channel(shift: Int): Double {
                val value = ((color shr shift) and 255) / 255.0
                return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }
        val first = luminance(a); val second = luminance(b)
        return (maxOf(first, second) + 0.05) / (minOf(first, second) + 0.05)
    }
}
fun main() { println("${UiContractChecks.runAll()} presentation policy/token checks passed.") }

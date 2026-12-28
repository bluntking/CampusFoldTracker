package com.campusfold.tracker.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class SeedColorPreset(
    val id: String,
    val name: String,
    val hex: String
)

const val DEFAULT_SEED_COLOR_HEX = "#10B981"

val SEED_COLOR_PRESETS: List<SeedColorPreset> = listOf(
    SeedColorPreset(id = "emerald", name = "Emerald", hex = "#10B981"),
    SeedColorPreset(id = "teal", name = "Teal", hex = "#06B6D4"),
    SeedColorPreset(id = "ocean", name = "Ocean", hex = "#2563EB"),
    SeedColorPreset(id = "amber", name = "Amber", hex = "#D97706"),
    SeedColorPreset(id = "coral", name = "Coral", hex = "#E05A47"),
    SeedColorPreset(id = "olive", name = "Olive", hex = "#658354"),
    SeedColorPreset(id = "rose", name = "Rose", hex = "#C84B6B"),
    SeedColorPreset(id = "slate", name = "Slate", hex = "#4E6B8A")
)

data class CampusFoldSemanticColors(
    val isDark: Boolean,
    val surfaceLowest: Color,
    val surfaceLow: Color,
    val surfaceContainer: Color,
    val surfaceHigh: Color,
    val surfaceHighest: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val outlineVariant: Color,
    val income: Color,
    val incomeContainer: Color,
    val onIncomeContainer: Color,
    val expense: Color,
    val expenseContainer: Color,
    val onExpenseContainer: Color,
    val warn: Color,
    val warnContainer: Color,
    val onWarnContainer: Color,
    val transfer: Color,
    val transferContainer: Color,
    val onTransferContainer: Color,
    val ccBill: Color,
    val ccBillContainer: Color,
    val onCcBillContainer: Color
)

val LocalCampusFoldColors = compositionLocalOf<CampusFoldSemanticColors> {
    buildSemanticColors(DarkColorScheme, isDark = true)
}

val CampusFoldColors: CampusFoldSemanticColors
    @Composable get() = LocalCampusFoldColors.current

private data class HslColor(val h: Double, val s: Double, val l: Double)

private val DEFAULT_SEED_COLOR = Color(0xFF10B981)
private val HEX_6_REGEX = Regex("""^[0-9A-F]{6}$""")
private val HEX_3_REGEX = Regex("""^[0-9A-F]{3}$""")
private val HEX_8_REGEX = Regex("""^[0-9A-F]{8}$""")

/**
 * Pure-Kotlin hex color parser (JVM unit-test safe, no `android.graphics.Color`).
 * Supports `#RGB`, `#RRGGBB`, and `#AARRGGBB`; falls back to Emerald `#10B981`.
 */
fun parseHexColor(hex: String): Color {
    val clean = hex.trim().removePrefix("#").uppercase(Locale.ROOT)
    val normalized = when {
        HEX_3_REGEX.matches(clean) -> buildString(8) {
            append("FF")
            for (ch in clean) {
                append(ch)
                append(ch)
            }
        }
        HEX_6_REGEX.matches(clean) -> "FF$clean"
        HEX_8_REGEX.matches(clean) -> clean
        else -> return DEFAULT_SEED_COLOR
    }
    return try {
        val argb = normalized.toLong(16)
        Color(
            red = ((argb shr 16) and 0xFF).toInt() / 255f,
            green = ((argb shr 8) and 0xFF).toInt() / 255f,
            blue = (argb and 0xFF).toInt() / 255f,
            alpha = ((argb shr 24) and 0xFF).toInt() / 255f
        )
    } catch (_: Exception) {
        DEFAULT_SEED_COLOR
    }
}

/**
 * Generates a full Material 3 tonal [ColorScheme] from a seed hex color using
 * the CampusFold HSL tonal role algorithm, mathematically adjusted so foreground/background
 * pairs satisfy WCAG AA (>= 4.5:1) contrast across all seed presets in both Light and Dark modes.
 */
fun buildTonalColorScheme(seedHex: String, isDark: Boolean): ColorScheme {
    val seedColor = parseHexColor(seedHex)
    val (h, s, _) = colorToHsl(seedColor)

    val pS = s.coerceIn(38.0, 82.0)
    val secS = (pS * 0.36).coerceIn(12.0, 28.0)
    val terH = (h + 48.0) % 360.0
    val terS = (pS * 0.60).coerceIn(22.0, 48.0)
    val neuS = (pS * 0.14).coerceIn(5.0, 14.0)

    return if (!isDark) {
        val bg = hslToColor(h, neuS, 97.0)
        val surfaceLowest = Color(0xFFFFFFFF)
        val surfaceLow = hslToColor(h, neuS, 94.0)
        val surfaceContainer = hslToColor(h, neuS, 91.0)
        val surfaceHigh = hslToColor(h, neuS, 87.0)
        val surfaceHighest = hslToColor(h, neuS, 82.0)
        val onSurface = hslToColor(h, neuS, 11.0)
        val onSurfaceVariant = ensureContrastDarker(h, neuS + 4.0, 30.0, surfaceHighest, 4.8)
        val outline = ensureContrastDarker(h, neuS + 4.0, 40.0, surfaceHighest, 3.1)
        val outlineVariant = hslToColor(h, neuS + 4.0, 78.0)

        val onPrimary = Color(0xFFFFFFFF)
        val primaryInitial = ensureContrastDarker(h, pS, 32.0, surfaceHighest, 4.6)
        val primary = if (contrastRatio(primaryInitial, onPrimary) >= 4.8) {
            primaryInitial
        } else {
            ensureContrastDarker(h, pS, colorToHsl(primaryInitial).l, onPrimary, 4.8)
        }
        val primaryContainer = hslToColor(h, min(72.0, pS), 88.0)
        val onPrimaryContainer = ensureContrastDarker(h, pS, 14.0, primaryContainer, 4.8)

        val onSecondary = Color(0xFFFFFFFF)
        val secondary = ensureContrastDarker(h, secS + 6.0, 34.0, surfaceHighest, 4.6).let {
            if (contrastRatio(it, onSecondary) >= 4.8) it else ensureContrastDarker(h, secS + 6.0, colorToHsl(it).l, onSecondary, 4.8)
        }
        val secondaryContainer = hslToColor(h, secS, 88.0)
        val onSecondaryContainer = ensureContrastDarker(h, secS + 6.0, 16.0, secondaryContainer, 4.8)

        val onTertiary = Color(0xFFFFFFFF)
        val tertiary = ensureContrastDarker(terH, terS, 34.0, surfaceHighest, 4.6).let {
            if (contrastRatio(it, onTertiary) >= 4.8) it else ensureContrastDarker(terH, terS, colorToHsl(it).l, onTertiary, 4.8)
        }
        val tertiaryContainer = hslToColor(terH, terS, 88.0)
        val onTertiaryContainer = ensureContrastDarker(terH, terS, 15.0, tertiaryContainer, 4.8)

        val error = ensureContrastAgainstSurface(Color(0xFFB3261E), surfaceHighest, isDark = false, minRatio = 4.6)
        val onError = Color(0xFFFFFFFF)
        val errorContainer = Color(0xFFFFDAD6)
        val onErrorContainer = Color(0xFF410002)

        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            error = error,
            onError = onError,
            errorContainer = errorContainer,
            onErrorContainer = onErrorContainer,
            background = bg,
            onBackground = onSurface,
            surface = bg,
            onSurface = onSurface,
            surfaceVariant = surfaceHigh,
            onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLowest = surfaceLowest,
            surfaceContainerLow = surfaceLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceHigh,
            surfaceContainerHighest = surfaceHighest,
            outline = outline,
            outlineVariant = outlineVariant,
            inverseSurface = hslToColor(h, neuS, 18.0),
            inverseOnSurface = hslToColor(h, neuS, 94.0),
            inversePrimary = hslToColor(h, min(78.0, pS), 72.0),
            surfaceTint = primary,
            scrim = Color(0xFF000000)
        )
    } else {
        val bg = hslToColor(h, neuS, 7.0)
        val surfaceLowest = hslToColor(h, neuS, 5.0)
        val surfaceLow = hslToColor(h, neuS, 10.0)
        val surfaceContainer = hslToColor(h, neuS, 13.0)
        val surfaceHigh = hslToColor(h, neuS, 15.0)
        val surfaceHighest = hslToColor(h, neuS, 20.0)
        val onSurface = hslToColor(h, 8.0, 92.0)
        val onSurfaceVariant = ensureContrastLighter(h, neuS + 2.0, 74.0, surfaceHighest, 4.8)
        val outline = hslToColor(h, neuS + 2.0, 56.0)
        val outlineVariant = hslToColor(h, neuS + 2.0, 26.0)

        val onPrimary = hslToColor(h, pS, 14.0)
        val primaryInitial = ensureContrastLighter(h, min(78.0, pS), 72.0, surfaceHighest, 4.6)
        val primary = if (contrastRatio(primaryInitial, onPrimary) >= 4.8) {
            primaryInitial
        } else {
            ensureContrastLighter(h, min(78.0, pS), colorToHsl(primaryInitial).l, onPrimary, 4.8)
        }
        val primaryContainer = hslToColor(h, min(72.0, pS), 22.0)
        val onPrimaryContainer = ensureContrastLighter(h, min(75.0, pS), 86.0, primaryContainer, 4.8)

        val onSecondary = hslToColor(h, secS + 6.0, 14.0)
        val secondary = ensureContrastLighter(h, secS + 4.0, 74.0, surfaceHighest, 4.6).let {
            if (contrastRatio(it, onSecondary) >= 4.8) it else ensureContrastLighter(h, secS + 4.0, colorToHsl(it).l, onSecondary, 4.8)
        }
        val secondaryContainer = hslToColor(h, secS + 4.0, 24.0)
        val onSecondaryContainer = ensureContrastLighter(h, secS, 86.0, secondaryContainer, 4.8)

        val onTertiary = hslToColor(terH, terS, 14.0)
        val tertiary = ensureContrastLighter(terH, terS, 74.0, surfaceHighest, 4.6).let {
            if (contrastRatio(it, onTertiary) >= 4.8) it else ensureContrastLighter(terH, terS, colorToHsl(it).l, onTertiary, 4.8)
        }
        val tertiaryContainer = hslToColor(terH, terS, 23.0)
        val onTertiaryContainer = ensureContrastLighter(terH, terS, 87.0, tertiaryContainer, 4.8)

        val error = Color(0xFFFFB4AB)
        val onError = Color(0xFF690005)
        val errorContainer = Color(0xFF4D1A1C)
        val onErrorContainer = Color(0xFFFFDAD6)

        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            error = error,
            onError = onError,
            errorContainer = errorContainer,
            onErrorContainer = onErrorContainer,
            background = bg,
            onBackground = onSurface,
            surface = bg,
            onSurface = onSurface,
            surfaceVariant = surfaceHigh,
            onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLowest = surfaceLowest,
            surfaceContainerLow = surfaceLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceHigh,
            surfaceContainerHighest = surfaceHighest,
            outline = outline,
            outlineVariant = outlineVariant,
            inverseSurface = hslToColor(h, neuS, 90.0),
            inverseOnSurface = hslToColor(h, neuS, 14.0),
            inversePrimary = hslToColor(h, pS, 32.0),
            surfaceTint = primary,
            scrim = Color(0xFF000000)
        )
    }
}

/**
 * Derives CampusFold semantic finance colors from an active Material 3 [ColorScheme]
 * (works equally well for wallpaper dynamic colors and generated seed tonal schemes).
 */
fun buildSemanticColors(colorScheme: ColorScheme, isDark: Boolean): CampusFoldSemanticColors {
    val candidateSurfaces = listOf(
        colorScheme.background,
        colorScheme.surface,
        colorScheme.surfaceContainerLowest,
        colorScheme.surfaceContainerLow,
        colorScheme.surfaceContainer,
        colorScheme.surfaceContainerHigh,
        colorScheme.surfaceContainerHighest
    )
    val worstSurface = if (isDark) {
        candidateSurfaces.maxByOrNull { relativeLuminance(it) } ?: colorScheme.surfaceContainerHighest
    } else {
        candidateSurfaces.minByOrNull { relativeLuminance(it) } ?: colorScheme.surfaceContainerHighest
    }
    val (variantH, variantS, variantL) = colorToHsl(colorScheme.onSurfaceVariant)

    return if (isDark) {
        val textMuted = ensureContrastLighter(
            variantH,
            min(variantS, 18.0),
            max(54.0, variantL - 14.0),
            worstSurface,
            4.6
        )
        CampusFoldSemanticColors(
            isDark = true,
            surfaceLowest = colorScheme.surfaceContainerLowest,
            surfaceLow = colorScheme.surfaceContainerLow,
            surfaceContainer = colorScheme.surfaceContainer,
            surfaceHigh = colorScheme.surfaceContainerHigh,
            surfaceHighest = colorScheme.surfaceContainerHighest,
            textPrimary = colorScheme.onSurface,
            textSecondary = colorScheme.onSurfaceVariant,
            textMuted = textMuted,
            outlineVariant = colorScheme.outlineVariant,
            income = ensureContrastAgainstSurface(Color(0xFF7AD6A6), worstSurface, isDark = true, minRatio = 4.6),
            incomeContainer = Color(0xFF123828),
            onIncomeContainer = Color(0xFF9FF2C5),
            expense = ensureContrastAgainstSurface(Color(0xFFFFB4AB), worstSurface, isDark = true, minRatio = 4.6),
            expenseContainer = Color(0xFF4D1A1C),
            onExpenseContainer = Color(0xFFFFDAD6),
            warn = ensureContrastAgainstSurface(Color(0xFFF3C873), worstSurface, isDark = true, minRatio = 4.6),
            warnContainer = Color(0xFF3E2D0B),
            onWarnContainer = Color(0xFFFFE5AE),
            transfer = ensureContrastAgainstSurface(Color(0xFF6ED5E6), worstSurface, isDark = true, minRatio = 4.6),
            transferContainer = Color(0xFF0E343B),
            onTransferContainer = Color(0xFFA7EEFA),
            ccBill = ensureContrastAgainstSurface(Color(0xFF8FC4FF), worstSurface, isDark = true, minRatio = 4.6),
            ccBillContainer = Color(0xFF142F4E),
            onCcBillContainer = Color(0xFFCDE4FF)
        )
    } else {
        val textMuted = ensureContrastDarker(
            variantH,
            min(variantS, 18.0),
            min(42.0, variantL + 8.0),
            worstSurface,
            4.6
        )
        CampusFoldSemanticColors(
            isDark = false,
            surfaceLowest = colorScheme.surfaceContainerLowest,
            surfaceLow = colorScheme.surfaceContainerLow,
            surfaceContainer = colorScheme.surfaceContainer,
            surfaceHigh = colorScheme.surfaceContainerHigh,
            surfaceHighest = colorScheme.surfaceContainerHighest,
            textPrimary = colorScheme.onSurface,
            textSecondary = colorScheme.onSurfaceVariant,
            textMuted = textMuted,
            outlineVariant = colorScheme.outlineVariant,
            income = ensureContrastAgainstSurface(Color(0xFF0F6B46), worstSurface, isDark = false, minRatio = 4.6),
            incomeContainer = Color(0xFFCDEFD9),
            onIncomeContainer = Color(0xFF002112),
            expense = ensureContrastAgainstSurface(Color(0xFFB3261E), worstSurface, isDark = false, minRatio = 4.6),
            expenseContainer = Color(0xFFFFDAD6),
            onExpenseContainer = Color(0xFF410002),
            warn = ensureContrastAgainstSurface(Color(0xFF8A5000), worstSurface, isDark = false, minRatio = 4.6),
            warnContainer = Color(0xFFFFE6B8),
            onWarnContainer = Color(0xFF2B1700),
            transfer = ensureContrastAgainstSurface(Color(0xFF006170), worstSurface, isDark = false, minRatio = 4.6),
            transferContainer = Color(0xFFC4EEF5),
            onTransferContainer = Color(0xFF001F25),
            ccBill = ensureContrastAgainstSurface(Color(0xFF1A5699), worstSurface, isDark = false, minRatio = 4.6),
            ccBillContainer = Color(0xFFD3E4FF),
            onCcBillContainer = Color(0xFF001B3E)
        )
    }
}

private fun ensureContrastAgainstSurface(
    foreground: Color,
    surface: Color,
    isDark: Boolean,
    minRatio: Double
): Color {
    if (contrastRatio(foreground, surface) >= minRatio) return foreground
    val (h, s, l) = colorToHsl(foreground)
    return if (isDark) {
        ensureContrastLighter(h, s, l, surface, minRatio)
    } else {
        ensureContrastDarker(h, s, l, surface, minRatio)
    }
}

/**
 * Pure-Kotlin WCAG 2.1 contrast ratio between two opaque colors (range 1.0..21.0).
 */
fun contrastRatio(fg: Color, bg: Color): Double {
    val l1 = relativeLuminance(fg)
    val l2 = relativeLuminance(bg)
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)
}

private fun relativeLuminance(color: Color): Double {
    val r = linearizeChannel(color.red.toDouble())
    val g = linearizeChannel(color.green.toDouble())
    val b = linearizeChannel(color.blue.toDouble())
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

private fun linearizeChannel(c: Double): Double {
    return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
}

private fun ensureContrastDarker(
    h: Double,
    s: Double,
    startL: Double,
    against: Color,
    minRatio: Double
): Color {
    var l = startL
    var candidate = hslToColor(h, s, l)
    while (contrastRatio(candidate, against) < minRatio && l > 2.0) {
        l = max(0.0, l - 1.5)
        candidate = hslToColor(h, s, l)
    }
    return candidate
}

private fun ensureContrastLighter(
    h: Double,
    s: Double,
    startL: Double,
    against: Color,
    minRatio: Double
): Color {
    var l = startL
    var candidate = hslToColor(h, s, l)
    while (contrastRatio(candidate, against) < minRatio && l < 98.0) {
        l = min(100.0, l + 1.5)
        candidate = hslToColor(h, s, l)
    }
    return candidate
}

private fun colorToHsl(color: Color): HslColor {
    val r = color.red.toDouble()
    val g = color.green.toDouble()
    val b = color.blue.toDouble()
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC

    val l = (maxC + minC) / 2.0
    var h = 0.0
    var s = 0.0

    if (delta > 1e-6) {
        s = if (l > 0.5) delta / (2.0 - maxC - minC) else delta / (maxC + minC)
        h = when (maxC) {
            r -> ((g - b) / delta) + (if (g < b) 6.0 else 0.0)
            g -> ((b - r) / delta) + 2.0
            else -> ((r - g) / delta) + 4.0
        }
        h *= 60.0
    }
    return HslColor(h = (h + 360.0) % 360.0, s = s * 100.0, l = l * 100.0)
}

private fun hslToColor(hDeg: Double, sPct: Double, lPct: Double): Color {
    val h = ((hDeg % 360.0) + 360.0) % 360.0
    val s = sPct.coerceIn(0.0, 100.0) / 100.0
    val l = lPct.coerceIn(0.0, 100.0) / 100.0

    val c = (1.0 - abs(2.0 * l - 1.0)) * s
    val x = c * (1.0 - abs(((h / 60.0) % 2.0) - 1.0))
    val m = l - c / 2.0

    val (r1, g1, b1) = when {
        h < 60.0 -> Triple(c, x, 0.0)
        h < 120.0 -> Triple(x, c, 0.0)
        h < 180.0 -> Triple(0.0, c, x)
        h < 240.0 -> Triple(0.0, x, c)
        h < 300.0 -> Triple(x, 0.0, c)
        else -> Triple(c, 0.0, x)
    }

    return Color(
        red = (r1 + m).coerceIn(0.0, 1.0).toFloat(),
        green = (g1 + m).coerceIn(0.0, 1.0).toFloat(),
        blue = (b1 + m).coerceIn(0.0, 1.0).toFloat(),
        alpha = 1f
    )
}

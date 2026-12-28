package com.campusfold.tracker

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.campusfold.tracker.ui.theme.DEFAULT_SEED_COLOR_HEX
import com.campusfold.tracker.ui.theme.SEED_COLOR_PRESETS
import com.campusfold.tracker.ui.theme.amoled_background
import com.campusfold.tracker.ui.theme.amoled_surface
import com.campusfold.tracker.ui.theme.amoled_surfaceVariant
import com.campusfold.tracker.ui.theme.buildSemanticColors
import com.campusfold.tracker.ui.theme.buildTonalColorScheme
import com.campusfold.tracker.ui.theme.contrastRatio
import com.campusfold.tracker.ui.theme.credit_dark
import com.campusfold.tracker.ui.theme.credit_light
import com.campusfold.tracker.ui.theme.expense_dark
import com.campusfold.tracker.ui.theme.expense_light
import com.campusfold.tracker.ui.theme.income_dark
import com.campusfold.tracker.ui.theme.income_light
import com.campusfold.tracker.ui.theme.md_theme_light_background
import com.campusfold.tracker.ui.theme.parseHexColor
import com.campusfold.tracker.ui.theme.success_dark
import com.campusfold.tracker.ui.theme.success_light
import com.campusfold.tracker.ui.theme.transfer_dark
import com.campusfold.tracker.ui.theme.transfer_light
import com.campusfold.tracker.ui.theme.warning_dark
import com.campusfold.tracker.ui.theme.warning_light
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaterialYouPaletteTest {

    @Test
    fun hasEightExpectedSeedPresetsWithValidHex() {
        assertEquals(8, SEED_COLOR_PRESETS.size)
        val emerald = parseHexColor(DEFAULT_SEED_COLOR_HEX)
        for (preset in SEED_COLOR_PRESETS) {
            val parsed = parseHexColor(preset.hex)
            assertEquals(1f, parsed.alpha, 0.0001f)
            if (preset.id == "emerald") {
                assertEquals(emerald, parsed)
            }
        }
    }

    @Test
    fun malformedHexFallsBackToDefaultEmerald() {
        val expected = parseHexColor(DEFAULT_SEED_COLOR_HEX)
        assertEquals(expected, parseHexColor(""))
        assertEquals(expected, parseHexColor("not-a-color"))
        assertEquals(expected, parseHexColor("#ZZZZZZ"))
        assertEquals(expected, parseHexColor("#12345"))
    }

    @Test
    fun supportsShortAndFullHexFormats() {
        val fromShort = parseHexColor("#0f0")
        assertEquals(0f, fromShort.red, 0.001f)
        assertEquals(1f, fromShort.green, 0.001f)
        assertEquals(0f, fromShort.blue, 0.001f)
    }

    @Test
    fun darkAndLightSchemesDivergeAndHuesDifferAcrossSeeds() {
        val emeraldDark = buildTonalColorScheme("#10B981", isDark = true)
        val emeraldLight = buildTonalColorScheme("#10B981", isDark = false)
        assertNotEquals(emeraldDark.background, emeraldLight.background)
        assertNotEquals(emeraldDark.primary, emeraldLight.primary)
        assertNotEquals(emeraldDark.primaryContainer, emeraldLight.primaryContainer)
        assertNotEquals(emeraldDark.surfaceContainer, emeraldLight.surfaceContainer)

        val oceanDark = buildTonalColorScheme("#2563EB", isDark = true)
        val roseDark = buildTonalColorScheme("#C84B6B", isDark = true)
        assertNotEquals(emeraldDark.primary, oceanDark.primary)
        assertNotEquals(emeraldDark.primary, roseDark.primary)
        assertNotEquals(oceanDark.primary, roseDark.primary)
    }

    @Test
    fun allEightPresetsPassWcagAaContrastInLightDarkAndAmoledDark() {
        for (preset in SEED_COLOR_PRESETS) {
            val lightScheme = buildTonalColorScheme(preset.hex, isDark = false)
            assertSchemeAndSemanticContrast("${preset.name} (Light)", lightScheme, isDark = false)

            val darkScheme = buildTonalColorScheme(preset.hex, isDark = true)
            assertSchemeAndSemanticContrast("${preset.name} (Dark)", darkScheme, isDark = true)

            val amoledScheme = applyAmoledOverrides(darkScheme)
            assertSchemeAndSemanticContrast("${preset.name} (AMOLED Dark)", amoledScheme, isDark = true)
        }
    }

    @Test
    fun staticThemeAndAmoledColorTokensPassWcagAaContrast() {
        // Light custom semantic tokens against md_theme_light_background
        assertContrast("credit_light / light_bg", credit_light, md_theme_light_background)
        assertContrast("warning_light / light_bg", warning_light, md_theme_light_background)
        assertContrast("income_light / light_bg", income_light, md_theme_light_background)
        assertContrast("expense_light / light_bg", expense_light, md_theme_light_background)
        assertContrast("transfer_light / light_bg", transfer_light, md_theme_light_background)
        assertContrast("success_light / light_bg", success_light, md_theme_light_background)

        // Dark custom semantic tokens against AMOLED surface overrides
        assertEquals(Color(0xFF000000), amoled_background)
        assertEquals(Color(0xFF000000), amoled_surface)
        for ((surfaceLabel, bg) in listOf(
            "amoled_background" to amoled_background,
            "amoled_surfaceVariant" to amoled_surfaceVariant
        )) {
            assertContrast("credit_dark / $surfaceLabel", credit_dark, bg)
            assertContrast("warning_dark / $surfaceLabel", warning_dark, bg)
            assertContrast("income_dark / $surfaceLabel", income_dark, bg)
            assertContrast("expense_dark / $surfaceLabel", expense_dark, bg)
            assertContrast("transfer_dark / $surfaceLabel", transfer_dark, bg)
            assertContrast("success_dark / $surfaceLabel", success_dark, bg)
        }
    }

    private fun applyAmoledOverrides(base: ColorScheme): ColorScheme {
        return base.copy(
            background = amoled_background,
            surface = amoled_surface,
            surfaceVariant = amoled_surfaceVariant,
            surfaceContainerLowest = amoled_background,
            surfaceContainerLow = Color(0xFF070709),
            surfaceContainer = amoled_surfaceVariant,
            surfaceContainerHigh = Color(0xFF18181E),
            surfaceContainerHighest = Color(0xFF202028)
        )
    }

    private fun assertSchemeAndSemanticContrast(
        label: String,
        scheme: ColorScheme,
        isDark: Boolean
    ) {
        val semantic = buildSemanticColors(scheme, isDark = isDark)
        val surfaces = listOf(
            "background" to scheme.background,
            "surface" to scheme.surface,
            "surfaceLowest" to scheme.surfaceContainerLowest,
            "surfaceLow" to scheme.surfaceContainerLow,
            "surfaceContainer" to scheme.surfaceContainer,
            "surfaceHigh" to scheme.surfaceContainerHigh,
            "surfaceHighest" to scheme.surfaceContainerHighest
        )

        assertContrast("$label primary/onPrimary", scheme.primary, scheme.onPrimary)
        assertContrast("$label primary/surfaceHighest", scheme.primary, scheme.surfaceContainerHighest)
        assertContrast("$label onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer)

        assertContrast("$label secondary/onSecondary", scheme.secondary, scheme.onSecondary)
        assertContrast("$label secondary/surfaceHighest", scheme.secondary, scheme.surfaceContainerHighest)
        assertContrast("$label onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer)

        assertContrast("$label tertiary/onTertiary", scheme.tertiary, scheme.onTertiary)
        assertContrast("$label tertiary/surfaceHighest", scheme.tertiary, scheme.surfaceContainerHighest)
        assertContrast("$label onTertiaryContainer/tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer)

        assertContrast("$label error/onError", scheme.error, scheme.onError)
        assertContrast("$label error/surfaceHighest", scheme.error, scheme.surfaceContainerHighest)
        assertContrast("$label onErrorContainer/errorContainer", scheme.onErrorContainer, scheme.errorContainer)

        assertContrast("$label onSurface/background", scheme.onSurface, scheme.background)
        assertContrast("$label onSurface/surfaceContainer", scheme.onSurface, scheme.surfaceContainer)
        assertContrast("$label onSurface/surfaceHighest", scheme.onSurface, scheme.surfaceContainerHighest)
        assertContrast("$label onSurfaceVariant/surfaceHighest", scheme.onSurfaceVariant, scheme.surfaceContainerHighest)
        assertContrast("$label textMuted/surfaceHighest", semantic.textMuted, semantic.surfaceHighest)
        assertContrast("$label outline/surfaceHighest", scheme.outline, scheme.surfaceContainerHighest, minRatio = 3.0)

        for ((surfaceName, surfaceColor) in surfaces) {
            assertContrast("$label primary/$surfaceName", scheme.primary, surfaceColor)
            assertContrast("$label onSurfaceVariant/$surfaceName", scheme.onSurfaceVariant, surfaceColor)
            assertContrast("$label textMuted/$surfaceName", semantic.textMuted, surfaceColor)
            assertContrast("$label income/$surfaceName", semantic.income, surfaceColor)
            assertContrast("$label expense/$surfaceName", semantic.expense, surfaceColor)
            assertContrast("$label warn/$surfaceName", semantic.warn, surfaceColor)
            assertContrast("$label transfer/$surfaceName", semantic.transfer, surfaceColor)
            assertContrast("$label ccBill/$surfaceName", semantic.ccBill, surfaceColor)
        }

        assertContrast("$label income/incomeContainer", semantic.income, semantic.incomeContainer)
        assertContrast("$label onIncomeContainer/incomeContainer", semantic.onIncomeContainer, semantic.incomeContainer)
        assertContrast("$label expense/expenseContainer", semantic.expense, semantic.expenseContainer)
        assertContrast("$label onExpenseContainer/expenseContainer", semantic.onExpenseContainer, semantic.expenseContainer)
        assertContrast("$label warn/warnContainer", semantic.warn, semantic.warnContainer)
        assertContrast("$label onWarnContainer/warnContainer", semantic.onWarnContainer, semantic.warnContainer)
        assertContrast("$label transfer/transferContainer", semantic.transfer, semantic.transferContainer)
        assertContrast("$label onTransferContainer/transferContainer", semantic.onTransferContainer, semantic.transferContainer)
        assertContrast("$label ccBill/ccBillContainer", semantic.ccBill, semantic.ccBillContainer)
        assertContrast("$label onCcBillContainer/ccBillContainer", semantic.onCcBillContainer, semantic.ccBillContainer)
    }

    private fun assertContrast(pairName: String, fg: Color, bg: Color, minRatio: Double = 4.5) {
        val ratio = contrastRatio(fg, bg)
        assertTrue(
            "WCAG contrast failed for $pairName: got ${"%.2f".format(ratio)}:1 (required >= $minRatio:1)",
            ratio >= minRatio
        )
    }
}

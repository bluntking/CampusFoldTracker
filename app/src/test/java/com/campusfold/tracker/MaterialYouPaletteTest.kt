package com.campusfold.tracker

import androidx.compose.ui.graphics.Color
import com.campusfold.tracker.ui.theme.DEFAULT_SEED_COLOR_HEX
import com.campusfold.tracker.ui.theme.SEED_COLOR_PRESETS
import com.campusfold.tracker.ui.theme.buildSemanticColors
import com.campusfold.tracker.ui.theme.buildTonalColorScheme
import com.campusfold.tracker.ui.theme.contrastRatio
import com.campusfold.tracker.ui.theme.parseHexColor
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
    fun allEightPresetsPassWcagAaContrastInDarkAndLight() {
        for (preset in SEED_COLOR_PRESETS) {
            for (isDark in listOf(true, false)) {
                val scheme = buildTonalColorScheme(preset.hex, isDark = isDark)
                val semantic = buildSemanticColors(scheme, isDark = isDark)
                val label = "${preset.name} (${if (isDark) "Dark" else "Light"})"

                assertContrast("$label onPrimary/primary", scheme.onPrimary, scheme.primary)
                assertContrast("$label onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer)
                assertContrast("$label onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer)
                assertContrast("$label onTertiaryContainer/tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer)
                assertContrast("$label onSurface/background", scheme.onSurface, scheme.background)
                assertContrast("$label onSurface/surfaceContainer", scheme.onSurface, scheme.surfaceContainer)
                assertContrast("$label onSurfaceVariant/surfaceContainer", scheme.onSurfaceVariant, scheme.surfaceContainer)
                assertContrast("$label income/surfaceLow", semantic.income, semantic.surfaceLow)
                assertContrast("$label onIncomeContainer/incomeContainer", semantic.onIncomeContainer, semantic.incomeContainer)
                assertContrast("$label expense/expenseContainer", semantic.expense, semantic.expenseContainer)
                assertContrast("$label onExpenseContainer/expenseContainer", semantic.onExpenseContainer, semantic.expenseContainer)
                assertContrast("$label warn/warnContainer", semantic.warn, semantic.warnContainer)
                assertContrast("$label onWarnContainer/warnContainer", semantic.onWarnContainer, semantic.warnContainer)
                assertContrast("$label onTransferContainer/transferContainer", semantic.onTransferContainer, semantic.transferContainer)
                assertContrast("$label onCcBillContainer/ccBillContainer", semantic.onCcBillContainer, semantic.ccBillContainer)
            }
        }
    }

    private fun assertContrast(pairName: String, fg: Color, bg: Color, minRatio: Double = 4.5) {
        val ratio = contrastRatio(fg, bg)
        assertTrue(
            "WCAG contrast failed for $pairName: got ${"%.2f".format(ratio)}:1 (required >= $minRatio:1)",
            ratio >= minRatio
        )
    }
}

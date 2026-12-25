package com.campusfold.tracker.ui.theme

import androidx.compose.ui.graphics.Color

// Legacy Dark Palette Constants (retained for transitional compatibility & bank/category avatars).
// Prefer MaterialTheme.colorScheme.* and CampusFoldColors.* for all UI surfaces, text, and semantic roles.
val OledBlack = Color(0xFF07080A)
val MatteCharcoal = Color(0xFF121419)
val BorderCharcoal = Color(0xFF222630)
val CardElevated = Color(0xFF181B22)
val InputBg = Color(0xFF0E1015)

val TextPrimary = Color(0xFFF4F4F6)
val TextSecondary = Color(0xFF8B8F9C)
val TextMuted = Color(0xFF5A6070)

// High-contrast accents (Emerald & Cyan primary, violet removed)
val NeonEmerald = Color(0xFF10B981)
val NeonCyan = Color(0xFF06B6D4)
val NeonAmber = Color(0xFFF59E0B)
val NeonCrimson = Color(0xFFEF4444)
val NeonRose = Color(0xFFF43F5E)
val NeonViolet = Color(0xFF06B6D4)
val NeonPurple = Color(0xFF38BDF8)

// High-contrast status pills
val PillBgExpense = Color(0xFF2A1214)
val PillTextExpense = Color(0xFFFF6B6B)

val PillBgIncome = Color(0xFF0D2818)
val PillTextIncome = Color(0xFF22C55E)

val PillBgTransfer = Color(0xFF0D2229)
val PillTextTransfer = Color(0xFF22D3EE)

val PillBgCcBill = Color(0xFF0F2236)
val PillTextCcBill = Color(0xFF38BDF8)

val PillBgUnmapped = Color(0xFF2B2008)
val PillTextUnmapped = Color(0xFFFBBF24)

val PillBgCard = Color(0xFF0E2028)
val PillTextCard = Color(0xFF38BDF8)

// ── Material 3 Theme Color Tokens ──────────────────────────────────────────

// Light Color Scheme
val md_theme_light_primary = Color(0xFF006C4C)
val md_theme_light_onPrimary = Color(0xFFFFFFFF)
val md_theme_light_primaryContainer = Color(0xFF89F8C7)
val md_theme_light_onPrimaryContainer = Color(0xFF002114)
val md_theme_light_secondary = Color(0xFF006874)
val md_theme_light_onSecondary = Color(0xFFFFFFFF)
val md_theme_light_secondaryContainer = Color(0xFF97F0FF)
val md_theme_light_onSecondaryContainer = Color(0xFF001F24)
val md_theme_light_tertiary = Color(0xFF755B00)
val md_theme_light_onTertiary = Color(0xFFFFFFFF)
val md_theme_light_tertiaryContainer = Color(0xFFFFE086)
val md_theme_light_onTertiaryContainer = Color(0xFF241A00)
val md_theme_light_error = Color(0xFFBA1A1A)
val md_theme_light_onError = Color(0xFFFFFFFF)
val md_theme_light_errorContainer = Color(0xFFFFDAD6)
val md_theme_light_onErrorContainer = Color(0xFF410002)
val md_theme_light_outline = Color(0xFF707973)
val md_theme_light_background = Color(0xFFFBFDF9)
val md_theme_light_onBackground = Color(0xFF191C1A)
val md_theme_light_surface = Color(0xFFFBFDF9)
val md_theme_light_onSurface = Color(0xFF191C1A)
val md_theme_light_surfaceVariant = Color(0xFFDCE5DD)
val md_theme_light_onSurfaceVariant = Color(0xFF404943)
val md_theme_light_inverseSurface = Color(0xFF2E312E)
val md_theme_light_inverseOnSurface = Color(0xFFF0F1ED)
val md_theme_light_inversePrimary = Color(0xFF6CDBAC)
val md_theme_light_surfaceTint = Color(0xFF006C4C)
val md_theme_light_outlineVariant = Color(0xFFBFC9C2)
val md_theme_light_scrim = Color(0xFF000000)

// Dark Color Scheme
val md_theme_dark_primary = Color(0xFF6CDBAC)
val md_theme_dark_onPrimary = Color(0xFF003825)
val md_theme_dark_primaryContainer = Color(0xFF005138)
val md_theme_dark_onPrimaryContainer = Color(0xFF89F8C7)
val md_theme_dark_secondary = Color(0xFF4FD8EB)
val md_theme_dark_onSecondary = Color(0xFF00363D)
val md_theme_dark_secondaryContainer = Color(0xFF004F58)
val md_theme_dark_onSecondaryContainer = Color(0xFF97F0FF)
val md_theme_dark_tertiary = Color(0xFFE9C349)
val md_theme_dark_onTertiary = Color(0xFF3D2E00)
val md_theme_dark_tertiaryContainer = Color(0xFF584400)
val md_theme_dark_onTertiaryContainer = Color(0xFFFFE086)
val md_theme_dark_error = Color(0xFFFFB4AB)
val md_theme_dark_onError = Color(0xFF690005)
val md_theme_dark_errorContainer = Color(0xFF93000A)
val md_theme_dark_onErrorContainer = Color(0xFFFFDAD6)
val md_theme_dark_outline = Color(0xFF8A938C)
val md_theme_dark_background = Color(0xFF07080A)
val md_theme_dark_onBackground = Color(0xFFF4F4F6)
val md_theme_dark_surface = Color(0xFF121419)
val md_theme_dark_onSurface = Color(0xFFF4F4F6)
val md_theme_dark_surfaceVariant = Color(0xFF181B22)
val md_theme_dark_onSurfaceVariant = Color(0xFF8B8F9C)
val md_theme_dark_inverseSurface = Color(0xFFE1E3DF)
val md_theme_dark_inverseOnSurface = Color(0xFF191C1A)
val md_theme_dark_inversePrimary = Color(0xFF006C4C)
val md_theme_dark_surfaceTint = Color(0xFF6CDBAC)
val md_theme_dark_outlineVariant = Color(0xFF26262C)
val md_theme_dark_scrim = Color(0xFF000000)

// AMOLED Surfaces
val amoled_background = Color(0xFF000000)
val amoled_surface = Color(0xFF000000)
val amoled_surfaceVariant = Color(0xFF121216)

// Custom Semantic Colors (Reference Inspired)
val success_light = Color(0xFF1B5E20)
val success_dark = Color(0xFF81C784)
val warning_light = Color(0xFFE65100)
val warning_dark = Color(0xFFFFB74D)

val income_light = Color(0xFF00796B)
val income_dark = Color(0xFF80CBC4)
val expense_light = Color(0xFFC62828)
val expense_dark = Color(0xFFE57373)
val credit_light = Color(0xFFEF6C00)
val credit_dark = Color(0xFFFFD54F)
val transfer_light = Color(0xFF303F9F)
val transfer_dark = Color(0xFF9FA8DA)

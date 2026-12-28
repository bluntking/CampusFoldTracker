# Accessibility and product UX audit (Stream 5)

Repository: CampusFold Tracker v2.4.0 (`d:\Projects\Expense tracker`, commit `d92578a`)  
Scope: All 39 Kotlin files in `app/src/main/java/com/campusfold/tracker/ui/`, plus `app/src/main/res/values/{colors,strings,themes}.xml`, `app/src/main/res/values-night/themes.xml`, and `app/src/main/AndroidManifest.xml` (cross-checked against `RemoteAiEngine.kt`, `ModelDownloader.kt`, and `GmailNotificationListenerService.kt` for privacy copy accuracy).  
Method: Strictly static review and programmatic WCAG 2.1 contrast calculation. No Gradle builds, tests, lint, or emulator runs were executed.

## Executive summary

- **Findings:** 12 total (0 Critical, 6 Major, 6 Minor).
- **Blocking vs hardening:** 4 Blocking (consumer release), 8 Hardening.
- **Score:**
  - Accessibility (WCAG 2.1 AA / Compose): **4.5 / 10**
  - Product UX and trust: **6.5 / 10**
  - Combined Stream 5 score: **5.5 / 10**
- **Top 3 findings:**
  1. `UX-1` (Major, Blocking): Zero Compose `semantics`, `Role`, `heading()`, `stateDescription`, or `liveRegion` calls across all 39 UI files, leaving custom toggles, chips, swatches, tabs, and the heatmap invisible or mislabeled to TalkBack.
  2. `UX-2` (Major, Blocking): Programmatic WCAG 2.1 contrast failures in `textMuted` across all 8 seed presets (Light 3.36:1 to 4.32:1, Dark highest surface 4.24:1 to 4.31:1), Light `primary` on elevated containers (emerald/teal/amber/olive 3.31:1 to 4.34:1), and legacy `TextMuted` (2.74:1 to 3.19:1).
  3. `UX-7` (Major, Blocking): Contradictory privacy and network copy across `OnboardingScreen.kt:327` (stale Gmail SSL claim), `SettingsScreen.kt:1928` ("100% offline, never leaves your device" vs `INTERNET` permission and HuggingFace model downloads), and unencrypted plaintext JSON backup disclosure gap.

## Programmatic WCAG 2.1 contrast results

All ratios were computed with a Python script implementing WCAG 2.1 relative luminance (`(L1 + 0.05) / (L2 + 0.05)`) over exact hex values in `Color.kt` and the exact HSL tonal algorithm in `MaterialYouPalette.kt`. Alpha-blended `textMuted` values were composited against their opaque surface before calculating luminance.

### Legacy `Color.kt` (dark constants)

| Pair | Foreground | Background | Ratio | WCAG 2.1 AA (4.5:1 normal / 3:1 large or UI) |
| --- | --- | --- | --- | --- |
| `TextPrimary` on `OledBlack` | `#F4F4F6` | `#07080A` | 18.24:1 | Pass |
| `TextSecondary` on `OledBlack` | `#8B8F9C` | `#07080A` | 6.21:1 | Pass |
| `TextSecondary` on `MatteCharcoal` | `#8B8F9C` | `#121419` | 5.71:1 | Pass |
| `TextSecondary` on `CardElevated` | `#8B8F9C` | `#181B22` | 5.34:1 | Pass |
| `TextMuted` on `OledBlack` | `#5A6070` | `#07080A` | 3.19:1 | Fail normal (large only) |
| `TextMuted` on `MatteCharcoal` | `#5A6070` | `#121419` | 2.93:1 | Fail (even below 3:1) |
| `TextMuted` on `CardElevated` | `#5A6070` | `#181B22` | 2.74:1 | Fail (even below 3:1) |
| `White` on `NeonEmerald` | `#FFFFFF` | `#10B981` | 2.54:1 | Fail (even below 3:1) |
| `White` on `NeonCrimson` | `#FFFFFF` | `#EF4444` | 3.76:1 | Fail normal (large only) |
| `OledBlack` on `NeonEmerald` | `#07080A` | `#10B981` | 7.90:1 | Pass |
| `OledBlack` on `NeonAmber` | `#07080A` | `#F59E0B` | 9.33:1 | Pass |
| All `PillText*` on `PillBg*` | various | various | 6.33:1 to 9.58:1 | Pass |

### Static M3 light and dark tokens (`Color.kt`)

| Pair | Foreground | Background | Ratio | Status |
| --- | --- | --- | --- | --- |
| Light `primary` on `surface` | `#006C4C` | `#FBFDF9` | 6.31:1 | Pass |
| Light `onPrimary` on `primary` | `#FFFFFF` | `#006C4C` | 6.46:1 | Pass |
| Light `onSurfaceVariant` on `surfaceVariant` | `#404943` | `#DCE5DD` | 7.24:1 | Pass |
| Light `outline` on `surface` (UI 3:1) | `#707973` | `#FBFDF9` | 4.39:1 | Pass |
| Light `income_light` on `surface` | `#00796B` | `#FBFDF9` | 5.20:1 | Pass |
| Light `expense_light` on `surface` | `#C62828` | `#FBFDF9` | 5.49:1 | Pass |
| Light `transfer_light` on `surface` | `#303F9F` | `#FBFDF9` | 8.78:1 | Pass |
| Light `credit_light` on `surface` | `#EF6C00` | `#FBFDF9` | 3.01:1 | Fail normal (large only) |
| Light `warning_light` on `surface` | `#E65100` | `#FBFDF9` | 3.70:1 | Fail normal (large only) |
| Dark `primary` on `background` | `#6CDBAC` | `#07080A` | 11.80:1 | Pass |
| Dark `onPrimary` on `primary` | `#003825` | `#6CDBAC` | 7.77:1 | Pass |
| Dark `onSurfaceVariant` on `surfaceVariant` | `#8B8F9C` | `#181B22` | 5.34:1 | Pass |
| Dark `error` on `surface` | `#FFB4AB` | `#121419` | 10.85:1 | Pass |

### `CampusFoldSemanticColors` (`MaterialYouPalette.kt`)

All opaque semantic foreground pairs pass 4.5:1 on both `surfaceContainer` and `surfaceHigh`, and all `on*Container` pairs pass 9.85:1 to 14.09:1.

However, the tonal generator fails on `textMuted` (which uses `.copy(alpha = 0.78f)` in light mode and `0.72f` in dark mode) and on `primary` over elevated light surfaces across the 8 `SEED_COLOR_PRESETS`:

| Preset | Light `textMuted` (cont / high / highest) | Light `primary` (cont / high / highest) | Dark `textMuted` (highest) |
| --- | --- | --- | --- |
| Emerald `#10B981` | 3.85 / 3.63 / 3.36:1 (fail) | 4.11 / 3.76 / 3.35:1 (fail) | 4.30:1 (fail) |
| Teal `#06B6D4` | 3.93 / 3.70 / 3.42:1 (fail) | 4.08 / 3.73 / 3.31:1 (fail) | 4.30:1 (fail) |
| Ocean `#2563EB` | 4.32 / 4.05 / 3.71:1 (fail) | Pass (>= 4.5:1) | 4.25:1 (fail) |
| Amber `#D97706` | 4.02 / 3.78 / 3.49:1 (fail) | Pass / 4.34 / 3.84:1 (fail) | 4.29:1 (fail) |
| Coral `#E05A47` | 4.29 / 4.02 / 3.68:1 (fail) | Pass (>= 4.5:1) | 4.25:1 (fail) |
| Olive `#658354` | 3.94 / 3.71 / 3.42:1 (fail) | Pass / 4.28 / 3.80:1 (fail) | 4.31:1 (fail) |
| Rose `#C84B6B` | 4.31 / 4.04 / 3.71:1 (fail) | Pass (>= 4.5:1) | 4.24:1 (fail) |
| Slate `#4E6B8A` | 4.17 / 3.91 / 3.60:1 (fail) | Pass (>= 4.5:1) | 4.27:1 (fail) |

## Findings

### UX-1
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary dimension:** Accessibility (semantics, roles, headings, state)
- **Evidence:** Recursive scan of all 39 files under `app/src/main/java/com/campusfold/tracker/ui/` found **0** uses of `semantics { }`, `Role.*`, `heading()`, `stateDescription`, `clearAndSetSemantics`, `mergeDescendants`, or `liveRegion`. Concrete affected controls include `FloatingPillBottomBar.kt:106` (center Add `Box.clickable` has no `Role.Button`), `FloatingPillBottomBar.kt:172` (tab `Surface.clickable` has no `Role.Tab` or `selected`), and `SettingsScreen.kt:593-623` (unselected seed color swatches have no `contentDescription`, `Role.RadioButton`, or `selected` state). WCAG 2.1 SC 1.3.1, 4.1.2.
- **Impact:** TalkBack and Switch Access users cannot reliably identify section headings, active navigation tabs, unselected theme swatches, or dynamic status updates.
- **Minimal first fix:** Add `Modifier.semantics { heading() }` to screen section titles, `Modifier.clickable(role = Role.Button, ...)` on `FloatingPillBottomBar.kt:106`, `Modifier.semantics { role = Role.Tab; selected = isSelected }` on `PillNavItem`, and `Modifier.semantics { contentDescription = preset.name; role = Role.RadioButton; selected = isSelected }` on each swatch `Box` in `SettingsScreen.kt:591`.
- **Track:** Consumer release
- **Verification note:** Static (requires live TalkBack test after fix)

### UX-2
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary dimension:** Accessibility (color contrast)
- **Evidence:** `MaterialYouPalette.kt:290` (`textMuted = colorScheme.onSurfaceVariant.copy(alpha = 0.72f)` dark) and `MaterialYouPalette.kt:316` (`copy(alpha = 0.78f)` light); `MaterialYouPalette.kt:132` (`ensureContrastDarker(h, pS, 32.0, onPrimary, 4.8)` only checks against white, not light containers); `Color.kt:15` (`TextMuted = Color(0xFF5A6070)`). Measured ratios in the tables above fall below 4.5:1 across all 8 seed presets (`3.36:1` to `4.32:1` light, `4.24:1` to `4.31:1` dark highest), and `TextMuted` drops to `2.74:1` on `CardElevated`. WCAG 2.1 SC 1.4.3.
- **Impact:** Muted timestamps, captions, helper copy, and primary links on tinted light cards fail AA readability thresholds, especially outdoors or for low-vision users.
- **Minimal first fix:** Compute `textMuted` in `buildSemanticColors` using `ensureContrastDarker` / `ensureContrastLighter` targeting `>= 4.5:1` against `surfaceHighest` instead of translucent `.copy(alpha = ...)`. In `buildTonalColorScheme` light mode, constrain `primary` against `surfaceHigh` (or `surfaceHighest`) in addition to `onPrimary`. Migrate remaining `TextMuted` usages (e.g., `Color.kt:15`) to `CampusFoldColors.textMuted`.
- **Track:** Consumer release
- **Verification note:** Static (re-run contrast script after fix)

### UX-3
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary dimension:** Accessibility (touch targets)
- **Evidence:** Multiple clickable controls constrain size well below the 48x48dp Android and WCAG touch target minimum:
  - `SettingsScreen.kt:1278` (`.size(14.dp).clickable { ... }` remove bank sender icon)
  - `SplitsScreen.kt:685, 688` (`IconButton(..., modifier = Modifier.size(24.dp))` edit and delete)
  - `VendorsCategoriesScreen.kt:612, 615, 618` and `688, 691, 694` (`IconButton(..., modifier = Modifier.size(28.dp))` merge, edit, delete)
  - `AccountMergeComponents.kt:404` (`IconButton(..., modifier = Modifier.size(28.dp))` close button)
  - `VendorsCategoriesScreen.kt:108` and `StatementImportDialog.kt:431` (`36.dp`)
  - `SettingsScreen.kt:967, 1892`, `AiCoachSheet.kt:169`, `StatementImportDialog.kt:1206` (`40.dp`)
  - `FloatingPillBottomBar.kt:106` (`46.dp` center add button) and `PillNavItem` (~`36.dp` tall unselected). WCAG 2.1 SC 2.5.5 / Material 3 minimum target size.
- **Impact:** Users with motor impairments or larger fingers frequently trigger the wrong action, including adjacent Edit/Delete/Merge buttons on Splits and Vendors rows.
- **Minimal first fix:** Remove explicit `.size(24.dp)` / `.size(28.dp)` / `.size(36.dp)` / `.size(40.dp)` overrides on `IconButton` (use default 48dp hit box while keeping inner `Icon` at `16.dp` to `20.dp`). On `SettingsScreen.kt:1278`, pass `onDismiss` or wrap the trailing icon in a `48.dp` `IconButton`. Add `Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)` on `FloatingPillBottomBar.kt:106` and `PillNavItem`.
- **Track:** Solo fix-first
- **Verification note:** Static (requires runtime touch-target check)

### UX-4
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Accessibility (canvas chart accessibility)
- **Evidence:** `HomeActivityHeatmap.kt:238-256` renders interactive 14x7 heatmap cells directly inside a `Canvas` with `pointerInput { detectTapGestures { ... } }`. Cells are `15.dp x 15.dp` with no `semantics` node, no `contentDescription`, and no accessible fallback summary or tabular list. WCAG 2.1 SC 1.1.1, 2.1.1, 2.5.5.
- **Impact:** The entire activity heatmap is unnavigable and silent under TalkBack, Switch Access, and keyboard navigation.
- **Minimal first fix:** Add `Modifier.semantics { contentDescription = "Spending activity heatmap over the last 14 weeks. $totalActiveDays active days." }` on the `Canvas` container, and expose a compact accessible summary row or expandable list of recent active days below the heatmap.
- **Track:** Consumer release
- **Verification note:** Static (requires live TalkBack test)

### UX-5
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Accessibility (icon-only labels and duplicate announcements)
- **Evidence:** `AccountMergeComponents.kt:404-405` renders an `IconButton` close control with `Icon(Icons.Default.Close, contentDescription = null)`. In `FloatingPillBottomBar.kt:187`, `PillNavItem` sets `Icon(..., contentDescription = label)` even when the adjacent `Text(label)` is visible for the selected tab, causing double announcement ("Home, Home"). Also note 136 total `contentDescription = null` occurrences across the UI directory (most are decorative icons inside labeled buttons or rows, which is fine, though each icon-only control must be labeled). WCAG 2.1 SC 1.1.1, 4.1.2.
- **Impact:** Screen reader users hear an unlabeled button when closing the Manual Merge Accounts dialog and hear repeated tab names on the active bottom nav item.
- **Minimal first fix:** Change `AccountMergeComponents.kt:405` to `contentDescription = "Close merge dialog"`. Change `FloatingPillBottomBar.kt:187` to `contentDescription = if (isSelected) null else label` (or merge descendants on the tab `Row` with `contentDescription = label`).
- **Track:** Solo fix-first
- **Verification note:** Static

### UX-6
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Accessibility (reduced motion)
- **Evidence:** Recursive scan of all 39 UI files found **0** checks for `Settings.Global.ANIMATOR_DURATION_SCALE` or a reduced-motion preference. `MotionPrimitives.kt:142-167` runs `LivePulseDot` with `rememberInfiniteTransition` + `infiniteRepeatable(...)` unconditionally, and `MotionPrimitives.kt:94-137` runs staggered alpha/scale/translation entrances on every mount. WCAG 2.1 SC 2.3.3.
- **Impact:** Infinite pulsing dots and spring transitions ignore OS reduced-motion accessibility settings, causing discomfort for motion-sensitive users.
- **Minimal first fix:** Add a small helper `rememberReducedMotion()` reading `Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f`. Short-circuit `LivePulseDot` to a static dot and `StaggeredEntrance` to immediate visible state when true.
- **Track:** Consumer release
- **Verification note:** Static (requires runtime verification with animator scale set to 0)

### UX-7
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary dimension:** Product trust and privacy copy accuracy
- **Evidence:**
  1. `OnboardingScreen.kt:327`: `"Data only leaves your phone for optional direct Gmail SSL sync and downloading AI model weights directly from HuggingFace."` This is stale: `GmailNotificationListenerService.kt:49` states there is no OAuth, IMAP, or App Password sync, and `OnboardingScreen.kt:758` says `"no Google login or App Password required"`.
  2. `SettingsScreen.kt:1928`: `"CampusFold runs 100% offline and your data never leaves your device."` This overstates the guarantee because `AndroidManifest.xml:8` declares `android.permission.INTERNET` and `ModelDownloader.kt` fetches model weights from `huggingface.co` / `hf.co`.
  3. `SettingsScreen.kt:1928`: Backup description calls the export `"a readable JSON file"` without clearly warning that it is **unencrypted plaintext** containing transactions, balances, and accounts.
- **Impact:** Users see contradictory privacy claims between onboarding and settings, and may unknowingly store unencrypted financial backups in cloud drives or messaging apps.
- **Minimal first fix:** Replace `OnboardingScreen.kt:327` with accurate copy: `"Your financial data stays on your device. Internet access is used only to download optional on-device AI model weights from HuggingFace (with pinned SHA-256 verification)."` Align `SettingsScreen.kt:1928` with the same fact and add a clear note: `"Backup files are unencrypted JSON. Store them somewhere private and do not share them."`
- **Track:** Solo fix-first
- **Verification note:** Static

### UX-8
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Dead API / misleading theme contract
- **Evidence:** `Theme.kt:113` accepts `isAmoledMode: Boolean = false` in `CampusFoldTrackerTheme`, and `Color.kt:110-112` defines `amoled_background`, `amoled_surface`, and `amoled_surfaceVariant`. Neither `isAmoledMode` nor those constants are referenced inside `CampusFoldTrackerTheme` (`Theme.kt:116-143`).
- **Impact:** Any caller or user expecting pure-black AMOLED mode receives standard tonal dark surfaces instead.
- **Minimal first fix:** Either wire `isAmoledMode && darkTheme` to override `background = amoled_background, surface = amoled_surface, surfaceVariant = amoled_surfaceVariant` in `CampusFoldTrackerTheme`, or remove the unused parameter and constants.
- **Track:** Solo fix-first
- **Verification note:** Static

### UX-9
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Product copy / internationalization hygiene
- **Evidence:** `app/src/main/res/values/strings.xml` contains only 3 strings (`app_name`, `channel_name`, `channel_description`). All UI copy, error messages, and `contentDescription` labels are hardcoded in Kotlin files across `ui/`.
- **Impact:** Copy inconsistencies (such as `UX-7`) creep in easily, and localization or accessibility wording audits cannot be managed centrally.
- **Minimal first fix:** Do not bulk-extract everything at once. Start by extracting privacy/permission disclosures, destructive dialog copy, and bottom-nav `contentDescription` strings into `strings.xml` as screens are touched.
- **Track:** Accept & document (long-term consumer release)
- **Verification note:** Static

### UX-10
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Onboarding friction / permission bundling
- **Evidence:** `OnboardingScreen.kt:412-419` bundles `READ_SMS`, `RECEIVE_SMS`, and `POST_NOTIFICATIONS` into a single `permissionLauncher.launch(...)` call. `OnboardingScreen.kt:742` also contains a stale code comment (`OAuth 2.0`) above notification listener setup, while `OnboardingScreen.kt:467-490` presents optional ~547 MB to ~1.5 GB model downloads before the user reaches the home screen.
- **Impact:** Requesting three runtime permissions in one burst increases denial rates on Android 13+, and offering a 547 MB to 1.5 GB download mid-onboarding adds friction before users see value.
- **Minimal first fix:** Split `POST_NOTIFICATIONS` from SMS permissions (or prompt on first budget/settlement feature use), and show a concise Wi-Fi note next to model download sizes in `OnboardingScreen.kt:479`.
- **Track:** Consumer release
- **Verification note:** Static

### UX-11
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Accessibility (selection mode / dynamic state labels)
- **Evidence:** `SettingsScreen.kt:619` only sets `contentDescription` on the selected swatch icon, leaving the other 7 swatches unlabeled. In `TransactionsScreen.kt:279`, the multi-select toggle uses `contentDescription = "Select multiple"` (good), while `AccountMergeComponents.kt:404` close button has `null`. No `stateDescription` is used anywhere for toggled/filtered/expanded rows (such as `SplitsScreen.kt` expanded bills).
- **Impact:** Users relying on TalkBack lack explicit "Expanded / Collapsed" or "Selected / Not selected" state cues on expandable cards and filterable controls.
- **Minimal first fix:** Add `Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }` on expandable split person rows and `selected` semantics on swatch/tab/chip controls.
- **Track:** Consumer release
- **Verification note:** Static (requires live TalkBack test)

### UX-12
- **Severity:** Major (Hardening)
- **Confidence:** Needs confirmation
- **Primary dimension:** Accessibility (font scaling and truncation on fixed-height containers)
- **Evidence:** Several compact UI badges and headers use explicit small font sizes (`9.sp` to `11.sp`) and fixed container heights or `maxLines = 1` with `TextOverflow.Ellipsis`, including `FoldTransactionFeedCard.kt:162` (`9.sp`), `SplitsScreen.kt:680` (`height(28.dp)`, `10.sp`), `VendorsCategoriesScreen.kt:607` (`9.sp`), and `SpendingGauge.kt:94` (`height(160.dp)`).
- **Impact:** At 1.5x to 2.0x Android system font scaling, text inside fixed-height pills, buttons, and the spending gauge may clip vertically or truncate essential labels.
- **Minimal first fix:** Replace fixed `.height(...)` on text-bearing buttons/containers with `.heightIn(min = ...)` and raise `9.sp` to `10.sp` badge minimums to `11.sp` (`MaterialTheme.typography.labelSmall`).
- **Track:** Consumer release
- **Verification note:** Requires runtime test at 1.3x, 1.5x, and 2.0x system font scale

## Clean and verified-sound areas

- **Destructive action safeguards (`SettingsScreen.kt:749-855`):** Both `Clear Transactions Only` and `Reset Entire App to Defaults` explain exact deletion scope and require typing `"DELETE"` before enabling the confirm button.
- **Non-color transaction direction cues (`FoldTransactionFeedCard.kt:209-227`):** Amounts pair color with explicit sign/symbol prefixes (`-`, `+`, `▲ `, `⇌ `) and distinct direction icons.
- **Non-color budget status (`SpendingGauge.kt:59-83`):** Status communicates `"Over Budget"`, `"Pacing Fast"`, and `"On Track"` as text labels alongside color.
- **Password-protected PDF flow (`StatementImportDialog.kt:170-265`):** Password field clears itself in `DisposableEffect.onDispose`, sets `KeyboardType.Password`, includes a dynamic `"Show password"` / `"Hide password"` toggle, and associates `isError = wrongPassword` with an inline error message.
- **IME resize config (`AndroidManifest.xml:30`):** `MainActivity` properly sets `android:windowSoftInputMode="adjustResize"`.
- **Balance privacy toggle (`BalanceCard.kt:125`):** Dynamically switches `contentDescription` between `"Show balances"` and `"Hide balances"`.
- **Verified local AI architecture (`RemoteAiEngine.kt`, `ModelDownloader.kt`):** `RemoteAiEngine` is IPC to the isolated `:ai` process, not a remote cloud API. `ModelDownloader` enforces HTTPS, an allowlist of `huggingface.co` / `hf.co`, and pinned SHA-256 verification.
- **Seed swatch sizing (`SettingsScreen.kt:593`):** Outer touch box is `48.dp` around the `34.dp` color circle, and the checkmark tint dynamically picks black or white via `contrastRatio(...)`.
- **Opaque semantic badge contrast (`MaterialYouPalette.kt`):** All `on*Container` on `*Container` pairs in both light and dark modes achieve 9.85:1 to 14.09:1.

## Static-only and unverified items

The following could not be verified without a build, emulator, or physical device:
- Live TalkBack traversal order, focus trapping inside bottom sheets/dialogs, and actual spoken announcements.
- Rendered clipping and wrapping at 1.3x, 1.5x, and 2.0x Android system font scaling and display zoom.
- Real-world contrast on Android 12+ dynamic wallpaper (`dynamicDarkColorScheme` / `dynamicLightColorScheme`) palettes.
- Keyboard/IME occlusion inside nested modal sheets (`AddTransactionSheet`, `StatementImportDialog`, `AiCoachSheet`).
- Actual behavior when OS `ANIMATOR_DURATION_SCALE` is set to `0`.

## Files inspected

All 39 files in `app/src/main/java/com/campusfold/tracker/ui/`:
- `CampusFoldApp.kt`
- `TransactionViewModel.kt`
- `components/AccountMergeComponents.kt`
- `components/BalanceCard.kt`
- `components/FloatingPillBottomBar.kt`
- `components/FoldComponents.kt`
- `components/FoldTransactionFeedCard.kt`
- `components/HomeAccountsTile.kt`
- `components/HomeActivityHeatmap.kt`
- `components/HomeRecentTransactionsTile.kt`
- `components/HomeSpendingTile.kt`
- `components/MotionPrimitives.kt`
- `components/PeriodPickerSheet.kt`
- `components/SpendingGauge.kt`
- `screens/AccountsScreen.kt`
- `screens/AnalyticsScreen.kt`
- `screens/DiagnosticsScreen.kt`
- `screens/HomeScreen.kt`
- `screens/RulesScreen.kt`
- `screens/SettingsScreen.kt`
- `screens/SplitsScreen.kt`
- `screens/TransactionsScreen.kt`
- `screens/VendorsCategoriesScreen.kt`
- `screens/onboarding/OnboardingScreen.kt`
- `screens/onboarding/OnboardingState.kt`
- `sheets/AddTransactionSheet.kt`
- `sheets/AiCoachSheet.kt`
- `sheets/GmailSyncDialog.kt`
- `sheets/SplitExpenseSheet.kt`
- `sheets/StatementImportDialog.kt`
- `sheets/SyncFromDateDialog.kt`
- `sheets/TransactionDetailBottomSheet.kt`
- `theme/Color.kt`
- `theme/Dimensions.kt`
- `theme/MaterialYouPalette.kt`
- `theme/Shape.kt`
- `theme/Spacing.kt`
- `theme/Theme.kt`
- `theme/Type.kt`

Resources and supporting files cross-checked:
- `app/src/main/res/values/colors.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/main/res/values/themes.xml`
- `app/src/main/res/values-night/themes.xml`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/com/campusfold/tracker/ai/RemoteAiEngine.kt` (lines 1-60)
- `app/src/main/java/com/campusfold/tracker/ai/ModelDownloader.kt` (lines 1-80)
- `app/src/main/java/com/campusfold/tracker/service/GmailNotificationListenerService.kt` (comment check at line 49)

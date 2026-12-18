package com.noop.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

// MARK: - PaletteTokens — the per-scheme colour set behind `object Palette`
//
// Compose has no OS-dynamic colour (unlike iOS UIColor(light:dark:)), so the light theme is built
// the same way conceptually: ONE set of colour tokens, swapped wholesale per scheme. `Palette.active`
// is snapshot state, so every `Palette.X` read (in a composable OR a Canvas DrawScope) re-resolves
// automatically when the theme flips — ZERO call-site changes across the ~1,740 references.
//
// Dark values mirror StrandPalette.swift's dark; light values are the approved "Warm Paper" set
// (docs/superpowers/specs/2026-06-16-light-theme-design.md). Names/order match the Swift palette.

data class PaletteTokens(
    val surfaceBase: Color,
    val surfaceRaised: Color,
    val surfaceOverlay: Color,
    val surfaceInset: Color,
    val hairline: Color,
    val hairlineStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val glowAmbient: Color,
    val accent: Color,
    val accentHover: Color,
    val accentMuted: Color,
    val focusRing: Color,
    val recovery000: Color,
    val recovery030: Color,
    val recovery055: Color,
    val recovery078: Color,
    val recovery100: Color,
    val strain000: Color,
    val strain033: Color,
    val strain066: Color,
    val strain100: Color,
    val sleepAwake: Color,
    val sleepLight: Color,
    val sleepDeep: Color,
    val sleepREM: Color,
    val zone1: Color,
    val zone2: Color,
    val zone3: Color,
    val zone4: Color,
    val zone5: Color,
    val statusPositive: Color,
    val statusWarning: Color,
    val statusCritical: Color,
    val metricCyan: Color,
    val metricPurple: Color,
    val metricAmber: Color,
    val metricRose: Color,
    val chargeColor: Color,
    val chargeDeep: Color,
    val chargeBright: Color,
    val chargeGlow: Color,
    val effortColor: Color,
    val effortDeep: Color,
    val effortBright: Color,
    val effortGlow: Color,
    val restColor: Color,
    val restDeep: Color,
    val restBright: Color,
    val restGlow: Color,
    val stressColor: Color,
    val stressDeep: Color,
    val stressBright: Color,
    val stressGlow: Color,
    val scenicCenter: Color,
    val scenicEdge: Color,
    val scenicStar: Color,
    val cardFillTop: Color,
    val cardFillBottom: Color,
    val gold: Color,
    val goldLight: Color,
    val goldDeep: Color,
    val goldDeepText: Color,
    val signalYellow: Color,
    val titaniumTop: Color,
    val titaniumMid: Color,
    val titaniumLow: Color,
    val titaniumDeep: Color,
    // The bright gauge-tip / sparkline-head core: white reads as a highlight on dark; on light it
    // would vanish into the white card, so it flips to a deep ink (crisp centre on the coloured bead).
    val tipCore: Color,
    // #1160/#1161: the Liquid hero card surface (Today's Charge/Effort/Rest vessel + every screen's hero).
    // Pinned near-black in DARK; in LIGHT it flips to a frosted white so the hero fits in with the other
    // cards instead of reading as a broken dark block (was a raw literal inlined in 11 screens). heroBorder
    // + heroLabel flip with it so the edge stays subtle and the source-badge text stays readable in both.
    val heroFill: Color,
    val heroBorder: Color,
)

// "Matrix" dark theme: pure black canvas, near-black cards with thin borders, mint accent and
// dot-matrix data (see DotMatrix.kt). Recovery keeps its red→green ramp; the domain worlds are
// Charge green, Effort blue, Rest violet.
val DarkTokens = PaletteTokens(
    surfaceBase = Color(0xFF000000), surfaceRaised = Color(0xFF0D0D0E), surfaceOverlay = Color(0xFF151517),
    surfaceInset = Color(0xFF151517), hairline = Color(0xFF1F2023), hairlineStrong = Color(0xFF2B2C30),
    textPrimary = Color(0xFFF2F2F3), textSecondary = Color(0xFFA2A2A8), textTertiary = Color(0xFF8A8A90),
    glowAmbient = Color(0xFF141416),
    accent = Color(0xFFE8E8EC), accentHover = Color(0xFFFFFFFF), accentMuted = Color(0xFF1E1E21), focusRing = Color(0xFFE8E8EC),
    recovery000 = Color(0xFFE0463C), recovery030 = Color(0xFFE8743C), recovery055 = Color(0xFFF9DF4A),
    recovery078 = Color(0xFF8FD86A), recovery100 = Color(0xFF5CCB8C),
    strain000 = Color(0xFF1F4F78), strain033 = Color(0xFF2F78B4), strain066 = Color(0xFF4FA3E0), strain100 = Color(0xFF8CC6F0),
    sleepAwake = Color(0xFFC9C9CE), sleepLight = Color(0xFF6F86E8), sleepDeep = Color(0xFF5546C8), sleepREM = Color(0xFFA46BE8),
    zone1 = Color(0xFF5B6C80), zone2 = Color(0xFF4FA3E0), zone3 = Color(0xFF5CCB8C), zone4 = Color(0xFFE8B04B), zone5 = Color(0xFFE0745A),
    statusPositive = Color(0xFF5CCB8C), statusWarning = Color(0xFFE8B04B), statusCritical = Color(0xFFE0745A),
    metricCyan = Color(0xFF6CC3E0), metricPurple = Color(0xFFB07BEA), metricAmber = Color(0xFFE8B04B), metricRose = Color(0xFFE0745A),
    chargeColor = Color(0xFF5CCB8C), chargeDeep = Color(0xFF2E8F5A), chargeBright = Color(0xFF7CD3A0), chargeGlow = Color(0xFF5CCB8C),
    effortColor = Color(0xFF4FA3E0), effortDeep = Color(0xFF2F78B4), effortBright = Color(0xFF8CC6F0), effortGlow = Color(0xFF4FA3E0),
    restColor = Color(0xFF8A63E0), restDeep = Color(0xFF5546C8), restBright = Color(0xFFB08CF0), restGlow = Color(0xFF8A63E0),
    stressColor = Color(0xFFE8B04B), stressDeep = Color(0xFF6CC3E0), stressBright = Color(0xFFE0745A), stressGlow = Color(0xFFE8B04B),
    scenicCenter = Color(0xFF000000), scenicEdge = Color(0xFF000000), scenicStar = Color(0xFF5E5E64),
    cardFillTop = Color(0xFF0D0D0E), cardFillBottom = Color(0xFF0D0D0E),
    gold = Color(0xFFFFFFFF), goldLight = Color(0xFFFFFFFF), goldDeep = Color(0xFFD9D9DE),
    goldDeepText = Color(0xFF000000), signalYellow = Color(0xFFE8B04B),
    titaniumTop = Color(0xFF2B2C30), titaniumMid = Color(0xFF1F2023), titaniumLow = Color(0xFF151517), titaniumDeep = Color(0xFF0D0D0E),
    tipCore = Color(0xFFFFFFFF),
    // Heroes sit in the same near-black bordered card as every other card (redesign board).
    heroFill = Color(0xFF0D0D0E), heroBorder = Color(0xFF1F2023),
)

// "Matrix" light theme: off-white canvas, white cards with thin grey borders, deep-mint accent. Data hues
// are the dark theme's worlds darkened for contrast on white, so dots and numbers stay readable.
val LightTokens = PaletteTokens(
    surfaceBase = Color(0xFFF2F2F4), surfaceRaised = Color(0xFFFFFFFF), surfaceOverlay = Color(0xFFE9E9EC),
    surfaceInset = Color(0xFFE9E9EC), hairline = Color(0xFFDDDDE2), hairlineStrong = Color(0xFFC9C9D0),
    textPrimary = Color(0xFF0B0B0C), textSecondary = Color(0xFF55555C), textTertiary = Color(0xFF8C8C94),
    glowAmbient = Color(0xFFDCEFE5),
    accent = Color(0xFF1A1A1C), accentHover = Color(0xFF000000), accentMuted = Color(0xFFE2E2E6), focusRing = Color(0xFF1A1A1C),
    recovery000 = Color(0xFFC0392B), recovery030 = Color(0xFFD9682A), recovery055 = Color(0xFFC99A00),
    recovery078 = Color(0xFF6FB23A), recovery100 = Color(0xFF1E9E63),
    strain000 = Color(0xFF9CC4E8), strain033 = Color(0xFF4F93D0), strain066 = Color(0xFF2A7FC4), strain100 = Color(0xFF1B5E99),
    sleepAwake = Color(0xFF8C8C94), sleepLight = Color(0xFF5874E0), sleepDeep = Color(0xFF3B2FA6), sleepREM = Color(0xFF9152DC),
    zone1 = Color(0xFF7A8696), zone2 = Color(0xFF2A7FC4), zone3 = Color(0xFF1E9E63), zone4 = Color(0xFFC98A1C), zone5 = Color(0xFFCF5A3E),
    statusPositive = Color(0xFF1E9E63), statusWarning = Color(0xFFC98A1C), statusCritical = Color(0xFFCF5A3E),
    metricCyan = Color(0xFF2B93B8), metricPurple = Color(0xFF8F55D6), metricAmber = Color(0xFFC98A1C), metricRose = Color(0xFFCF5A3E),
    chargeColor = Color(0xFF1E9E63), chargeDeep = Color(0xFF137A4A), chargeBright = Color(0xFF3FBF83), chargeGlow = Color(0xFF1E9E63),
    effortColor = Color(0xFF2A7FC4), effortDeep = Color(0xFF1B5E99), effortBright = Color(0xFF4F93D0), effortGlow = Color(0xFF2A7FC4),
    restColor = Color(0xFF6B47CF), restDeep = Color(0xFF3B2FA6), restBright = Color(0xFF8A6BE0), restGlow = Color(0xFF6B47CF),
    stressColor = Color(0xFFC98A1C), stressDeep = Color(0xFF2B93B8), stressBright = Color(0xFFCF5A3E), stressGlow = Color(0xFFC98A1C),
    scenicCenter = Color(0xFFF2F2F4), scenicEdge = Color(0xFFF2F2F4), scenicStar = Color(0xFFC9C9D0),
    cardFillTop = Color(0xFFFFFFFF), cardFillBottom = Color(0xFFFFFFFF),
    gold = Color(0xFF0B0B0C), goldLight = Color(0xFF2A2A2E), goldDeep = Color(0xFF000000),
    goldDeepText = Color(0xFFFFFFFF), signalYellow = Color(0xFFC98A1C),
    titaniumTop = Color(0xFFE9E9EC), titaniumMid = Color(0xFFDDDDE2), titaniumLow = Color(0xFFC9C9D0), titaniumDeep = Color(0xFF8C8C94),
    tipCore = Color(0xFF0B0B0C),
    heroFill = Color(0xFFFFFFFF), heroBorder = Color(0xFFDDDDE2),
)
// MARK: - Chart style (data-viz colour mode) + the Classic throwback ramps

enum class ChartStyle(val storageValue: String, val label: String) {
    TITANIUM("titanium", "Titanium"),
    CLASSIC("classic", "Classic");

    companion object {
        fun fromStorage(raw: String?): ChartStyle = entries.firstOrNull { it.storageValue == raw } ?: TITANIUM
    }
}

/** How a custom background image is scaled to the screen (#custom-background). [storageValue] is
 *  byte-identical to the iOS `BackgroundFillMode` rawValue so the pref reads the same on both
 *  platforms: fill → aspect-crop, fit → aspect-fit, stretch → no-aspect fill, tile → repeat. Labels
 *  are localized at the Settings call site (not in the enum), so no hardcoded UI literal lives here. */
enum class BackgroundFillMode(val storageValue: String) {
    FILL("fill"),
    FIT("fit"),
    STRETCH("stretch"),
    TILE("tile");

    companion object {
        /** Tolerant parse — an unknown/legacy rawValue falls back to [FILL] (the default). */
        fun fromStorage(raw: String?): BackgroundFillMode =
            entries.firstOrNull { it.storageValue == raw } ?: FILL
    }
}

/** Chart-colour preference, persisted in `noop_prefs` and mirrored in snapshot state so a flip
 *  re-colours every gauge/chart live (the Palette ramp accessors read [ChartStylePrefs.style]). */
object ChartStylePrefs {
    private const val FILE = "noop_prefs"
    private const val KEY = "chart.style"
    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var style by mutableStateOf(ChartStyle.TITANIUM)
        private set

    fun load(ctx: Context) {
        style = ChartStyle.fromStorage(prefs(ctx).getString(KEY, ChartStyle.TITANIUM.storageValue))
    }

    fun set(ctx: Context, value: ChartStyle) {
        style = value
        prefs(ctx).edit().putString(KEY, value.storageValue).apply()
    }
}

/** The Classic (throwback) data ramps — light/dark tuned. Picked by the Palette accessors when
 *  ChartStylePrefs.style == CLASSIC. Surfaces/text/accent are never classic — only data encodings. */
data class ClassicRamp(
    val recovery: List<Pair<Float, Color>>,
    val strain: List<Pair<Float, Color>>,
    val stress: List<Pair<Float, Color>>,
    val sleepAwake: Color, val sleepLight: Color, val sleepDeep: Color, val sleepREM: Color,
    val zone1: Color, val zone2: Color, val zone3: Color, val zone4: Color, val zone5: Color,
    val statusPositive: Color, val statusWarning: Color, val statusCritical: Color,
    val metricCyan: Color, val metricPurple: Color, val metricAmber: Color, val metricRose: Color,
    val chargeColor: Color, val chargeDeep: Color, val chargeBright: Color,
    val effortColor: Color, val effortDeep: Color, val effortBright: Color,
    val restColor: Color, val restDeep: Color, val restBright: Color,
    val stressColor: Color, val stressDeep: Color, val stressBright: Color,
)

val ClassicDark = ClassicRamp(
    recovery = listOf(0.0f to Color(0xFFE5483B), 0.30f to Color(0xFFEE8B3C), 0.55f to Color(0xFFF2C53D), 0.78f to Color(0xFFA6D04E), 1.0f to Color(0xFF46B45A)),
    strain = listOf(0.0f to Color(0xFF7FB2E8), 0.33f to Color(0xFF4A90E2), 0.66f to Color(0xFF2F6FCB), 1.0f to Color(0xFF1E4FA0)),
    stress = listOf(0.0f to Color(0xFF46B45A), 0.5f to Color(0xFFF2C53D), 1.0f to Color(0xFFE5483B)),
    sleepAwake = Color(0xFFC9CCD6), sleepLight = Color(0xFF6FA8E8), sleepDeep = Color(0xFF2A4C8F), sleepREM = Color(0xFF8E6FD6),
    zone1 = Color(0xFF9AA7B5), zone2 = Color(0xFF46B45A), zone3 = Color(0xFFF2C53D), zone4 = Color(0xFFEE8B3C), zone5 = Color(0xFFE5483B),
    statusPositive = Color(0xFF46B45A), statusWarning = Color(0xFFF2C53D), statusCritical = Color(0xFFE5483B),
    metricCyan = Color(0xFF3FA9C9), metricPurple = Color(0xFF8E6FD6), metricAmber = Color(0xFFF2C53D), metricRose = Color(0xFFE5483B),
    chargeColor = Color(0xFF46B45A), chargeDeep = Color(0xFF2E9E4F), chargeBright = Color(0xFF86D98E),
    effortColor = Color(0xFF4A90E2), effortDeep = Color(0xFF2F6FCB), effortBright = Color(0xFF7FB2E8),
    restColor = Color(0xFF6FA8E8), restDeep = Color(0xFF2A4C8F), restBright = Color(0xFF8E6FD6),
    stressColor = Color(0xFFF2C53D), stressDeep = Color(0xFF46B45A), stressBright = Color(0xFFE5483B),
)

val ClassicLight = ClassicRamp(
    recovery = listOf(0.0f to Color(0xFFCB3A2F), 0.30f to Color(0xFFD87328), 0.55f to Color(0xFFCFA528), 0.78f to Color(0xFF74A53A), 1.0f to Color(0xFF2E9E4F)),
    strain = listOf(0.0f to Color(0xFF5E92D6), 0.33f to Color(0xFF3A74C4), 0.66f to Color(0xFF284F9C), 1.0f to Color(0xFF1C3E80)),
    stress = listOf(0.0f to Color(0xFF2E9E4F), 0.5f to Color(0xFFCFA528), 1.0f to Color(0xFFCB3A2F)),
    sleepAwake = Color(0xFF8C95A3), sleepLight = Color(0xFF3A80D6), sleepDeep = Color(0xFF203E73), sleepREM = Color(0xFF6A4FC0),
    zone1 = Color(0xFF828D9B), zone2 = Color(0xFF2E9E4F), zone3 = Color(0xFFCFA528), zone4 = Color(0xFFD87328), zone5 = Color(0xFFCB3A2F),
    statusPositive = Color(0xFF2E9E4F), statusWarning = Color(0xFFCFA528), statusCritical = Color(0xFFCB3A2F),
    metricCyan = Color(0xFF2E92B4), metricPurple = Color(0xFF6A4FC0), metricAmber = Color(0xFFCFA528), metricRose = Color(0xFFCB3A2F),
    chargeColor = Color(0xFF2E9E4F), chargeDeep = Color(0xFF207A3C), chargeBright = Color(0xFF5FBE6E),
    effortColor = Color(0xFF3A74C4), effortDeep = Color(0xFF284F9C), effortBright = Color(0xFF5E92D6),
    restColor = Color(0xFF3A80D6), restDeep = Color(0xFF203E73), restBright = Color(0xFF6A4FC0),
    stressColor = Color(0xFFCFA528), stressDeep = Color(0xFF2E9E4F), stressBright = Color(0xFFCB3A2F),
)

// MARK: - Appearance preference (System / Light / Dark)

enum class AppearanceMode(val storageValue: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromStorage(raw: String?): AppearanceMode =
            entries.firstOrNull { it.storageValue == raw } ?: SYSTEM
    }
}

/**
 * How heavy the numeral over a gauge is drawn (#2346).
 *
 * `BOLD` is the shipped look and stays the default, so nothing moves for anyone who does not ask. `SOFT`
 * drops to `NoopType.number`'s own default weight, which is what every other number in the app uses.
 *
 * Named for the effect rather than a font weight: the reporter asked for "softer", and the two platforms
 * reach it through different weight vocabularies. Twin of the Apple `GaugeNumeralStyle`.
 */
enum class GaugeNumeralStyle(val storageValue: String) {
    BOLD("bold"),
    SOFT("soft");

    companion object {
        fun fromStorage(raw: String?): GaugeNumeralStyle =
            entries.firstOrNull { it.storageValue == raw } ?: BOLD
    }
}

/** Theme preference, persisted in `noop_prefs` and mirrored in snapshot state so the toggle is live.
 *  [load] is called once from MainActivity before first composition (no flash); [set] writes + flips. */
object AppearancePrefs {
    private const val FILE = "noop_prefs"
    private const val KEY = "theme.appearance"
    private const val GAUGE_KEY = "appearance.gaugeNumerals"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Live appearance mode read by NoopTheme; defaults to System until [load] runs. */
    var mode by mutableStateOf(AppearanceMode.SYSTEM)
        private set

    /**
     * Gauge numeral weight (#2346). Deliberately NOT in the `.noopbak` whitelist, matching [mode] beside
     * it: that contract carries profile, units and anything that changes a NUMBER, while a display choice
     * is device-local. Adding it would touch a byte-identical cross-platform contract for a preference
     * that means nothing on another device.
     */
    var gaugeNumerals by mutableStateOf(GaugeNumeralStyle.BOLD)
        private set

    fun load(ctx: Context) {
        mode = AppearanceMode.fromStorage(prefs(ctx).getString(KEY, AppearanceMode.SYSTEM.storageValue))
        gaugeNumerals = GaugeNumeralStyle.fromStorage(
            prefs(ctx).getString(GAUGE_KEY, GaugeNumeralStyle.BOLD.storageValue))
    }

    fun setGaugeNumerals(ctx: Context, value: GaugeNumeralStyle) {
        gaugeNumerals = value
        prefs(ctx).edit().putString(GAUGE_KEY, value.storageValue).apply()
    }

    fun set(ctx: Context, value: AppearanceMode) {
        mode = value
        prefs(ctx).edit().putString(KEY, value.storageValue).apply()
    }
}

/** The user's CHROME accent colour (buttons/links/selection/focus). Chrome only — the recovery/strain/
 *  sleep DATA colour worlds are never themed by this. Twin of macOS `AccentColor` (StrandDesign). */
enum class AccentColor(val storageValue: String, val label: String) {
    MINT("mint", "Mint"),
    WHOOP_BLUE("whoopBlue", "WHOOP Blue"),
    CUSTOM("custom", "Custom");

    companion object {
        /** Seeds the custom picker (mint) so a fresh Custom selection is not black. */
        const val DEFAULT_CUSTOM_HEX = "#149A78"

        fun fromStorage(raw: String?): AccentColor =
            entries.firstOrNull { it.storageValue == raw } ?: MINT

        /** Parse `#RRGGBB` to a Color, falling back to [fallback] on any malformed value. */
        fun parseHex(hex: String, fallback: Color): Color {
            val rgb = hex.trim().removePrefix("#")
            if (rgb.length != 6 || rgb.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) {
                return fallback
            }
            return Color(("FF" + rgb).toLong(16))
        }

        /** Blend a hex toward white by [amount] (0..1) — the deterministic hover for a custom accent. */
        fun lighten(hex: String, amount: Float = 0.24f): Color {
            val c = parseHex(hex, Color(0xFF149A78))
            fun up(x: Float) = (x + (1 - x) * amount).coerceIn(0f, 1f)
            return Color(up(c.red), up(c.green), up(c.blue), 1f)
        }
    }
}

/** Chrome-accent preference, persisted in `noop_prefs` + snapshot state so the picker is live. [load] is
 *  called once from MainActivity; [setColor]/[setCustomHex] write + flip. Twin of the macOS
 *  `@AppStorage(AccentColor.storageKey/customHexKey)` app-root wiring. */
object AccentPrefs {
    private const val FILE = "noop_prefs"
    private const val KEY_COLOR = "accent.color"
    private const val KEY_CUSTOM = "accent.customHex"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Live accent choice + custom hex read by the Palette accent getters; defaults until [load] runs. */
    var color by mutableStateOf(AccentColor.MINT)
        private set
    var customHex by mutableStateOf(AccentColor.DEFAULT_CUSTOM_HEX)
        private set

    fun load(ctx: Context) {
        color = AccentColor.fromStorage(prefs(ctx).getString(KEY_COLOR, AccentColor.MINT.storageValue))
        customHex = prefs(ctx).getString(KEY_CUSTOM, AccentColor.DEFAULT_CUSTOM_HEX)
            ?: AccentColor.DEFAULT_CUSTOM_HEX
    }

    fun setColor(ctx: Context, value: AccentColor) {
        color = value
        prefs(ctx).edit().putString(KEY_COLOR, value.storageValue).apply()
    }

    fun setCustomHex(ctx: Context, hex: String) {
        customHex = hex
        prefs(ctx).edit().putString(KEY_CUSTOM, hex).apply()
    }
}

/** A named THEME preset — a one-tap bundle coordinating accent + chart world + backdrop + card opacity.
 *  Pure orchestration over prefs that already exist; DERIVED (no stored value) via [matching], so tweaking
 *  any granular control resolves to [CUSTOM]. Theme MODE (light/dark) is independent. Twin of macOS
 *  `ThemePreset`. */
enum class ThemePreset(
    val storageValue: String,
    val label: String,
    val accent: AccentColor?,   // null for CUSTOM
    val chart: ChartStyle?,
    val backdrop: Boolean,
    val cardOpacity: Int,       // percent, 100 = solid
) {
    MINT("mint", "Mint", AccentColor.MINT, ChartStyle.TITANIUM, true, 100),
    OCEAN("ocean", "Ocean", AccentColor.WHOOP_BLUE, ChartStyle.TITANIUM, true, 100),
    CLASSIC("classic", "Classic", AccentColor.WHOOP_BLUE, ChartStyle.CLASSIC, true, 100),
    MIDNIGHT("midnight", "Midnight", AccentColor.MINT, ChartStyle.TITANIUM, false, 100),
    FROSTED("frosted", "Frosted", AccentColor.MINT, ChartStyle.TITANIUM, true, 85),
    CUSTOM("custom", "Custom", null, null, true, 100);

    companion object {
        /** The presets a user can pick (everything but the derived CUSTOM sentinel). */
        val selectable: List<ThemePreset> get() = entries.filter { it != CUSTOM }

        /** Which preset the live prefs correspond to, or CUSTOM when none match. */
        fun matching(accent: AccentColor, chart: ChartStyle, backdrop: Boolean, cardOpacity: Int): ThemePreset =
            selectable.firstOrNull {
                it.accent == accent && it.chart == chart && it.backdrop == backdrop && it.cardOpacity == cardOpacity
            } ?: CUSTOM
    }
}

package com.multiroute.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.DynamicScheme
import com.materialkolor.scheme.SchemeContent
import com.materialkolor.scheme.SchemeExpressive
import com.materialkolor.scheme.SchemeFidelity
import com.materialkolor.scheme.SchemeFruitSalad
import com.materialkolor.scheme.SchemeMonochrome
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeRainbow
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.scheme.SchemeVibrant

val DEFAULT_SEED_COLOR = Color(0xFF2196F3)
val DEFAULT_STATIC_SEED_ARGB = Color(0xFF673AB7).toArgb()

/** Curated seed palette matching KernelSU's Material 3 theme options. */
val keyColorOptions: List<Int> = listOf(
    0xFFF44336.toInt(),
    0xFFE91E63.toInt(),
    0xFF9C27B0.toInt(),
    0xFF673AB7.toInt(),
    0xFF3F51B5.toInt(),
    0xFF2196F3.toInt(),
    0xFF00BCD4.toInt(),
    0xFF009688.toInt(),
    0xFF4FAF50.toInt(),
    0xFFFFEB3B.toInt(),
    0xFFFFC107.toInt(),
    0xFFFF9800.toInt(),
    0xFF795548.toInt(),
    0xFF607D8F.toInt(),
    0xFFFF9CA8.toInt(),
)

enum class ThemePaletteStyle {
    TonalSpot,
    Neutral,
    Vibrant,
    Expressive,
    Rainbow,
    FruitSalad,
    Monochrome,
    Fidelity,
    Content;

    val supportsSpec2025: Boolean
        get() = this == TonalSpot || this == Neutral || this == Vibrant || this == Expressive

    companion object {
        fun fromName(raw: String?): ThemePaletteStyle =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: TonalSpot
    }
}

enum class ThemeColorSpec(
    val wireName: String,
    val specVersion: ColorSpec.SpecVersion
) {
    SPEC_2025("SPEC_2025", ColorSpec.SpecVersion.SPEC_2025),
    SPEC_2021("SPEC_2021", ColorSpec.SpecVersion.SPEC_2021);

    fun effectiveFor(style: ThemePaletteStyle): ThemeColorSpec =
        if (this == SPEC_2025 && !style.supportsSpec2025) SPEC_2021 else this

    companion object {
        fun fromName(raw: String?): ThemeColorSpec =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: SPEC_2025
    }
}

enum class BottomBarStyle(val wireName: String) {
    STANDARD("standard"),
    FLOATING_CAPSULE("floating_capsule"),
    FLOATING_EXPANDING("floating_expanding");

    val isFloating: Boolean
        get() = this != STANDARD

    companion object {
        fun fromName(raw: String?): BottomBarStyle =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: STANDARD
    }
}

@Immutable
data class ColorButtonPalette(
    val surfaceContainer: Color,
    val primaryContainer: Color,
    val tertiaryContainer: Color,
    val primary: Color,
    val onPrimary: Color,
)

fun createDynamicScheme(
    seedArgb: Int,
    isDark: Boolean,
    style: ThemePaletteStyle,
    spec: ThemeColorSpec,
): DynamicScheme {
    val seed = Hct.fromInt(seedArgb)
    val effectiveSpec = spec.effectiveFor(style).specVersion
    return when (style) {
        ThemePaletteStyle.TonalSpot -> SchemeTonalSpot(seed, isDark, 0.0, effectiveSpec)
        ThemePaletteStyle.Neutral -> SchemeNeutral(seed, isDark, 0.0, effectiveSpec)
        ThemePaletteStyle.Vibrant -> SchemeVibrant(seed, isDark, 0.0, effectiveSpec)
        ThemePaletteStyle.Expressive -> SchemeExpressive(seed, isDark, 0.0, effectiveSpec)
        ThemePaletteStyle.Rainbow -> SchemeRainbow(seed, isDark, 0.0, effectiveSpec)
        ThemePaletteStyle.FruitSalad -> SchemeFruitSalad(seed, isDark, 0.0, effectiveSpec)
        ThemePaletteStyle.Monochrome -> SchemeMonochrome(seed, isDark, 0.0, effectiveSpec)
        ThemePaletteStyle.Fidelity -> SchemeFidelity(seed, isDark, 0.0, effectiveSpec)
        ThemePaletteStyle.Content -> SchemeContent(seed, isDark, 0.0, effectiveSpec)
    }
}

/**
 * Applies a true-black AMOLED background while preserving subtle dark-gray surface container
 * elevation so MultiRoute's segmented cards remain visually distinct.
 */
fun ColorScheme.applyAmoledSurface(amoled: Boolean): ColorScheme =
    if (!amoled) this
    else copy(
        background = Color.Black,
        onBackground = Color(0xFFF2F2F2),
        surface = Color.Black,
        onSurface = Color(0xFFF2F2F2),
        surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color(0xFF0B0B0B),
        surfaceContainer = Color(0xFF121212),
        surfaceContainerHigh = Color(0xFF191919),
        surfaceContainerHighest = Color(0xFF222222),
    )

fun buildColorScheme(
    seedArgb: Int,
    isDark: Boolean,
    isAmoled: Boolean,
    style: ThemePaletteStyle,
    spec: ThemeColorSpec,
): ColorScheme {
    val scheme = createDynamicScheme(seedArgb, isDark, style, spec)
    return ColorScheme(
        primary = Color(scheme.primary),
        onPrimary = Color(scheme.onPrimary),
        primaryContainer = Color(scheme.primaryContainer),
        onPrimaryContainer = Color(scheme.onPrimaryContainer),
        inversePrimary = Color(scheme.inversePrimary),
        secondary = Color(scheme.secondary),
        onSecondary = Color(scheme.onSecondary),
        secondaryContainer = Color(scheme.secondaryContainer),
        onSecondaryContainer = Color(scheme.onSecondaryContainer),
        tertiary = Color(scheme.tertiary),
        onTertiary = Color(scheme.onTertiary),
        tertiaryContainer = Color(scheme.tertiaryContainer),
        onTertiaryContainer = Color(scheme.onTertiaryContainer),
        background = Color(scheme.background),
        onBackground = Color(scheme.onBackground),
        surface = Color(scheme.surface),
        onSurface = Color(scheme.onSurface),
        surfaceVariant = Color(scheme.surfaceVariant),
        onSurfaceVariant = Color(scheme.onSurfaceVariant),
        surfaceTint = Color(scheme.surfaceTint),
        inverseSurface = Color(scheme.inverseSurface),
        inverseOnSurface = Color(scheme.inverseOnSurface),
        error = Color(scheme.error),
        onError = Color(scheme.onError),
        errorContainer = Color(scheme.errorContainer),
        onErrorContainer = Color(scheme.onErrorContainer),
        outline = Color(scheme.outline),
        outlineVariant = Color(scheme.outlineVariant),
        scrim = Color(scheme.scrim),
        surfaceBright = Color(scheme.surfaceBright),
        surfaceDim = Color(scheme.surfaceDim),
        surfaceContainer = Color(scheme.surfaceContainer),
        surfaceContainerHigh = Color(scheme.surfaceContainerHigh),
        surfaceContainerHighest = Color(scheme.surfaceContainerHighest),
        surfaceContainerLow = Color(scheme.surfaceContainerLow),
        surfaceContainerLowest = Color(scheme.surfaceContainerLowest),
        primaryFixed = Color(scheme.primaryFixed),
        primaryFixedDim = Color(scheme.primaryFixedDim),
        onPrimaryFixed = Color(scheme.onPrimaryFixed),
        onPrimaryFixedVariant = Color(scheme.onPrimaryFixedVariant),
        secondaryFixed = Color(scheme.secondaryFixed),
        secondaryFixedDim = Color(scheme.secondaryFixedDim),
        onSecondaryFixed = Color(scheme.onSecondaryFixed),
        onSecondaryFixedVariant = Color(scheme.onSecondaryFixedVariant),
        tertiaryFixed = Color(scheme.tertiaryFixed),
        tertiaryFixedDim = Color(scheme.tertiaryFixedDim),
        onTertiaryFixed = Color(scheme.onTertiaryFixed),
        onTertiaryFixedVariant = Color(scheme.onTertiaryFixedVariant),
    ).applyAmoledSurface(isAmoled)
}

fun computeColorButtonPalette(
    seedArgb: Int,
    isDark: Boolean,
    isAmoled: Boolean,
    style: ThemePaletteStyle,
    spec: ThemeColorSpec,
): ColorButtonPalette {
    val scheme = createDynamicScheme(seedArgb, isDark, style, spec)
    return ColorButtonPalette(
        surfaceContainer = if (isAmoled) Color(0xFF121212) else Color(scheme.surfaceContainer),
        primaryContainer = Color(scheme.primaryContainer),
        tertiaryContainer = Color(scheme.tertiaryContainer),
        primary = Color(scheme.primary),
        onPrimary = Color(scheme.onPrimary),
    )
}
